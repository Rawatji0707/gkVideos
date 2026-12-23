package com.gkvideos.video;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

import com.gkvideos.agent.AgentLoop;
import com.gkvideos.agent.ToolPolicy;
import com.gkvideos.config.LlmRouter;
import com.gkvideos.tools.TavilyTools;
import com.gkvideos.tools.WebSearchLog;
import com.gkvideos.visual.VisualResolver;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Researches a topic and writes quiz questions. The model only chooses search queries; the
 * raw results are handed to question writing unchanged, the correct option is located in code
 * from the answer text, and every answer is checked against the sources before it is used.
 */
@Service
public class QuestionGenerator {

	private static final Logger log = LoggerFactory.getLogger(QuestionGenerator.class);

	private static final int MAX_ATTEMPTS = 3;

	private static final Pattern OPTION_PREFIX = Pattern.compile("^\\(?[A-Da-d][).:\\-]\\s+");

	private static final Pattern ABOUT_SOURCES = Pattern.compile(
			"(?i)(\\baccording to (the )?(sources?|articles?|website|page|text)\\b|\\bthe (sources|article|website|web ?page)\\b"
					+ "|\\b(in|of|on|from) the [\\w\\s'-]{0,50}\\b(app|website|article)\\b)");

	private static final BeanOutputConverter<DraftSet> FORMAT = new BeanOutputConverter<>(DraftSet.class);

	private static final BeanOutputConverter<VerdictSet> VERDICT_FORMAT = new BeanOutputConverter<>(VerdictSet.class);

	private static final JsonMapper JSON = JsonMapper.builder()
		.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
		.build();

	private static final String VERIFY_SYSTEM = """
			You check quiz questions against SOURCES. Judge only by the SOURCES, never by your own memory.
			For each question, look for the sentence in the SOURCES that answers it.
			- If the SOURCES state the answer: supported is true, answer is the option that the SOURCES
			  support, copied exactly, and evidence is the short quote from the SOURCES.
			- If the SOURCES do not state the answer: supported is false, answer and evidence are empty.""";

	private final LlmRouter router;

	private final AgentLoop agentLoop;

	private final TavilyTools tavily;

	private final WebSearchLog searchLog;

	private final VisualResolver visuals;

	public QuestionGenerator(LlmRouter router, AgentLoop agentLoop, TavilyTools tavily, WebSearchLog searchLog,
			VisualResolver visuals) {
		this.router = router;
		this.agentLoop = agentLoop;
		this.tavily = tavily;
		this.searchLog = searchLog;
		this.visuals = visuals;
	}

	/** Returns numbered raw search results ([S1], [S2], ...), or an empty string without Tavily. */
	public String research(VideoRequest request, Consumer<String> progress) {
		if (!tavily.enabled()) {
			progress.accept("TAVILY_API_KEY is not set, so questions use the model's own knowledge");
			return "";
		}
		List<TavilyTools.SearchHit> hits = request.currentAffairs() ? newsSearch(request, progress)
				: agentSearch(request, progress);
		String sources = formatSources(hits, tavily.settings().maxSourceChars());
		searchLog.sources(sources);
		progress.accept("Web search results saved to " + searchLog.file());
		return sources;
	}

	private List<TavilyTools.SearchHit> newsSearch(VideoRequest request, Consumer<String> progress) {
		progress.accept("Searching the news for: " + request.topic());
		return tavily.search(request.topic() + " latest news", tavily.settings().maxResults(), true);
	}

	private List<TavilyTools.SearchHit> agentSearch(VideoRequest request, Consumer<String> progress) {
		String system = """
				You plan web searches for a general knowledge quiz. Call webSearch once or twice with
				different, specific queries that find the topic's key facts: people and their roles,
				dates, places and numbers. Do not answer from memory. When the searches are done, reply DONE.
				Words like maps, flags, pictures, photos or images describe how the quiz looks, not what it
				is about: for "maps of countries" search facts about the countries themselves (location,
				neighbours, capitals, size), never websites or apps that sell or list maps.""";
		List<TavilyTools.SearchHit> hits = router.callRoute("research", route -> {
			CollectingSearch search = new CollectingSearch(tavily);
			ToolPolicy policy = ToolPolicy.builder()
				.allow("webSearch", 2, args -> {
					String query = args.path("query").asString("");
					if (query.isBlank()) {
						return "query is required";
					}
					return query.length() > 200 ? "query must be at most 200 characters" : null;
				})
				.maxSteps(3)
				.maxResultChars(3000)
				.build();
			agentLoop.run("research", route.model(),
					List.of(new SystemMessage(system), new UserMessage("Topic: " + request.topic())),
					List.of(ToolCallbacks.from(search)), policy, progress);
			return search.hits();
		});
		if (hits.isEmpty()) {
			progress.accept("The model made no search, searching the topic directly");
			return tavily.search(request.topic(), tavily.settings().maxResults(), false);
		}
		return hits;
	}

	static String formatSources(List<TavilyTools.SearchHit> hits, int maxChars) {
		StringBuilder text = new StringBuilder();
		int number = 0;
		for (TavilyTools.SearchHit hit : hits) {
			String entry = "[S" + (number + 1) + "] " + hit.title() + "\nURL: " + hit.url() + "\n" + hit.snippet()
					+ "\n\n";
			if (number > 0 && text.length() + entry.length() > maxChars) {
				break;
			}
			text.append(entry);
			number++;
		}
		return text.toString().strip();
	}

	static int countSources(String sources) {
		int count = 0;
		Matcher matcher = Pattern.compile("^\\[S(\\d+)]", Pattern.MULTILINE).matcher(sources);
		while (matcher.find()) {
			count = Math.max(count, Integer.parseInt(matcher.group(1)));
		}
		return count;
	}

	public List<GkQuestion> generate(VideoRequest request, String sources, Consumer<String> progress) {
		int sourceCount = countSources(sources);
		List<GkQuestion> accepted = new ArrayList<>();
		List<String> feedback = List.of();
		for (int attempt = 1; attempt <= MAX_ATTEMPTS && accepted.size() < request.questionCount(); attempt++) {
			int needed = request.questionCount() - accepted.size();
			progress.accept("Writing " + needed + " questions (attempt " + attempt + ")");
			String prompt = userPrompt(request, needed, sources, accepted, feedback) + "\n" + FORMAT.getFormat();
			String system = systemPrompt(request, sourceCount > 0) + visuals.promptRules(request);
			List<String> problems = new ArrayList<>();
			DraftSet set;
			try {
				set = router.call("questions",
						client -> parse(client.prompt().system(system).user(prompt).call().content()));
			}
			catch (RuntimeException ex) {
				log.warn("Question attempt {} could not be parsed: {}", attempt, ex.getMessage());
				problems.add("the reply was not valid JSON in the requested format");
				set = null;
			}
			List<GkQuestion> drafted = new ArrayList<>();
			List<GkQuestion> pictured = new ArrayList<>();
			for (GkQuestion q : validate(set, problems)) {
				List<GkQuestion> earlier = new ArrayList<>(accepted);
				earlier.addAll(drafted);
				if (earlier.stream().anyMatch(a -> normalize(a.question()).equals(normalize(q.question())))) {
					problems.add("\"" + q.question() + "\" was already used");
				}
				else if (earlier.stream().anyMatch(a -> normalize(a.answer()).equals(normalize(q.answer())))) {
					problems.add("\"" + q.question() + "\": " + q.answer()
							+ " is already the answer to another question; ask about something else");
				}
				else {
					VisualResolver.Resolution resolution = visuals.resolve(q, request);
					if (resolution.note() != null) {
						progress.accept(resolution.note());
					}
					if (resolution.accepted()) {
						drafted.add(resolution.question());
						if (q.visual() != null && q.visual().identify() && resolution.question().hasPicture()) {
							pictured.add(resolution.question());
						}
					}
					else {
						problems.add(resolution.problem());
					}
				}
			}
			// A question written to ask what its picture shows takes its answer from the picture tool.
			List<GkQuestion> toVerify = drafted.stream().filter(q -> !pictured.contains(q)).toList();
			if (sourceCount > 0 && !toVerify.isEmpty()) {
				progress.accept("Checking " + toVerify.size() + " answers against the sources");
				List<GkQuestion> verified = verify(sources, toVerify, attempt, problems);
				drafted = drafted.stream().filter(q -> pictured.contains(q) || verified.contains(q)).toList();
			}
			accepted.addAll(drafted.subList(0, Math.min(drafted.size(), needed)));
			feedback = problems;
			log.info("Question attempt {} accepted {} questions ({} total), problems: {}", attempt, drafted.size(),
					accepted.size(), problems);
		}
		if (accepted.isEmpty()) {
			throw new IllegalStateException("The model did not produce any questions that passed the checks");
		}
		if (accepted.size() < request.questionCount()) {
			progress.accept("Only " + accepted.size() + " of " + request.questionCount()
					+ " questions passed the checks");
		}
		if (tavily.enabled()) {
			searchLog.questions(accepted);
		}
		return accepted;
	}

	private List<GkQuestion> verify(String sources, List<GkQuestion> questions, int attempt, List<String> problems) {
		String prompt = verifyPrompt(sources, questions) + "\n" + VERDICT_FORMAT.getFormat();
		VerdictSet verdicts;
		try {
			verdicts = router.call("verify",
					client -> parseVerdicts(client.prompt().system(VERIFY_SYSTEM).user(prompt).call().content()));
		}
		catch (RuntimeException ex) {
			log.warn("Answer verification failed, keeping questions unchecked: {}", ex.getMessage());
			searchLog.verification(attempt, List.of("Verification failed (" + ex.getMessage()
					+ "), questions were kept without the check"));
			return questions;
		}
		List<String> lines = new ArrayList<>();
		List<GkQuestion> kept = applyVerdicts(questions, verdicts, problems, lines);
		searchLog.verification(attempt, lines);
		return kept;
	}

	static List<GkQuestion> applyVerdicts(List<GkQuestion> questions, VerdictSet verdicts, List<String> problems,
			List<String> lines) {
		Map<Integer, Verdict> byNumber = new HashMap<>();
		if (verdicts != null && verdicts.verdicts() != null) {
			for (Verdict verdict : verdicts.verdicts()) {
				if (verdict != null && verdict.number() != null) {
					byNumber.putIfAbsent(verdict.number(), verdict);
				}
			}
		}
		List<GkQuestion> kept = new ArrayList<>();
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			Verdict verdict = byNumber.get(i + 1);
			String label = "Q" + (i + 1) + " \"" + q.question() + "\" marked: " + q.answer();
			if (verdict == null) {
				lines.add("REJECTED " + label + " | no verdict returned");
				problems.add("\"" + q.question() + "\" could not be checked; ask about facts stated in the SOURCES");
				continue;
			}
			int supported = Boolean.TRUE.equals(verdict.supported()) ? resolveAnswer(q.options(), verdict.answer())
					: -1;
			String evidence = verdict.evidence() == null || verdict.evidence().isBlank() ? ""
					: " | evidence: " + verdict.evidence().strip();
			if (supported == q.answerIndex()) {
				kept.add(q);
				lines.add("OK       " + label + evidence);
			}
			else if (supported >= 0) {
				lines.add("REJECTED " + label + " | sources support: " + q.options().get(supported) + evidence);
				problems.add("\"" + q.question() + "\": the SOURCES support \"" + q.options().get(supported)
						+ "\", not \"" + q.answer() + "\"");
			}
			else {
				lines.add("REJECTED " + label + " | answer not stated in the sources");
				problems.add("\"" + q.question() + "\" is not answered by the SOURCES; use only facts they state");
			}
		}
		return kept;
	}

	private static String verifyPrompt(String sources, List<GkQuestion> questions) {
		StringBuilder prompt = new StringBuilder("SOURCES:\n").append(sources).append("\n\nQUESTIONS:\n");
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			prompt.append("Question number ").append(i + 1).append(": ").append(q.question()).append('\n');
			for (int o = 0; o < q.options().size(); o++) {
				prompt.append("  ").append((char) ('A' + o)).append(") ").append(q.options().get(o)).append('\n');
			}
		}
		prompt.append("\nReturn one verdict per question, using the question number.");
		return prompt.toString();
	}

	private static String systemPrompt(VideoRequest request, boolean withSources) {
		String language = request.hindi()
				? "Write every question, option and explanation in Hindi using Devanagari script."
				: "Write every question, option and explanation in English.";
		String facts = withSources
				? "Use only facts that the SOURCES state, never your own memory. source is the id of the source"
						+ " that states the answer, for example \"S2\"."
				: "Facts must be accurate and well known. Set source to \"none\".";
		return """
				You write multiple-choice general knowledge questions for short quiz videos.
				Rules:
				- Each question asks for exactly one fact. All 4 options are the same kind of answer as the
				  question asks for (for example all years, all cities or all people). Exactly one is correct.
				- correctAnswer is the correct option, copied exactly from options.
				- explanation states the correct answer in one sentence.
				- Question at most %d characters, each option at most %d, explanation at most %d characters.
				- Ask about the topic itself, never about the SOURCES, websites, apps or articles
				  (no "according to ..." or "in the ... app").
				- Do not repeat questions.
				- %s
				- %s
				""".formatted(GkQuestion.MAX_QUESTION_CHARS, GkQuestion.MAX_OPTION_CHARS,
				GkQuestion.MAX_EXPLANATION_CHARS, facts, language);
	}

	private static String userPrompt(VideoRequest request, int count, String sources, List<GkQuestion> accepted,
			List<String> feedback) {
		StringBuilder prompt = new StringBuilder();
		if (!sources.isBlank()) {
			prompt.append("SOURCES:\n").append(sources).append("\n\n");
		}
		prompt.append("Topic: ").append(request.topic()).append('\n');
		prompt.append("Number of questions: ").append(count).append('\n');
		prompt.append("Difficulty: ").append(request.difficulty()).append('\n');
		if (!accepted.isEmpty()) {
			prompt.append("Already used, do not repeat:\n");
			accepted.forEach(q -> prompt.append("- ").append(q.question()).append('\n'));
		}
		if (!feedback.isEmpty()) {
			prompt.append("Fix these problems from the previous attempt:\n");
			feedback.forEach(problem -> prompt.append("- ").append(problem).append('\n'));
		}
		return prompt.toString();
	}

	/** Accepts {"questions": [...]}, a bare array, or a single question object. */
	static DraftSet parse(String reply) {
		return new DraftSet(parseList(reply, "questions", DraftQuestion.class));
	}

	static VerdictSet parseVerdicts(String reply) {
		return new VerdictSet(parseList(reply, "verdicts", Verdict.class));
	}

	private static <T> List<T> parseList(String reply, String field, Class<T> type) {
		if (reply == null) {
			throw new IllegalArgumentException("empty reply");
		}
		String json = reply.strip();
		int brace = json.indexOf('{');
		int bracket = json.indexOf('[');
		int start = brace < 0 ? bracket : bracket < 0 ? brace : Math.min(brace, bracket);
		int end = Math.max(json.lastIndexOf('}'), json.lastIndexOf(']'));
		if (start < 0 || end <= start) {
			throw new IllegalArgumentException("no JSON found in reply");
		}
		JsonNode root = JSON.readTree(json.substring(start, end + 1));
		JsonNode list = root.isArray() ? root : root.has(field) ? root.get(field) : null;
		Function<JsonNode, T> read = node -> JSON.treeToValue(node, type);
		if (list == null) {
			return List.of(read.apply(root));
		}
		List<T> items = new ArrayList<>();
		list.forEach(node -> items.add(read.apply(node)));
		return items;
	}

	static List<GkQuestion> validate(DraftSet set, List<String> problems) {
		List<GkQuestion> valid = new ArrayList<>();
		if (set == null || set.questions() == null || set.questions().isEmpty()) {
			problems.add("no questions were returned");
			return valid;
		}
		Set<String> seen = new HashSet<>();
		int number = 0;
		for (DraftQuestion q : set.questions()) {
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
			List<String> options = q.options().stream().map(o -> OPTION_PREFIX.matcher(o.strip()).replaceFirst(""))
				.toList();
			if (options.stream().map(QuestionGenerator::normalize).distinct().count() != 4) {
				problems.add("question " + number + " has duplicate options");
				continue;
			}
			int answerIndex = resolveAnswer(options, q.correctAnswer());
			if (answerIndex < 0) {
				problems.add("question " + number + ": correctAnswer must be copied exactly from one of its options");
				continue;
			}
			if (q.question().length() > GkQuestion.MAX_QUESTION_CHARS + 40
					|| options.stream().anyMatch(o -> o.length() > GkQuestion.MAX_OPTION_CHARS + 20)) {
				problems.add("question " + number + " is too long for the screen");
				continue;
			}
			if (!seen.add(normalize(q.question()))) {
				problems.add("question " + number + " is a duplicate");
				continue;
			}
			if (ABOUT_SOURCES.matcher(q.question()).find()) {
				problems.add("question " + number + " is about the sources; ask about the topic itself");
				continue;
			}
			String explanation = q.explanation() == null ? "" : q.explanation().strip();
			String conflict = explanationConflict(options, answerIndex, explanation);
			if (conflict != null) {
				problems.add("question " + number + ": the explanation supports \"" + conflict
						+ "\" but correctAnswer is \"" + options.get(answerIndex) + "\"; make them agree");
				continue;
			}
			if (explanation.length() > GkQuestion.MAX_EXPLANATION_CHARS + 60) {
				explanation = explanation.substring(0, GkQuestion.MAX_EXPLANATION_CHARS) + "...";
			}
			valid.add(new GkQuestion(q.question().strip(), options, answerIndex, explanation, visual(q.visual())));
		}
		return valid;
	}

	private static QuestionVisual visual(DraftVisual draft) {
		if (draft == null || draft.provider() == null || draft.provider().isBlank()
				|| "null".equalsIgnoreCase(draft.provider().strip()) || draft.subject() == null
				|| draft.subject().isBlank()) {
			return null;
		}
		String role = draft.role() == null ? QuestionVisual.CONTEXT : draft.role().strip().toLowerCase(Locale.ROOT);
		return new QuestionVisual(draft.provider().strip(), draft.subject().strip(), role, draft.kind(),
				draft.country(), null);
	}

	/** Finds the option an answer refers to: exact text, a letter A-D, or one unique partial match. */
	static int resolveAnswer(List<String> options, String answer) {
		if (answer == null || answer.isBlank()) {
			return -1;
		}
		String raw = answer.strip();
		if (raw.length() == 1 && "ABCDabcd".indexOf(raw.charAt(0)) >= 0) {
			return Character.toUpperCase(raw.charAt(0)) - 'A';
		}
		String wanted = normalize(OPTION_PREFIX.matcher(raw).replaceFirst(""));
		if (wanted.isEmpty()) {
			return -1;
		}
		for (int i = 0; i < options.size(); i++) {
			if (normalize(options.get(i)).equals(wanted)) {
				return i;
			}
		}
		int found = -1;
		for (int i = 0; i < options.size(); i++) {
			String option = normalize(options.get(i));
			if (!option.isEmpty() && (wanted.contains(option) || option.contains(wanted))) {
				if (found >= 0) {
					return -1;
				}
				found = i;
			}
		}
		return found;
	}

	/** Returns the other option the explanation names when it does not name the marked answer. */
	static String explanationConflict(List<String> options, int answerIndex, String explanation) {
		String text = " " + normalize(explanation) + " ";
		if (text.isBlank() || mentions(text, options.get(answerIndex))) {
			return null;
		}
		for (int i = 0; i < options.size(); i++) {
			if (i != answerIndex && mentions(text, options.get(i))) {
				return options.get(i);
			}
		}
		return null;
	}

	private static boolean mentions(String paddedText, String option) {
		String normalized = normalize(option);
		return normalized.length() >= 3 && paddedText.contains(" " + normalized + " ");
	}

	static String normalize(String text) {
		return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}।]+", " ").strip();
	}

	/** A question as the model writes it; the answer is text so code can find its position. */
	public record DraftQuestion(String question, List<String> options, String correctAnswer, String explanation,
			String source, DraftVisual visual) {

		public DraftQuestion(String question, List<String> options, String correctAnswer, String explanation,
				String source) {
			this(question, options, correctAnswer, explanation, source, null);
		}
	}

	/** Optional picture; null when the question has none. */
	public record DraftVisual(String provider, String subject, String role, String kind, String country) {
	}

	public record DraftSet(List<DraftQuestion> questions) {
	}

	public record Verdict(Integer number, Boolean supported, String answer, String evidence) {
	}

	public record VerdictSet(List<Verdict> verdicts) {
	}

	/** Per-run search tool that keeps every result so they reach question writing unchanged. */
	public static final class CollectingSearch {

		private final TavilyTools tavily;

		private final Map<String, TavilyTools.SearchHit> hits = new LinkedHashMap<>();

		CollectingSearch(TavilyTools tavily) {
			this.tavily = tavily;
		}

		@Tool(name = "webSearch",
				description = "Search the web for factual information. Returns results with title, url and text.")
		public String webSearch(@ToolParam(description = "Search query, at most 200 characters") String query,
				@ToolParam(description = "Number of results, 1 to 5", required = false) Integer maxResults) {
			List<TavilyTools.SearchHit> found = tavily.search(query,
					maxResults == null ? tavily.settings().maxResults() : maxResults, false);
			found.forEach(hit -> hits.putIfAbsent(hit.url(), hit));
			return TavilyTools.format(found);
		}

		List<TavilyTools.SearchHit> hits() {
			return List.copyOf(hits.values());
		}

	}

}
