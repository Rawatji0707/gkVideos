package com.gkvideos.video;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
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
import com.gkvideos.tools.WikipediaTools;
import com.gkvideos.visual.VisualResolver;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plans famous angles on a topic, researches each angle on Wikipedia (with Tavily as fallback),
 * writes multiple-choice questions grounded in each angle's context, verifies every answer
 * against its own source, and uses a separate editor call to rank and keep the most engaging ones.
 */
@Service
public class QuestionGenerator {

	private static final Logger log = LoggerFactory.getLogger(QuestionGenerator.class);

	private static final int MAX_ATTEMPTS = 3;

	private static final int FACT_CHECK_RESULTS = 2;

	private static final int FACT_CHECK_SNIPPET_CHARS = 600;

	private static final int ANGLE_CONCURRENCY = 3;

	private static final Pattern OPTION_PREFIX = Pattern.compile("^\\(?[A-Da-d][).:\\-]\\s+");

	private static final Pattern ANGLE_HEADER = Pattern.compile("(?m)^\\[(A\\d+)]\\s*");

	private static final Pattern ABOUT_SOURCES = Pattern.compile(
			"(?i)(\\baccording to (the )?(sources?|articles?|website|page|text)\\b|\\bthe (sources|article|website|web ?page)\\b"
					+ "|\\b(in|of|on|from) the [\\w\\s'-]{0,50}\\b(app|website|article)\\b)");

	private static final BeanOutputConverter<AnglePlan> PLAN_FORMAT = new BeanOutputConverter<>(AnglePlan.class);

	private static final BeanOutputConverter<DraftSet> FORMAT = new BeanOutputConverter<>(DraftSet.class);

	private static final BeanOutputConverter<VerdictSet> VERDICT_FORMAT = new BeanOutputConverter<>(VerdictSet.class);

	private static final BeanOutputConverter<JudgmentSet> JUDGE_FORMAT = new BeanOutputConverter<>(JudgmentSet.class);

	private static final JsonMapper JSON = JsonMapper.builder()
		.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
		.build();

	private static final String PLAN_SYSTEM = """
			You plan famous, engaging question angles for a short vertical general-knowledge quiz video.
			Audience: ordinary adults (15–45) scrolling short videos. Viewers stay when they recognise
			the subject right away ("I know this!"), and swipe away from obscure textbook details.
			Rules:
			- Propose distinct, well-known angles on the topic: famous landmarks, iconic records
			  (largest, longest, highest, first, smallest), nicknames, capitals, signature works, or
			  facts taught in school and widely known among casual fans of the topic.
			- Every angle must lead to a DIFFERENT answer. Never propose two angles about the same fact.
			- Follow the requested difficulty mix ("easy", "medium", "hard"). Even a "hard" angle must
			  be about something famous — hard because of close contenders, never obscure bureaucracy,
			  minor officials, committee names, Act/article numbers, or rankings that change every year.
			- Words like maps, flags, pictures or photos in the topic describe how the quiz looks, not
			  websites or apps: plan angles about the real countries, places or flags themselves.
			- Always write angle and query in English, even when the final quiz will be in Hindi, so
			  English Wikipedia can look each fact up accurately.
			- query is 2 to 6 English words for Wikipedia search: include the specific Wikipedia article
			  or entity name together with the key attribute so it lands on the exact article rather than
			  an unrelated global list (for example "Kangchenjunga highest mountain India",
			  "Godavari River longest peninsular India", "Ladakh largest union territory India",
			  "Jaipur Pink City").""";

	private static final String VERIFY_SYSTEM = """
			You check quiz questions against SOURCES. Judge only by the SOURCES, never by your own memory.
			For each question, look for the sentence in the SOURCES that answers it.
			- If the SOURCES state the answer: supported is true, answer is the option that the SOURCES
			  support, copied exactly, and evidence is the short quote from the SOURCES.
			- If the SOURCES do not state the answer: supported is false, answer and evidence are empty.""";

	private static final String VERIFY_EACH_SYSTEM = """
			You check quiz questions against SOURCES. Each question has its own SOURCE block right above it.
			Judge each question ONLY by its own SOURCE block, never by your own memory or another question's block.
			- If its SOURCE block states the answer: supported is true, answer is the option that the SOURCE
			  block supports, copied exactly, and evidence is the short quote from that SOURCE block.
			- If its SOURCE block does not state the answer: supported is false, answer and evidence are empty.""";

	private static final String JUDGE_SYSTEM = """
			You are a strict quiz editor choosing the best questions for a short vertical GK video.
			Viewers swipe away if a question feels like obscure trivia, dry bureaucracy, or has bad options.
			Score every question honestly from 1 to 5 on three criteria:
			- familiarity (1 to 5): how widely known this fact is among casual viewers interested in the topic.
			  5 = headline fact almost everyone recognises right away;
			  4 = mainstream, well-known fact most school-educated viewers know or can figure out;
			  3 = fair challenge about a famous subject (good for a final hard question);
			  2 = niche exam/textbook detail most people have never heard of;
			  1 = esoteric minutiae almost nobody knows.
			- engagement (1 to 5): how punchy and fun the question is in a 5-second video
			  (5 = instant curiosity or "I know this!"; 1 = dry definition, awkward wording, or dull statistic).
			- distractors (1 to 5): quality of the 3 wrong options
			  (5 = all 3 are famous, believable contenders of the exact same kind;
			   1 = giveaway throwaways, mismatched types, or a second arguably right answer).
			Also set difficulty to "easy", "medium" or "hard" for a general viewer, and give a short reason.
			Be strict: never give 4 or 5 familiarity to obscure facts.""";

	private final LlmRouter router;

	private final AgentLoop agentLoop;

	private final WikipediaTools wikipedia;

	private final TavilyTools tavily;

	private final WebSearchLog searchLog;

	private final VisualResolver visuals;

	public QuestionGenerator(LlmRouter router, AgentLoop agentLoop, WikipediaTools wikipedia, TavilyTools tavily,
			WebSearchLog searchLog, VisualResolver visuals) {
		this.router = router;
		this.agentLoop = agentLoop;
		this.wikipedia = wikipedia;
		this.tavily = tavily;
		this.searchLog = searchLog;
		this.visuals = visuals;
	}

	/**
	 * Researches the topic: news search for current affairs, or planned angles looked up one by
	 * one on Wikipedia (with Tavily fallback) for general knowledge.
	 */
	public String research(VideoRequest request, Consumer<String> progress) {
		if (request.currentAffairs()) {
			if (!tavily.enabled()) {
				progress.accept("TAVILY_API_KEY is not set, so questions use the model's own knowledge");
				return "";
			}
			List<TavilyTools.SearchHit> hits = newsSearch(request, progress);
			String sources = formatSources(hits, tavily.settings().maxSourceChars());
			searchLog.sources(sources);
			progress.accept("Web search results saved to " + searchLog.file());
			return sources;
		}
		if (!wikipedia.enabled() && !tavily.enabled()) {
			progress.accept("Wikipedia and Tavily search are disabled, so questions use the model's own knowledge");
			return "";
		}
		String sources = researchByAngles(request, angleCount(request.questionCount()), List.of(), null, progress);
		searchLog.sources(sources);
		progress.accept("Research saved to " + searchLog.file());
		return sources;
	}

	static int angleCount(int questionCount) {
		return Math.min(Math.max(questionCount * 2 + 2, 8), 12);
	}

	private String researchByAngles(VideoRequest request, int targetAngles, List<GkQuestion> used, String instruction,
			Consumer<String> progress) {
		progress.accept("Planning " + targetAngles + " famous quiz angles on " + request.topic());
		List<PlannedAngle> angles = planAngles(request, targetAngles, used, instruction);
		if (!angles.isEmpty()) {
			searchLog.plan(angles.stream()
				.map(a -> "[" + a.difficulty() + "] " + a.angle() + "  (query: " + a.query() + ")")
				.toList());
			progress.accept("Researching " + angles.size() + " angles (Wikipedia first, Tavily fallback)");
			String byAngle = lookupAngles(angles);
			if (!byAngle.isBlank()) {
				return byAngle;
			}
		}
		if (tavily.enabled()) {
			progress.accept("Angle lookup returned no sources; falling back to topic web search");
			return formatSources(agentSearch(request, progress), tavily.settings().maxSourceChars());
		}
		return wikipedia.lookup(request.topic())
			.map(hit -> formatSources(List.of(hit), 6000))
			.orElse("");
	}

	private List<PlannedAngle> planAngles(VideoRequest request, int count, List<GkQuestion> used, String instruction) {
		String prompt = planPrompt(request, count, used, instruction) + "\n" + PLAN_FORMAT.getFormat();
		try {
			AnglePlan plan = router.call("plan",
					client -> parseAngles(client.prompt().system(PLAN_SYSTEM).user(prompt).call().content()));
			return cleanAngles(plan, count);
		}
		catch (RuntimeException ex) {
			log.warn("Angle planning failed, falling back to direct search: {}", ex.getMessage());
			return List.of();
		}
	}

	static String planPrompt(VideoRequest request, int count, List<GkQuestion> used, String instruction) {
		StringBuilder prompt = new StringBuilder();
		prompt.append("Topic: ").append(request.topic()).append('\n');
		prompt.append("Number of angles: ").append(count).append('\n');
		prompt.append("Difficulty mix: ").append(describeMix(difficultyMix(request.difficulty(), count))).append('\n');
		if (VideoRequest.VISUALS_ON.equals(request.visuals())) {
			prompt.append("Visuals: on (prefer angles about places, flags or landmarks that can be pictured)\n");
		}
		if (instruction != null && !instruction.isBlank()) {
			prompt.append("The reviewer asked for: ").append(instruction.strip()).append('\n');
		}
		if (!used.isEmpty()) {
			prompt.append("Already used — do NOT repeat these questions or their answers:\n");
			used.forEach(q -> prompt.append("- ").append(q.question()).append(" (answer: ").append(q.answer())
				.append(")\n"));
		}
		return prompt.toString();
	}

	static List<PlannedAngle> cleanAngles(AnglePlan plan, int limit) {
		if (plan == null || plan.angles() == null) {
			return List.of();
		}
		List<PlannedAngle> cleaned = new ArrayList<>();
		Set<String> seenAngles = new HashSet<>();
		Set<String> seenQueries = new HashSet<>();
		for (PlannedAngle item : plan.angles()) {
			if (item == null || item.query() == null || item.query().isBlank()) {
				continue;
			}
			String angle = item.angle() == null || item.angle().isBlank() ? item.query().strip() : item.angle().strip();
			String query = trim(item.query().strip(), 160);
			if (!seenAngles.add(normalize(angle)) || !seenQueries.add(normalize(query))) {
				continue;
			}
			String difficulty = GkQuestion.difficultyOf(item.difficulty());
			cleaned.add(new PlannedAngle(angle, query, difficulty == null ? "medium" : difficulty));
			if (cleaned.size() >= limit) {
				break;
			}
		}
		return cleaned;
	}

	private String lookupAngles(List<PlannedAngle> angles) {
		Map<String, String> mdc = MDC.getCopyOfContextMap();
		List<CompletableFuture<Optional<ResearchedAngle>>> futures;
		try (ExecutorService pool = Executors.newFixedThreadPool(ANGLE_CONCURRENCY,
				Thread.ofVirtual().name("angle-lookup-", 0).factory())) {
			futures = angles.stream()
				.map(angle -> CompletableFuture.supplyAsync(() -> withMdc(mdc, () -> lookupOneAngle(angle)), pool))
				.toList();
		}
		StringBuilder out = new StringBuilder();
		int index = 0;
		for (CompletableFuture<Optional<ResearchedAngle>> future : futures) {
			Optional<ResearchedAngle> resolved = future.join();
			if (resolved.isEmpty()) {
				continue;
			}
			index++;
			ResearchedAngle r = resolved.get();
			out.append("[A").append(index).append("] Angle: ").append(r.angle().angle())
				.append(" (difficulty: ").append(r.angle().difficulty()).append(")\n")
				.append("Source: ").append(r.title()).append(" (").append(r.url()).append(")\n")
				.append(r.excerpt()).append("\n\n");
		}
		return out.toString().strip();
	}

	private Optional<ResearchedAngle> lookupOneAngle(PlannedAngle angle) {
		Optional<TavilyTools.SearchHit> wiki = wikipedia.lookup(angle.query());
		if (wiki.isPresent()) {
			TavilyTools.SearchHit hit = wiki.get();
			return Optional.of(new ResearchedAngle(angle, hit.title(), hit.url(), hit.snippet()));
		}
		if (tavily.enabled()) {
			try {
				List<TavilyTools.SearchHit> hits = tavily.searchBasic(angle.query(), 2);
				if (!hits.isEmpty()) {
					TavilyTools.SearchHit primary = hits.get(0);
					String combined = hits.size() == 1 ? primary.snippet()
							: primary.snippet() + "\nRelated (" + hits.get(1).title() + "): " + hits.get(1).snippet();
					return Optional.of(new ResearchedAngle(angle, primary.title(), primary.url(),
							trim(combined, 1200)));
				}
			}
			catch (RuntimeException ex) {
				log.warn("Tavily fallback failed for angle '{}': {}", angle.query(), ex.getMessage());
			}
		}
		return Optional.empty();
	}

	private static <T> T withMdc(Map<String, String> mdc, java.util.function.Supplier<T> task) {
		if (mdc != null) {
			MDC.setContextMap(mdc);
		}
		try {
			return task.get();
		}
		finally {
			MDC.clear();
		}
	}

	private List<TavilyTools.SearchHit> newsSearch(VideoRequest request, Consumer<String> progress) {
		progress.accept("Searching the news for: " + request.topic());
		return tavily.search(request.topic() + " latest news", tavily.settings().maxResults(), true);
	}

	private List<TavilyTools.SearchHit> agentSearch(VideoRequest request, Consumer<String> progress) {
		String system = """
				You plan web searches for a general knowledge quiz watched by ordinary people, so it needs
				the topic's best-known, most talked-about facts, not obscure details. Call webSearch two or
				three times with different queries, for example:
				- "<topic> GK questions and answers" (quiz and exam-prep pages list the facts people know)
				- "famous facts about <topic>" or "interesting facts about <topic>"
				- "<topic> records, firsts and largest" (superlatives make engaging questions)
				Do not answer from memory. When the searches are done, reply DONE.
				Words like maps, flags, pictures, photos or images describe how the quiz looks, not what it
				is about: for "maps of countries" search facts about the countries themselves (location,
				neighbours, capitals, size), never websites or apps that sell or list maps.""";
		List<TavilyTools.SearchHit> hits = router.callRoute("research", route -> {
			CollectingSearch search = new CollectingSearch(tavily);
			ToolPolicy policy = ToolPolicy.builder()
				.allow("webSearch", 3, args -> {
					String query = args.path("query").asString("");
					if (query.isBlank()) {
						return "query is required";
					}
					return query.length() > 200 ? "query must be at most 200 characters" : null;
				})
				.maxSteps(4)
				.maxResultChars(3000)
				.build();
			agentLoop.run("research", route.model(),
					List.of(new SystemMessage(system), new UserMessage("Topic: " + request.topic())),
					List.of(ToolCallbacks.from(search)), policy, progress);
			return search.hits();
		});
		if (hits.isEmpty()) {
			progress.accept("The model made no search, searching the topic directly");
			return tavily.search(request.topic() + " GK questions and answers", tavily.settings().maxResults(), false);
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

	/** Parses `[A1] ... [A2] ...` blocks keyed by `"A1"`, `"A2"`, ... in order. */
	static Map<String, String> parseAngleBlocks(String sources) {
		Map<String, String> blocks = new LinkedHashMap<>();
		if (sources == null || sources.isBlank()) {
			return blocks;
		}
		Matcher matcher = ANGLE_HEADER.matcher(sources);
		List<String> ids = new ArrayList<>();
		List<Integer> starts = new ArrayList<>();
		while (matcher.find()) {
			ids.add(matcher.group(1));
			starts.add(matcher.start());
		}
		for (int i = 0; i < ids.size(); i++) {
			int end = i + 1 < starts.size() ? starts.get(i + 1) : sources.length();
			blocks.put(ids.get(i), sources.substring(starts.get(i), end).strip());
		}
		return blocks;
	}

	/** Writes {@code count} questions, easiest first. */
	public List<GkQuestion> generate(VideoRequest request, String sources, int count, Consumer<String> progress) {
		List<GkQuestion> written = write(request, sources, count, List.of(), List.of(), null, progress);
		if (written.isEmpty()) {
			throw new IllegalStateException("The model did not produce any questions that passed the checks");
		}
		// Easiest first, so the quiz builds up to its hardest question.
		written.sort(Comparator.comparingInt(GkQuestion::difficultyRank));
		return written;
	}

	public List<GkQuestion> generate(VideoRequest request, String sources, Consumer<String> progress) {
		return generate(request, sources, request.questionCount(), progress);
	}

	/**
	 * Writes {@code count} new questions for a quiz under review. Plans and researches fresh
	 * angles when not a current-affairs quiz so replacement requests get targeted sources.
	 */
	public List<GkQuestion> revise(VideoRequest request, String sources, int count, List<GkQuestion> kept,
			List<GkQuestion> dropped, String instruction, Consumer<String> progress) {
		String effectiveSources = sources;
		if (!request.currentAffairs() && (wikipedia.enabled() || tavily.enabled()) && count > 0) {
			List<GkQuestion> used = new ArrayList<>(kept);
			used.addAll(dropped);
			int targetAngles = Math.min(Math.max(count * 3, 4), 12);
			String fresh = researchByAngles(request, targetAngles, used, instruction, progress);
			if (!fresh.isBlank()) {
				searchLog.sources(fresh);
				effectiveSources = fresh;
			}
		}
		return write(request, effectiveSources, count, kept, dropped, instruction, progress);
	}

	private List<GkQuestion> write(VideoRequest request, String sources, int count, List<GkQuestion> kept,
			List<GkQuestion> dropped, String instruction, Consumer<String> progress) {
		Map<String, String> angleBlocks = parseAngleBlocks(sources);
		boolean hasAngles = !angleBlocks.isEmpty();
		int sharedSourceCount = hasAngles ? 0 : countSources(sources);
		int firstBatchTarget = hasAngles
				? Math.min(Math.min(angleBlocks.size(), count + 3), 11)
				: Math.min(count + 2, VideoJobService.MAX_CANDIDATES + 2);
		List<ScoredQuestion> accepted = new ArrayList<>();
		List<String> feedback = List.of();
		for (int attempt = 1; attempt <= MAX_ATTEMPTS && accepted.size() < count; attempt++) {
			int toWrite = attempt == 1 ? Math.max(count, firstBatchTarget)
					: Math.max(count - accepted.size() + 1, 2);
			progress.accept("Writing " + toWrite + " candidate questions (attempt " + attempt + ")");
			List<GkQuestion> used = new ArrayList<>(kept);
			used.addAll(dropped);
			accepted.forEach(s -> used.add(s.question()));
			String prompt = userPrompt(request, toWrite, sources, used, feedback, instruction) + "\n"
					+ FORMAT.getFormat();
			String system = systemPrompt(request, hasAngles, sharedSourceCount > 0) + visuals.promptRules(request);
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
			Map<GkQuestion, String> draftSources = new HashMap<>();
			List<GkQuestion> pictured = new ArrayList<>();
			for (ValidatedDraft item : validateWithSource(set, problems)) {
				GkQuestion q = item.question();
				List<GkQuestion> earlier = new ArrayList<>(kept);
				accepted.forEach(s -> earlier.add(s.question()));
				earlier.addAll(drafted);
				if (earlier.stream().anyMatch(a -> normalize(a.question()).equals(normalize(q.question())))
						|| dropped.stream().anyMatch(a -> normalize(a.question()).equals(normalize(q.question())))) {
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
						GkQuestion resolved = resolution.question();
						drafted.add(resolved);
						draftSources.put(resolved, item.source());
						if (q.visual() != null && q.visual().identify() && resolved.hasPicture()) {
							pictured.add(resolved);
						}
					}
					else {
						problems.add(resolution.problem());
					}
				}
			}
			// A question written to ask what its picture shows takes its answer from the picture tool.
			List<GkQuestion> toVerify = drafted.stream().filter(q -> !pictured.contains(q)).toList();
			if (!toVerify.isEmpty() && (hasAngles || sharedSourceCount > 0 || wikipedia.enabled() || tavily.enabled())) {
				List<GkQuestion> verified = verifyCandidates(toVerify, draftSources, angleBlocks, sources,
						sharedSourceCount, attempt, problems, progress);
				drafted = drafted.stream().filter(q -> pictured.contains(q) || verified.contains(q)).toList();
			}
			if (!drafted.isEmpty()) {
				progress.accept("Scoring " + drafted.size() + " verified questions with the quiz editor");
				List<ScoredQuestion> judged = judge(request, drafted, attempt, problems);
				accepted.addAll(judged);
				log.info("Question attempt {} kept {} of {} verified questions ({} total), problems: {}", attempt,
						judged.size(), drafted.size(), accepted.size(), problems);
			}
			else {
				log.info("Question attempt {} produced 0 verified questions ({} total), problems: {}", attempt,
						accepted.size(), problems);
			}
			feedback = problems;
		}
		List<GkQuestion> chosen = selectBest(accepted, count, request.difficulty());
		if (chosen.size() < count) {
			progress.accept("Only " + chosen.size() + " of " + count + " questions passed the checks");
		}
		if ((wikipedia.enabled() || tavily.enabled()) && !chosen.isEmpty()) {
			searchLog.questions(chosen);
		}
		return new ArrayList<>(chosen);
	}

	private List<GkQuestion> verifyCandidates(List<GkQuestion> toVerify, Map<GkQuestion, String> draftSources,
			Map<String, String> angleBlocks, String sharedSources, int sharedSourceCount, int attempt,
			List<String> problems, Consumer<String> progress) {
		List<GkQuestion> verified = new ArrayList<>();
		List<GkQuestion> unstated = new ArrayList<>();
		if (!angleBlocks.isEmpty()) {
			List<GkQuestion> matched = new ArrayList<>();
			List<String> contexts = new ArrayList<>();
			for (GkQuestion q : toVerify) {
				String context = resolveAngleContext(draftSources.get(q), q, angleBlocks);
				if (context != null) {
					matched.add(q);
					contexts.add(context);
				}
				else {
					unstated.add(q);
				}
			}
			if (!matched.isEmpty()) {
				progress.accept("Checking " + matched.size() + " answers against their per-question sources");
				verified.addAll(verifyAgainstAngles(matched, contexts, attempt, problems, unstated));
			}
		}
		else if (sharedSourceCount > 0) {
			progress.accept("Checking " + toVerify.size() + " answers against the sources");
			verified.addAll(verify(sharedSources, toVerify, attempt, problems, unstated));
		}
		else {
			unstated.addAll(toVerify);
		}
		if (!unstated.isEmpty() && (wikipedia.enabled() || tavily.enabled())) {
			progress.accept("Fact-checking " + unstated.size() + " answers with targeted lookups");
			verified.addAll(factCheck(unstated, attempt, problems));
		}
		else if (!unstated.isEmpty()) {
			verified.addAll(unstated);
		}
		return verified;
	}

	/**
	 * Finds the `[Ai]` block for a question: its cited source id ( plus the best-matching block
	 * when the cited block does not mention the answer, in case of an off-by-one citation).
	 */
	static String resolveAngleContext(String rawSource, GkQuestion question, Map<String, String> angleBlocks) {
		if (angleBlocks.isEmpty()) {
			return null;
		}
		String citedId = normalizeAngleId(rawSource, angleBlocks);
		String cited = citedId == null ? null : angleBlocks.get(citedId);
		String answerNorm = normalize(question.answer());
		if (cited != null && !answerNorm.isEmpty() && normalize(cited).contains(answerNorm)) {
			return cited;
		}
		String best = null;
		int bestScore = 0;
		String[] qWords = normalize(question.question()).split(" ");
		for (Map.Entry<String, String> entry : angleBlocks.entrySet()) {
			if (entry.getKey().equals(citedId)) {
				continue;
			}
			String normBlock = " " + normalize(entry.getValue()) + " ";
			int score = !answerNorm.isEmpty() && normBlock.contains(" " + answerNorm + " ") ? 5 : 0;
			for (String w : qWords) {
				if (w.length() >= 4 && normBlock.contains(" " + w + " ")) {
					score++;
				}
			}
			if (score > bestScore) {
				bestScore = score;
				best = entry.getValue();
			}
		}
		if (cited != null && best != null && bestScore >= 5) {
			return cited + "\n\n" + best;
		}
		return cited != null ? cited : (bestScore >= 5 ? best : null);
	}

	static String normalizeAngleId(String raw, Map<String, String> angleBlocks) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String clean = raw.replaceAll("[\\[\\]\\s]", "").toUpperCase(Locale.ROOT);
		if (angleBlocks.containsKey(clean)) {
			return clean;
		}
		if (clean.startsWith("S") && angleBlocks.containsKey("A" + clean.substring(1))) {
			return "A" + clean.substring(1);
		}
		if (clean.chars().allMatch(Character::isDigit) && angleBlocks.containsKey("A" + clean)) {
			return "A" + clean;
		}
		return null;
	}

	/**
	 * Looks up each unstated question on Wikipedia first, falling back to Tavily basic search,
	 * and verifies each question against its own lookup result.
	 */
	private List<GkQuestion> factCheck(List<GkQuestion> questions, int attempt, List<String> problems) {
		List<GkQuestion> checkable = new ArrayList<>();
		List<String> contexts = new ArrayList<>();
		List<GkQuestion> unsearchableHindi = new ArrayList<>();
		for (GkQuestion q : questions) {
			String context = lookupForQuestion(q);
			if (context != null) {
				checkable.add(q);
				contexts.add(context);
			}
			else if (!tavily.enabled() && hasDevanagari(q.question())) {
				// English Wikipedia cannot search Devanagari directly when Tavily is off.
				unsearchableHindi.add(q);
			}
			else {
				problems.add("\"" + q.question()
						+ "\" could not be confirmed on Wikipedia or the web; ask about a well-documented fact");
			}
		}
		List<GkQuestion> verified = new ArrayList<>(unsearchableHindi);
		if (!checkable.isEmpty()) {
			verified.addAll(verifyAgainstAngles(checkable, contexts, attempt, problems, null));
		}
		return verified;
	}

	private String lookupForQuestion(GkQuestion q) {
		Optional<TavilyTools.SearchHit> wiki = wikipedia.lookup(q.question() + " " + q.answer());
		if (wiki.isEmpty()) {
			wiki = wikipedia.lookup(q.question());
		}
		if (wiki.isPresent()) {
			TavilyTools.SearchHit hit = wiki.get();
			return hit.title() + " (" + hit.url() + ")\n" + trim(hit.snippet(), FACT_CHECK_SNIPPET_CHARS * 2);
		}
		if (tavily.enabled()) {
			try {
				List<TavilyTools.SearchHit> hits = tavily.searchBasic(q.question(), FACT_CHECK_RESULTS);
				if (!hits.isEmpty()) {
					StringBuilder sb = new StringBuilder();
					for (TavilyTools.SearchHit hit : hits) {
						sb.append(hit.title()).append(" (").append(hit.url()).append(")\n")
							.append(trim(hit.snippet(), FACT_CHECK_SNIPPET_CHARS)).append("\n\n");
					}
					return sb.toString().strip();
				}
			}
			catch (RuntimeException ex) {
				log.warn("Fact-check search failed for \"{}\": {}", q.question(), ex.getMessage());
			}
		}
		return null;
	}

	private List<GkQuestion> verifyAgainstAngles(List<GkQuestion> questions, List<String> contexts, int attempt,
			List<String> problems, List<GkQuestion> unstated) {
		String prompt = verifyAnglesPrompt(questions, contexts) + "\n" + VERDICT_FORMAT.getFormat();
		VerdictSet verdicts;
		try {
			verdicts = router.call("verify",
					client -> parseVerdicts(client.prompt().system(VERIFY_EACH_SYSTEM).user(prompt).call().content()));
		}
		catch (RuntimeException ex) {
			log.warn("Per-angle verification failed, keeping questions unchecked: {}", ex.getMessage());
			searchLog.verification(attempt, List.of("Verification failed (" + ex.getMessage()
					+ "), questions were kept without the check"));
			return questions;
		}
		List<String> lines = new ArrayList<>();
		List<GkQuestion> kept = applyVerdicts(questions, verdicts, problems, lines, unstated);
		searchLog.verification(attempt, lines);
		return kept;
	}

	static String verifyAnglesPrompt(List<GkQuestion> questions, List<String> contexts) {
		StringBuilder prompt = new StringBuilder();
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			prompt.append("Question number ").append(i + 1).append(":\n")
				.append("SOURCE for Question ").append(i + 1).append(":\n")
				.append(contexts.get(i)).append("\n")
				.append("Question: ").append(q.question()).append('\n');
			for (int o = 0; o < q.options().size(); o++) {
				prompt.append("  ").append((char) ('A' + o)).append(") ").append(q.options().get(o)).append('\n');
			}
			prompt.append('\n');
		}
		prompt.append("Return one verdict per question, using the question number.");
		return prompt.toString();
	}

	private static String trim(String text, int max) {
		return text == null || text.length() <= max ? text : text.substring(0, max) + "...";
	}

	/**
	 * Checks answers against shared {@code sources}. Questions the sources say nothing about go to
	 * {@code unstated} when it is given, instead of being rejected.
	 */
	private List<GkQuestion> verify(String sources, List<GkQuestion> questions, int attempt, List<String> problems,
			List<GkQuestion> unstated) {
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
		List<GkQuestion> kept = applyVerdicts(questions, verdicts, problems, lines, unstated);
		searchLog.verification(attempt, lines);
		return kept;
	}

	static List<GkQuestion> applyVerdicts(List<GkQuestion> questions, VerdictSet verdicts, List<String> problems,
			List<String> lines) {
		return applyVerdicts(questions, verdicts, problems, lines, null);
	}

	static List<GkQuestion> applyVerdicts(List<GkQuestion> questions, VerdictSet verdicts, List<String> problems,
			List<String> lines, List<GkQuestion> unstated) {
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
			if (verdict == null && unstated != null) {
				unstated.add(q);
				lines.add("UNSTATED " + label + " | no verdict returned, fact-checking with a lookup");
				continue;
			}
			if (verdict == null) {
				lines.add("REJECTED " + label + " | no verdict returned");
				problems.add("\"" + q.question() + "\" could not be checked; ask about a well-documented fact");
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
			else if (unstated != null) {
				unstated.add(q);
				lines.add("UNSTATED " + label + " | answer not in the sources, fact-checking with a lookup");
			}
			else {
				lines.add("REJECTED " + label + " | answer not stated in the sources");
				problems.add("\"" + q.question() + "\" could not be confirmed by the sources or a lookup;"
						+ " ask about a well-documented fact");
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

	/** Separate editor call that scores familiarity, engagement and distractors, dropping weak items. */
	private List<ScoredQuestion> judge(VideoRequest request, List<GkQuestion> questions, int attempt,
			List<String> problems) {
		String prompt = judgePrompt(request, questions) + "\n" + JUDGE_FORMAT.getFormat();
		JudgmentSet judgments;
		try {
			judgments = router.call("judge",
					client -> parseJudgments(client.prompt().system(JUDGE_SYSTEM).user(prompt).call().content()));
		}
		catch (RuntimeException ex) {
			log.warn("Editor judgment failed, keeping verified questions with writer scores: {}", ex.getMessage());
			searchLog.judgments(attempt, List.of("Judgment failed (" + ex.getMessage() + "), kept writer scores"));
			return questions.stream().map(q -> new ScoredQuestion(q, q.familiarityScore() * 6)).toList();
		}
		List<String> lines = new ArrayList<>();
		List<ScoredQuestion> kept = applyJudgments(questions, judgments, problems, lines);
		searchLog.judgments(attempt, lines);
		return kept;
	}

	static String judgePrompt(VideoRequest request, List<GkQuestion> questions) {
		StringBuilder prompt = new StringBuilder();
		prompt.append("Topic: ").append(request.topic()).append('\n');
		prompt.append("Requested difficulty: ").append(request.difficulty()).append("\n\nQUESTIONS:\n");
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			prompt.append(i + 1).append(". ").append(q.question()).append('\n');
			for (int o = 0; o < q.options().size(); o++) {
				prompt.append("   ").append((char) ('A' + o)).append(") ").append(q.options().get(o))
					.append(o == q.answerIndex() ? " [correct]" : "").append('\n');
			}
		}
		prompt.append("\nReturn one judgment per question, using its 1-based number.");
		return prompt.toString();
	}

	static List<ScoredQuestion> applyJudgments(List<GkQuestion> questions, JudgmentSet judgments, List<String> problems,
			List<String> lines) {
		Map<Integer, Judgment> byNumber = new HashMap<>();
		if (judgments != null && judgments.judgments() != null) {
			for (Judgment j : judgments.judgments()) {
				if (j != null && j.number() != null) {
					byNumber.putIfAbsent(j.number(), j);
				}
			}
		}
		List<ScoredQuestion> kept = new ArrayList<>();
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			Judgment j = byNumber.get(i + 1);
			if (j == null) {
				kept.add(new ScoredQuestion(q, q.familiarityScore() * 6));
				lines.add("KEPT     Q" + (i + 1) + " (no judgment returned) \"" + q.question() + "\"");
				continue;
			}
			int fam = clampScore(j.familiarity(), q.familiarityScore());
			int eng = clampScore(j.engagement(), 4);
			int dis = clampScore(j.distractors(), 4);
			String diff = GkQuestion.difficultyOf(j.difficulty());
			if (diff == null) {
				diff = q.difficulty() != null ? q.difficulty() : (fam >= 5 ? "easy" : fam == 3 ? "hard" : "medium");
			}
			String why = j.reason() == null || j.reason().isBlank() ? "" : " — " + j.reason().strip();
			String summary = "Q" + (i + 1) + " [fam=" + fam + " eng=" + eng + " opt=" + dis + " " + diff + "] \""
					+ q.question() + "\"" + why;
			if (fam <= 2) {
				lines.add("REJECTED " + summary);
				problems.add("\"" + q.question() + "\" is too obscure for viewers" + why
						+ "; choose a more famous fact");
			}
			else if (eng <= 1 || dis <= 1 || (eng == 2 && dis == 2)) {
				lines.add("REJECTED " + summary);
				problems.add("\"" + q.question() + "\" had weak wording or wrong options" + why);
			}
			else {
				GkQuestion updated = new GkQuestion(q.question(), q.options(), q.answerIndex(), q.explanation(),
						q.visual(), diff, fam, q.answerMap());
				int total = fam * 3 + eng * 2 + dis;
				kept.add(new ScoredQuestion(updated, total));
				lines.add("OK (" + total + ")  " + summary);
			}
		}
		return kept;
	}

	private static int clampScore(Integer value, int fallback) {
		return value == null ? fallback : Math.max(1, Math.min(5, value));
	}

	/**
	 * Picks the highest-scoring {@code count} questions while keeping 70–80% easy/medium and
	 * reserving at least one hard finisher (when {@code count >= 3} and one is available).
	 */
	static List<GkQuestion> selectBest(List<ScoredQuestion> candidates, int count, String level) {
		List<ScoredQuestion> ranked = candidates.stream()
			.sorted(Comparator.comparingInt(ScoredQuestion::score)
				.thenComparingInt(s -> s.question().familiarityScore())
				.reversed())
			.toList();
		if (ranked.size() <= count) {
			return ranked.stream().map(ScoredQuestion::question).toList();
		}
		int[] mix = difficultyMix(level, count);
		int maxHard = mix[2];
		List<ScoredQuestion> picked = new ArrayList<>();
		int hardCount = 0;
		if (maxHard > 0) {
			Optional<ScoredQuestion> topHard = ranked.stream()
				.filter(s -> "hard".equals(s.question().difficulty()))
				.findFirst();
			if (topHard.isPresent()) {
				picked.add(topHard.get());
				hardCount = 1;
			}
		}
		for (ScoredQuestion candidate : ranked) {
			if (picked.size() >= count) {
				break;
			}
			if (picked.contains(candidate)) {
				continue;
			}
			boolean isHard = "hard".equals(candidate.question().difficulty());
			if (isHard && hardCount >= maxHard) {
				continue;
			}
			picked.add(candidate);
			if (isHard) {
				hardCount++;
			}
		}
		for (ScoredQuestion candidate : ranked) {
			if (picked.size() >= count) {
				break;
			}
			if (!picked.contains(candidate)) {
				picked.add(candidate);
			}
		}
		return picked.stream().map(ScoredQuestion::question).toList();
	}

	private static String systemPrompt(VideoRequest request, boolean hasAngles, boolean hasSharedSources) {
		String language = request.hindi()
				? "Write every question, option and explanation in Hindi using Devanagari script."
				: "Write every question, option and explanation in English.";
		String facts;
		if (hasAngles) {
			facts = "SOURCES lists researched angles [A1], [A2], ... Pick only angles whose entry clearly"
					+ " states the answer (skip any angle whose entry does not), write at most ONE question"
					+ " per angle using facts stated in that angle's entry, and set source to that angle's"
					+ " id, for example \"A3\".";
		}
		else if (hasSharedSources) {
			facts = "Prefer famous facts that the SOURCES state; source is the id of that source, for example"
					+ " \"S2\". You may also use a famous fact you are certain of that the SOURCES miss; set"
					+ " source to \"none\" and it will be checked with a lookup.";
		}
		else {
			facts = "Facts must be accurate and well known. Set source to \"none\".";
		}
		return """
				You write multiple-choice general knowledge questions for short quiz videos.
				Audience: an ordinary adult who finished school and scrolls short videos. They swipe away
				from questions nobody could know, and stay for ones that make them think "I know this!".
				A good question:
				- is about something famous: a landmark, record, first, largest or smallest, nickname, or
				  a fact taught in school or often seen in news, sport or films;
				- can be answered or confidently guessed by most viewers within a few seconds;
				- has 3 believable wrong options from the same family, so guessing is fun, not random.
				Avoid: exact years or numbers (unless iconic, like 1947), minor officials, committee or
				scheme names, Act or article numbers, statistics, rankings that change often, and
				"which of these is NOT" questions.
				Rules:
				- Each question asks for exactly one fact. All 4 options are the same kind of answer as the
				  question asks for (for example all years, all cities or all people). Exactly one is correct.
				- correctAnswer is the correct option, copied exactly from options.
				- explanation states the correct answer in one sentence.
				- difficulty is "easy", "medium" or "hard" for that audience, following the requested mix.
				  A hard question is still about something famous; it is hard because the options are
				  close, not because the fact is obscure.
				- familiarity is 1 to 5: 5 means almost every viewer knows it, 3 means about half do,
				  1 means almost nobody does. Easy and medium questions need 4 or 5, hard ones at least 3.
				  Be honest; low scores are rejected.
				- Question at most %d characters, each option at most %d, explanation at most %d characters.
				- Ask about the topic itself, never about the SOURCES, websites, apps or articles
				  (no "according to ..." or "in the ... app").
				- Do not repeat questions or answers.
				- %s
				- %s
				""".formatted(GkQuestion.MAX_QUESTION_CHARS, GkQuestion.MAX_OPTION_CHARS,
				GkQuestion.MAX_EXPLANATION_CHARS, facts, language);
	}

	static String userPrompt(VideoRequest request, int count, String sources, List<GkQuestion> used,
			List<String> feedback, String instruction) {
		StringBuilder prompt = new StringBuilder();
		if (!sources.isBlank()) {
			prompt.append("SOURCES:\n").append(sources).append("\n\n");
		}
		prompt.append("Topic: ").append(request.topic()).append('\n');
		prompt.append("Number of questions: ").append(count).append('\n');
		prompt.append("Difficulty: ").append(request.difficulty()).append(" (mix: ")
			.append(describeMix(difficultyMix(request.difficulty(), count))).append(")\n");
		if (instruction != null && !instruction.isBlank()) {
			prompt.append("The reviewer asked for: ").append(instruction.strip()).append('\n');
		}
		if (!used.isEmpty()) {
			prompt.append("Already used, do not repeat:\n");
			used.forEach(q -> prompt.append("- ").append(q.question()).append('\n'));
		}
		if (!feedback.isEmpty()) {
			prompt.append("Fix these problems from the previous attempt:\n");
			feedback.forEach(problem -> prompt.append("- ").append(problem).append('\n'));
		}
		return prompt.toString();
	}

	/**
	 * How many easy, medium and hard questions to write. Most are ones viewers can answer; a
	 * batch of three or more gets at least one hard question to end on.
	 */
	static int[] difficultyMix(String level, int count) {
		int hard;
		int easy;
		switch (level == null ? "medium" : level) {
			case "easy" -> {
				hard = count >= 4 ? 1 : 0;
				easy = Math.round(count * 0.6f);
			}
			case "hard" -> {
				hard = Math.max(count >= 3 ? 1 : 0, Math.round(count * 0.4f));
				easy = Math.round(count * 0.2f);
			}
			default -> {
				hard = Math.max(count >= 3 ? 1 : 0, Math.round(count * 0.2f));
				easy = Math.round(count * 0.4f);
			}
		}
		easy = Math.min(easy, count - hard);
		return new int[] { easy, count - easy - hard, hard };
	}

	private static String describeMix(int[] mix) {
		List<String> parts = new ArrayList<>();
		for (int i = 0; i < mix.length; i++) {
			if (mix[i] > 0) {
				parts.add(mix[i] + " " + GkQuestion.DIFFICULTIES.get(i));
			}
		}
		return String.join(", ", parts);
	}

	/** Accepts {"questions": [...]}, a bare array, or a single question object. */
	public static DraftSet parse(String reply) {
		return new DraftSet(parseList(reply, "questions", DraftQuestion.class));
	}

	static AnglePlan parseAngles(String reply) {
		return new AnglePlan(parseList(reply, "angles", PlannedAngle.class));
	}

	static VerdictSet parseVerdicts(String reply) {
		return new VerdictSet(parseList(reply, "verdicts", Verdict.class));
	}

	static JudgmentSet parseJudgments(String reply) {
		return new JudgmentSet(parseList(reply, "judgments", Judgment.class));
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

	/** Checks drafts written by a model or imported from a paste; reasons for every rejected one go to problems. */
	public static List<GkQuestion> validate(DraftSet set, List<String> problems) {
		return validateWithSource(set, problems).stream().map(ValidatedDraft::question).toList();
	}

	private static List<ValidatedDraft> validateWithSource(DraftSet set, List<String> problems) {
		List<ValidatedDraft> valid = new ArrayList<>();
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
			if (options.stream().map(QuestionGenerator::normalize).distinct().count() != 4
					|| hasNearDuplicateOptions(options)) {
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
			String difficulty = GkQuestion.difficultyOf(q.difficulty());
			Integer familiarity = GkQuestion.familiarityOf(q.familiarity());
			if (familiarity != null && familiarity < ("hard".equals(difficulty) ? 3 : 4)) {
				problems.add("\"" + q.question() + "\" is too obscure (familiarity " + familiarity
						+ "); ask about something most viewers have heard of");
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
			// Models tend to list the right answer first; place it at a random slot, never the same twice in a row.
			int slot = ThreadLocalRandom.current().nextInt(options.size());
			if (!valid.isEmpty() && slot == valid.get(valid.size() - 1).question().answerIndex()) {
				slot = (slot + 1 + ThreadLocalRandom.current().nextInt(options.size() - 1)) % options.size();
			}
			options = placeAnswer(options, answerIndex, slot);
			GkQuestion built = new GkQuestion(q.question().strip(), options, slot, explanation, visual(q.visual()),
					difficulty, familiarity);
			valid.add(new ValidatedDraft(built, q.source()));
		}
		return valid;
	}

	/** Reorders options so the one at {@code answerIndex} lands at {@code slot}; the others are shuffled. */
	static List<String> placeAnswer(List<String> options, int answerIndex, int slot) {
		List<String> others = new ArrayList<>(options);
		String answer = others.remove(answerIndex);
		Collections.shuffle(others);
		others.add(slot, answer);
		return List.copyOf(others);
	}

	/** Catches alternate spellings of the same name (e.g. Kanchenjunga vs Kangchenjunga) without touching years/numbers. */
	static boolean hasNearDuplicateOptions(List<String> options) {
		List<String> norms = options.stream().map(QuestionGenerator::normalize).toList();
		for (int i = 0; i < norms.size(); i++) {
			String a = norms.get(i);
			if (a.length() < 8 || a.chars().anyMatch(Character::isDigit)) {
				continue;
			}
			for (int j = i + 1; j < norms.size(); j++) {
				String b = norms.get(j);
				if (b.length() < 8 || b.chars().anyMatch(Character::isDigit) || Math.abs(a.length() - b.length()) > 2) {
					continue;
				}
				if (editDistance(a, b) <= 2) {
					return true;
				}
			}
		}
		return false;
	}

	private static int editDistance(String a, String b) {
		int[] prev = new int[b.length() + 1];
		int[] curr = new int[b.length() + 1];
		for (int j = 0; j <= b.length(); j++) {
			prev[j] = j;
		}
		for (int i = 1; i <= a.length(); i++) {
			curr[0] = i;
			for (int j = 1; j <= b.length(); j++) {
				int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
				curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
			}
			int[] tmp = prev;
			prev = curr;
			curr = tmp;
		}
		return prev[b.length()];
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

	private static boolean hasDevanagari(String text) {
		return text != null && text.codePoints().anyMatch(c -> c >= 0x0900 && c <= 0x097F);
	}

	static String normalize(String text) {
		return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}।]+", " ").strip();
	}

	public record PlannedAngle(String angle, String query, String difficulty) {
	}

	public record AnglePlan(List<PlannedAngle> angles) {
	}

	private record ResearchedAngle(PlannedAngle angle, String title, String url, String excerpt) {
	}

	private record ValidatedDraft(GkQuestion question, String source) {
	}

	record ScoredQuestion(GkQuestion question, int score) {
	}

	/** A question as the model writes it; the answer is text so code can find its position. */
	public record DraftQuestion(String question, List<String> options, String correctAnswer, String explanation,
			String source, String difficulty, Integer familiarity, DraftVisual visual) {

		public DraftQuestion(String question, List<String> options, String correctAnswer, String explanation,
				String source) {
			this(question, options, correctAnswer, explanation, source, null, null, null);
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

	public record Judgment(Integer number, Integer familiarity, Integer engagement, Integer distractors,
			String difficulty, String reason) {
	}

	public record JudgmentSet(List<Judgment> judgments) {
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
