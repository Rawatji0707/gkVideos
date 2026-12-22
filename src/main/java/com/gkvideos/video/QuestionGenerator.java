package com.gkvideos.video;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.stereotype.Service;

import com.gkvideos.agent.AgentLoop;
import com.gkvideos.agent.ToolPolicy;
import com.gkvideos.config.LlmRouter;
import com.gkvideos.tools.TavilyTools;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class QuestionGenerator {

	private static final Logger log = LoggerFactory.getLogger(QuestionGenerator.class);

	private static final BeanOutputConverter<GkQuestion.QuestionSet> FORMAT = new BeanOutputConverter<>(
			GkQuestion.QuestionSet.class);

	private static final JsonMapper JSON = JsonMapper.builder()
		.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
		.build();

	private final LlmRouter router;

	private final AgentLoop agentLoop;

	private final TavilyTools tavily;

	public QuestionGenerator(LlmRouter router, AgentLoop agentLoop, TavilyTools tavily) {
		this.router = router;
		this.agentLoop = agentLoop;
		this.tavily = tavily;
	}

	/** Collects short, sourced notes about the topic, or returns an empty string without Tavily. */
	public String research(VideoRequest request, Consumer<String> progress) {
		if (!tavily.enabled()) {
			progress.accept("TAVILY_API_KEY is not set, so questions use the model's own knowledge");
			return "";
		}
		if (request.currentAffairs()) {
			progress.accept("Searching the news for: " + request.topic());
			StringBuilder notes = new StringBuilder();
			for (TavilyTools.SearchHit hit : tavily.search(request.topic() + " latest news", 5, true)) {
				notes.append("- ").append(hit.title()).append(" (").append(hit.url()).append("): ")
					.append(hit.snippet()).append('\n');
			}
			return notes.toString();
		}

		ToolPolicy policy = ToolPolicy.builder()
			.allow("webSearch", 2, args -> {
				String query = args.path("query").asString("");
				if (query.isBlank()) {
					return "query is required";
				}
				return query.length() > 200 ? "query must be at most 200 characters" : null;
			})
			.maxSteps(3)
			.maxResultChars(2500)
			.build();
		String system = """
				You research facts for a general knowledge quiz video. Call webSearch at most twice to find
				accurate, verifiable facts about the topic, then reply with 8 to 12 short bullet-point facts.
				End each fact with its source URL in brackets. Reply in English.""";
		AgentLoop.AgentResult result = router.callRoute("research",
				route -> agentLoop.run("research", route.model(),
						List.of(new SystemMessage(system), new UserMessage("Topic: " + request.topic())),
						List.of(ToolCallbacks.from(tavily)), policy, progress));
		return result.finalText() == null ? "" : result.finalText();
	}

	public List<GkQuestion> generate(VideoRequest request, String researchNotes, Consumer<String> progress) {
		List<GkQuestion> valid = List.of();
		String feedback = "";
		for (int attempt = 1; attempt <= 2 && valid.size() < request.questionCount(); attempt++) {
			progress.accept("Writing " + request.questionCount() + " questions (attempt " + attempt + ")");
			String userPrompt = userPrompt(request, researchNotes, feedback) + "\n" + FORMAT.getFormat();
			List<String> problems = new ArrayList<>();
			GkQuestion.QuestionSet set;
			try {
				set = router.call("questions", client -> parse(
						client.prompt().system(systemPrompt(request)).user(userPrompt).call().content()));
			}
			catch (RuntimeException ex) {
				log.warn("Question attempt {} could not be parsed: {}", attempt, ex.getMessage());
				problems.add("the reply was not valid JSON in the requested format");
				set = null;
			}
			List<GkQuestion> checked = validate(set, problems);
			if (checked.size() > valid.size()) {
				valid = checked;
			}
			feedback = problems.isEmpty() ? "" : "Fix these problems from the previous attempt: " + problems;
			log.info("Question attempt {} produced {} valid questions, problems: {}", attempt, checked.size(),
					problems);
		}
		if (valid.isEmpty()) {
			throw new IllegalStateException("The model did not produce any valid questions");
		}
		return valid.subList(0, Math.min(valid.size(), request.questionCount()));
	}

	private static String systemPrompt(VideoRequest request) {
		String language = request.hindi()
				? "Write every question, option and explanation in Hindi using Devanagari script."
				: "Write every question, option and explanation in English.";
		return """
				You write multiple-choice general knowledge questions for short quiz videos.
				Rules:
				- Each question has exactly 4 options and exactly one correct option.
				- answerIndex is the 0-based index of the correct option.
				- Question at most %d characters, each option at most %d characters, explanation at most %d characters.
				- Facts must be accurate. Do not repeat questions.
				- %s
				""".formatted(GkQuestion.MAX_QUESTION_CHARS, GkQuestion.MAX_OPTION_CHARS,
				GkQuestion.MAX_EXPLANATION_CHARS, language);
	}

	private static String userPrompt(VideoRequest request, String researchNotes, String feedback) {
		StringBuilder prompt = new StringBuilder();
		prompt.append("Topic: ").append(request.topic()).append('\n');
		prompt.append("Number of questions: ").append(request.questionCount()).append('\n');
		prompt.append("Difficulty: ").append(request.difficulty()).append('\n');
		if (!researchNotes.isBlank()) {
			prompt.append("Base the questions on these researched facts:\n").append(researchNotes).append('\n');
		}
		if (!feedback.isBlank()) {
			prompt.append(feedback).append('\n');
		}
		return prompt.toString();
	}

	/** Accepts {"questions": [...]}, a bare array, or a single question object. */
	static GkQuestion.QuestionSet parse(String reply) {
		if (reply == null) {
			throw new IllegalArgumentException("empty reply");
		}
		String json = reply.strip();
		int start = json.indexOf('{') < 0 ? json.indexOf('[')
				: json.indexOf('[') < 0 ? json.indexOf('{') : Math.min(json.indexOf('{'), json.indexOf('['));
		int end = Math.max(json.lastIndexOf('}'), json.lastIndexOf(']'));
		if (start < 0 || end <= start) {
			throw new IllegalArgumentException("no JSON found in reply");
		}
		JsonNode root = JSON.readTree(json.substring(start, end + 1));
		JsonNode list = root.isArray() ? root : root.has("questions") ? root.get("questions") : null;
		if (list == null) {
			return new GkQuestion.QuestionSet(List.of(JSON.treeToValue(root, GkQuestion.class)));
		}
		List<GkQuestion> questions = new ArrayList<>();
		for (JsonNode node : list) {
			questions.add(JSON.treeToValue(node, GkQuestion.class));
		}
		return new GkQuestion.QuestionSet(questions);
	}

	static List<GkQuestion> validate(GkQuestion.QuestionSet set, List<String> problems) {
		List<GkQuestion> valid = new ArrayList<>();
		if (set == null || set.questions() == null) {
			problems.add("no questions were returned");
			return valid;
		}
		Set<String> seen = new HashSet<>();
		int number = 0;
		for (GkQuestion q : set.questions()) {
			number++;
			if (q == null || q.question() == null || q.question().isBlank()) {
				problems.add("question " + number + " is empty");
				continue;
			}
			if (q.options() == null || q.options().size() != 4
					|| q.options().stream().anyMatch(option -> option == null || option.isBlank())) {
				problems.add("question " + number + " must have exactly 4 non-empty options");
				continue;
			}
			if (q.answerIndex() < 0 || q.answerIndex() > 3) {
				problems.add("question " + number + " has answerIndex outside 0-3");
				continue;
			}
			if (q.options().stream().map(o -> o.strip().toLowerCase(Locale.ROOT)).distinct().count() != 4) {
				problems.add("question " + number + " has duplicate options");
				continue;
			}
			if (q.question().length() > GkQuestion.MAX_QUESTION_CHARS + 40
					|| q.options().stream().anyMatch(o -> o.length() > GkQuestion.MAX_OPTION_CHARS + 20)) {
				problems.add("question " + number + " is too long for the screen");
				continue;
			}
			if (!seen.add(q.question().strip().toLowerCase(Locale.ROOT))) {
				problems.add("question " + number + " is a duplicate");
				continue;
			}
			String explanation = q.explanation() == null ? "" : q.explanation().strip();
			if (explanation.length() > GkQuestion.MAX_EXPLANATION_CHARS + 60) {
				explanation = explanation.substring(0, GkQuestion.MAX_EXPLANATION_CHARS) + "...";
			}
			valid.add(new GkQuestion(q.question().strip(), q.options().stream().map(String::strip).toList(),
					q.answerIndex(), explanation));
		}
		return valid;
	}

}
