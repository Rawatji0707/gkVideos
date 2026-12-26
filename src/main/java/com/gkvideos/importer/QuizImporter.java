package com.gkvideos.importer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.gkvideos.config.LlmRouter;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.QuestionGenerator;
import com.gkvideos.video.QuestionGenerator.DraftQuestion;
import com.gkvideos.video.QuestionGenerator.DraftSet;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a quiz pasted from another chatbot, in whatever layout it came in, into quiz questions.
 * A model only reformats the paste into JSON; code then checks that every question and option
 * appears word for word in the paste, so nothing the model reworded or made up gets through.
 */
@Component
public class QuizImporter {

	private static final Logger log = LoggerFactory.getLogger(QuizImporter.class);

	/** The LLM step name, configured with gk.llm.routes.import. */
	public static final String STEP = "import";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final Pattern QUESTION_NUMBER = Pattern
		.compile("^\\s*(?:Q(?:uestion)?|प्रश्न)?\\s*\\d{1,2}\\s*[.):\\-]\\s*", Pattern.CASE_INSENSITIVE);

	private static final Pattern DESCRIPTION = Pattern
		.compile("^[\\s*_#>]*(?:(?:youtube|video)\\s+)?(?:description|विवरण)[*_]*\\s*[:：\\-][*_]*(.*)$",
				Pattern.CASE_INSENSITIVE);

	private static final Pattern OPTION_LETTER = Pattern.compile("^\\s*\\(?(?:[A-Da-d]|[कखगघ])\\s*[).:\\-]\\s*");

	static final String SYSTEM = """
			You convert a multiple-choice quiz that a person pasted from another chatbot into JSON.
			Copy every text exactly as written: never translate, correct, shorten or reword anything,
			never add or drop questions, and keep the original language and script.
			- topic: the quiz subject taken from its title or heading, without words like "quiz",
			  "questions" or a number, for example "भगवान गणेश" or "Indian rivers"; null when there is none.
			- questions: every question, in order, each with
			  - question: the question text without its number
			  - options: its options without their letters such as "A)" or "(क)"
			  - correctAnswer: the full text of the option marked as correct ("Answer:", "उत्तर:",
			    "Correct answer", a tick, bold text, or an answer key at the end)
			  - explanation: the explanation written for that question, often the lines right after its
			    answer, or "" when it has none
			Ignore titles, greetings, emojis, a "Description:" line and closing lines.
			Reply with JSON only: {"topic": "...", "questions": [{"question": "...", "options": ["...", "...",
			"...", "..."], "correctAnswer": "...", "explanation": ""}]}""";

	private final LlmRouter router;

	public QuizImporter(LlmRouter router) {
		this.router = router;
	}

	/** Converts the pasted quiz; questions the model changed or that fail validation are listed in problems. */
	public Result convert(String paste) {
		String reply = router.call(STEP, client -> client.prompt().system(SYSTEM).user(paste).call().content());
		log.info("Quiz converter reply:\n{}", reply);
		Result result = fromReply(paste, reply);
		log.info("Imported {} questions (topic '{}'), problems: {}, notes: {}", result.questions().size(),
				result.topic(), result.problems(), result.notes());
		return result;
	}

	/** Checks the model's JSON against the paste and validates every question. */
	static Result fromReply(String paste, String reply) {
		List<DraftQuestion> drafts;
		try {
			drafts = QuestionGenerator.parse(reply).questions();
		}
		catch (RuntimeException ex) {
			return new Result(null, List.of(), List.of("the quiz could not be read (" + ex.getMessage() + ")"));
		}
		String source = normalize(paste);
		List<DraftQuestion> cleaned = drafts.stream().map(QuizImporter::clean).toList();
		List<Optional<String>> marked = PasteAnswers.find(paste,
				cleaned.stream().map(d -> d == null || d.question() == null ? "" : d.question()).toList(),
				cleaned.stream().map(d -> d == null || d.options() == null ? List.<String>of() : d.options()).toList());
		List<String> problems = new ArrayList<>();
		List<String> notes = new ArrayList<>();
		List<DraftQuestion> kept = new ArrayList<>();
		for (int i = 0; i < cleaned.size(); i++) {
			String label = "Q" + (i + 1);
			DraftQuestion draft = cleaned.get(i);
			if (draft == null || draft.question() == null || draft.question().isBlank()) {
				problems.add(label + " is empty");
				continue;
			}
			String changed = changedText(draft, source);
			if (changed != null) {
				problems.add(label + " was left out because the converted text \"" + changed
						+ "\" is not in your paste");
				continue;
			}
			// The paste's own answer mark wins over the converter's pick, which can be wrong.
			String note = null;
			if (marked.get(i).isPresent()) {
				String pasteAnswer = marked.get(i).get();
				if (!normalize(pasteAnswer).equals(normalize(optionText(draft.options(), draft.correctAnswer())))) {
					log.warn("{}: converter picked '{}' but the paste marks '{}'", label, draft.correctAnswer(),
							pasteAnswer);
					note = label + ": answer set to \"" + pasteAnswer + "\" as marked in your paste";
					draft = new DraftQuestion(draft.question(), draft.options(), pasteAnswer, draft.explanation(), null,
							null, null, null);
				}
			}
			else {
				note = label + ": no answer is marked in your paste that I could read, so check its ✓ answer";
			}
			List<String> own = new ArrayList<>();
			if (QuestionGenerator.validate(new DraftSet(List.of(draft)), own).isEmpty()) {
				own.forEach(p -> problems.add(p.replaceFirst("^question 1\\b", label)));
				continue;
			}
			kept.add(draft);
			if (note != null) {
				notes.add(note);
			}
		}
		// Validating the kept ones together catches duplicates and spreads the right answers over A-D.
		List<GkQuestion> questions = kept.isEmpty() ? List.of()
				: QuestionGenerator.validate(new DraftSet(kept), problems);
		return new Result(topic(reply), questions, List.copyOf(problems), List.copyOf(notes), description(paste));
	}

	/**
	 * The upload description the paste gives on a "Description:" line, with any lines that continue it
	 * up to the next blank line; null when there is none.
	 */
	static String description(String paste) {
		String[] lines = paste == null ? new String[0] : paste.split("\\R");
		for (int i = 0; i < lines.length; i++) {
			var start = DESCRIPTION.matcher(lines[i]);
			if (!start.find()) {
				continue;
			}
			StringBuilder text = new StringBuilder(start.group(1).strip());
			for (int j = i + 1; j < lines.length && !lines[j].isBlank()
					&& !QUESTION_NUMBER.matcher(lines[j]).find(); j++) {
				text.append(text.isEmpty() ? "" : "\n").append(lines[j].strip());
			}
			String result = text.toString().replaceAll("[*_]{2,}", "").strip();
			return result.isEmpty() ? null : result;
		}
		return null;
	}

	/** The option an answer names, letting a lone letter A-D point into the options; else the answer itself. */
	private static String optionText(List<String> options, String answer) {
		String value = answer == null ? "" : answer.strip();
		if (options != null && value.length() == 1 && "ABCDabcd".indexOf(value.charAt(0)) >= 0) {
			int index = Character.toUpperCase(value.charAt(0)) - 'A';
			return index < options.size() ? options.get(index) : value;
		}
		return value;
	}

	/** Removes question numbers and option letters the model kept, so only the real text is compared. */
	private static DraftQuestion clean(DraftQuestion q) {
		if (q == null) {
			return null;
		}
		String question = q.question() == null ? null : QUESTION_NUMBER.matcher(q.question().strip()).replaceFirst("");
		List<String> options = q.options() == null ? null
				: q.options().stream().map(o -> o == null ? null : OPTION_LETTER.matcher(o.strip()).replaceFirst(""))
					.toList();
		String answer = q.correctAnswer() == null ? null : OPTION_LETTER.matcher(q.correctAnswer().strip()).replaceFirst("");
		return new DraftQuestion(question, options, answer, q.explanation(), null, null, null, null);
	}

	/** The first question or option text that is not in the paste, or null when all of it is. */
	private static String changedText(DraftQuestion q, String source) {
		if (!source.contains(normalize(q.question()))) {
			return q.question();
		}
		if (q.options() != null) {
			for (String option : q.options()) {
				if (option != null && !option.isBlank() && !source.contains(normalize(option))) {
					return option;
				}
			}
		}
		return null;
	}

	private static String topic(String reply) {
		try {
			int start = reply.indexOf('{');
			int end = reply.lastIndexOf('}');
			if (start < 0 || end <= start) {
				return null;
			}
			JsonNode topic = JSON.readTree(reply.substring(start, end + 1)).get("topic");
			String text = topic == null || topic.isNull() ? null : topic.asString("").strip();
			return text == null || text.isEmpty() || "null".equalsIgnoreCase(text) ? null : text;
		}
		catch (RuntimeException ex) {
			return null;
		}
	}

	/** Lower case, with punctuation (including the Hindi danda), markdown and extra spaces removed. */
	static String normalize(String text) {
		return text == null ? ""
				: " " + text.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}\\p{IsPunctuation}]+", " ").strip() + " ";
	}

	/**
	 * {@code topic} is null when the paste has no title. {@code problems} are questions left out;
	 * {@code notes} are kept questions whose answer was corrected from the paste or needs checking.
	 * {@code description} is the paste's upload description, or null.
	 */
	public record Result(String topic, List<GkQuestion> questions, List<String> problems, List<String> notes,
			String description) {

		public Result(String topic, List<GkQuestion> questions, List<String> problems, List<String> notes) {
			this(topic, questions, problems, notes, null);
		}

		public Result(String topic, List<GkQuestion> questions, List<String> problems) {
			this(topic, questions, problems, List.of());
		}
	}

}
