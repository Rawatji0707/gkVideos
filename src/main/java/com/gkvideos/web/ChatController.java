package com.gkvideos.web;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.gkvideos.config.LlmRouter;
import com.gkvideos.importer.QuizImporter;
import com.gkvideos.importer.QuizPaste;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.JobStore;
import com.gkvideos.video.VideoJob;
import com.gkvideos.video.VideoJobService;
import com.gkvideos.video.VideoRequest;

import jakarta.annotation.PreDestroy;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Chat entry point. The model only extracts video details from each message; this class
 * merges them into a per-conversation draft, asks for whatever required detail is still
 * missing, and once complete starts a job and streams its progress on the same SSE response.
 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

	private static final Logger log = LoggerFactory.getLogger(ChatController.class);

	private static final int HISTORY_MESSAGES = 12;

	private static final BeanOutputConverter<Details> FORMAT = new BeanOutputConverter<>(Details.class);

	private static final JsonMapper JSON = JsonMapper.builder()
		.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
		.build();

	private static final String SYSTEM = """
			You read chat messages sent to a GK (general knowledge) quiz video maker and extract the
			video details the user has stated. Use null for anything the user did not state; never guess.
			- topic: the quiz subject, for example "Indian rivers" or "Solar System"
			- language: "en" if the user asks for English, "hi" if the user asks for Hindi or writes in Hindi
			- questionCount: number of questions, 1 to 10
			- difficulty: easy, medium or hard
			- currentAffairs: true only when the user asks for recent news or current affairs
			- theme: one of ocean, sunset, forest, galaxy, royal
			- visuals: "on" when the user wants pictures, images, maps or flags shown in the questions
			  (for example a map quiz or a flag quiz); "off" when the user wants questions only or no pictures
			Earlier messages are context; a short reply such as "Hindi" or "space" answers the
			assistant's previous question.""";

	private static final Pattern NAMES_LANGUAGE = Pattern.compile("(?i)english|hindi|हिंदी|हिन्दी|अंग्रेज़ी|अंग्रेजी");

	private static final BeanOutputConverter<ReviewAction> REVIEW_FORMAT = new BeanOutputConverter<>(ReviewAction.class);

	private final LlmRouter router;

	private final VideoJobService jobService;

	private final JobStore jobStore;

	private final Map<String, Deque<Message>> conversations = new ConcurrentHashMap<>();

	private final Map<String, Details> drafts = new ConcurrentHashMap<>();

	/** Conversation id to the job whose questions it is reviewing. */
	private final Map<String, String> reviews = new ConcurrentHashMap<>();

	private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
		Thread thread = new Thread(runnable, "chat");
		thread.setDaemon(true);
		return thread;
	});

	private final QuizImporter quizImporter;

	public ChatController(LlmRouter router, VideoJobService jobService, JobStore jobStore, QuizImporter quizImporter) {
		this.router = router;
		this.jobService = jobService;
		this.jobStore = jobStore;
		this.quizImporter = quizImporter;
	}

	@PostMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public SseEmitter chat(@RequestBody ChatRequest request) {
		String conversationId = request.conversationId() == null || request.conversationId().isBlank()
				? UUID.randomUUID().toString() : request.conversationId();
		String message = request.message() == null ? "" : request.message().strip();
		SseEmitter emitter = new SseEmitter(0L);
		executor.execute(() -> handle(conversationId, message, request, emitter));
		return emitter;
	}

	private void handle(String conversationId, String message, ChatRequest request, SseEmitter emitter) {
		try {
			send(emitter, "conversation", Map.of("conversationId", conversationId));
			if (message.isEmpty()) {
				send(emitter, "reply", Map.of("text", "Which topic should the quiz be about?"));
				emitter.complete();
				return;
			}
			Optional<QuizPaste> paste = QuizPaste.of(message);
			if (paste.isPresent()) {
				handleImport(conversationId, paste.get(), emitter);
				return;
			}
			VideoJob reviewing = reviewingJob(conversationId);
			if (reviewing != null) {
				handleReview(reviewing, message, request, emitter);
				return;
			}
			send(emitter, "status", Map.of("text", "Thinking..."));
			Details extracted = extract(conversationId, message);
			if (extracted.language() == null && hasDevanagari(message)) {
				extracted = extracted.withLanguage("hi");
			}
			Details draft = drafts.getOrDefault(conversationId, Details.EMPTY).merge(extracted);
			String reply = nextQuestion(draft);
			boolean ready = reply == null;
			if (ready) {
				drafts.remove(conversationId);
				conversations.remove(conversationId);
				reply = confirmation(draft.toRequest());
			}
			else {
				drafts.put(conversationId, draft);
				remember(conversationId, new UserMessage(message), new AssistantMessage(reply));
			}
			send(emitter, "reply", Map.of("text", reply));
			if (!ready) {
				emitter.complete();
				return;
			}
			VideoJob job = jobService.submit(draft.toRequest());
			reviews.put(conversationId, job.id());
			send(emitter, "job", Map.of("jobId", job.id(), "request", job.request()));
			JobStreams.forward(job, emitter, true);
		}
		catch (RuntimeException ex) {
			log.warn("Chat request failed", ex);
			try {
				send(emitter, "error", Map.of("text", "Sorry, something went wrong: " + ex.getMessage()));
			}
			catch (RuntimeException ignored) {
				// client already gone
			}
			emitter.complete();
		}
	}

	private Details extract(String conversationId, String message) {
		return extract(new ArrayList<>(conversations.getOrDefault(conversationId, new ArrayDeque<>())), message);
	}

	private Details extract(List<Message> history, String message) {
		String user = message + "\n\n" + FORMAT.getFormat();
		return router.call("intent",
				client -> parse(client.prompt().system(SYSTEM).messages(history).user(user).call().content()));
	}

	/**
	 * A quiz pasted after the {@value QuizPaste#MARKER} marker: research and question writing are
	 * skipped and its questions go straight to review. Details on the marker line ("5 questions,
	 * hard") are read like any request; the rest comes from the paste itself.
	 */
	private void handleImport(String conversationId, QuizPaste paste, SseEmitter emitter) {
		if (paste.body().isBlank()) {
			send(emitter, "reply", Map.of("text", "Paste the quiz on the lines below " + QuizPaste.MARKER
					+ ". You can add details on the marker line, for example \"" + QuizPaste.MARKER
					+ " 5 questions, hard\"."));
			emitter.complete();
			return;
		}
		send(emitter, "status", Map.of("text", "Reading your quiz..."));
		Details details = paste.header().isBlank() ? Details.EMPTY : extract(List.of(), paste.header());
		if (!NAMES_LANGUAGE.matcher(paste.header()).find()) {
			// The paste's own script decides unless the language is asked for by name.
			details = details.withLanguage(null);
		}
		QuizImporter.Result result = quizImporter.convert(paste.body());
		if (result.questions().isEmpty()) {
			send(emitter, "reply", Map.of("text", "Sorry, I could not use any question from your paste"
					+ (result.problems().isEmpty() ? "." : ": " + String.join("; ", result.problems()) + ".")));
			emitter.complete();
			return;
		}
		drafts.remove(conversationId);
		conversations.remove(conversationId);
		VideoRequest request = importRequest(details, result);
		send(emitter, "reply", Map.of("text", importReply(request, result)));
		VideoJob job = jobService.submitImported(request, result.questions(), importNote(result),
				result.description());
		reviews.put(conversationId, job.id());
		send(emitter, "job", Map.of("jobId", job.id(), "request", job.request()));
		JobStreams.forward(job, emitter, true);
	}

	/** Details typed on the marker line win; otherwise the language and topic come from the paste. */
	static VideoRequest importRequest(Details details, QuizImporter.Result result) {
		boolean hindi = details.language() != null ? "hi".equals(details.language())
				: result.questions().stream().anyMatch(q -> hasDevanagari(q.question()));
		String topic = details.topic() != null ? details.topic()
				: result.topic() != null ? result.topic() : hindi ? "सामान्य ज्ञान" : "General knowledge";
		int count = details.questionCount() != null ? details.questionCount()
				: Math.min(result.questions().size(), VideoRequest.MAX_QUESTIONS);
		return new VideoRequest(topic, count, hindi ? "hi" : "en", details.difficulty(), false, details.theme(),
				details.visuals());
	}

	static String importReply(VideoRequest request, QuizImporter.Result result) {
		int count = result.questions().size();
		return "Got your quiz: " + count + (count == 1 ? " question" : " questions") + " on " + request.topic()
				+ (request.hindi() ? " (Hindi)" : " (English)")
				+ ". I'll show them here to review before I make the video."
				+ (result.description() == null ? ""
						: "\n\nOpening line, shown for the first 3 seconds (and saved next to the video):\n"
								+ result.description());
	}

	static String importNote(QuizImporter.Result result) {
		String note = "Imported from your paste, not fact-checked: check each ✓ answer.";
		if (!result.notes().isEmpty()) {
			note += " Answers: " + String.join("; ", result.notes()) + ".";
		}
		return result.problems().isEmpty() ? note
				: note + " Left out: " + String.join("; ", result.problems()) + ".";
	}

	static String nextQuestion(Details draft) {
		if (blank(draft.topic())) {
			return "hi".equals(draft.language()) ? "क्विज़ किस विषय पर होना चाहिए?"
					: "Which topic should the quiz be about?";
		}
		if (blank(draft.language())) {
			return "Should the video be in English or Hindi?";
		}
		return null;
	}

	static String confirmation(VideoRequest request) {
		if (request.hindi()) {
			return "ठीक है! " + request.topic() + " पर " + request.questionCount() + " प्रश्नों ("
					+ request.difficulty() + ") का हिंदी वीडियो बनाऊँगा। पहले मैं प्रश्न लिखकर यहाँ दिखाऊँगा, ताकि आप उन्हें चुन या बदल सकें।";
		}
		String pictures = switch (request.visuals()) {
			case VideoRequest.VISUALS_ON -> " with pictures";
			case VideoRequest.VISUALS_OFF -> " without pictures";
			default -> "";
		};
		return "Great! Making a " + request.questionCount() + "-question " + request.difficulty() + " quiz on "
				+ request.topic() + " in English" + (request.currentAffairs() ? " with current affairs" : "")
				+ pictures + ". I'll show you the questions here to review before I make the video.";
	}

	static Details parse(String reply) {
		int start = reply.indexOf('{');
		int end = reply.lastIndexOf('}');
		if (start < 0 || end <= start) {
			throw new IllegalStateException("model reply had no JSON object");
		}
		return JSON.readValue(reply.substring(start, end + 1), Details.class);
	}

	private static boolean hasDevanagari(String text) {
		return text.codePoints().anyMatch(c -> c >= 0x0900 && c <= 0x097F);
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank() || "null".equalsIgnoreCase(value);
	}

	private void remember(String conversationId, Message... messages) {
		Deque<Message> history = conversations.computeIfAbsent(conversationId, id -> new ArrayDeque<>());
		synchronized (history) {
			for (Message m : messages) {
				history.addLast(m);
			}
			while (history.size() > HISTORY_MESSAGES) {
				history.removeFirst();
			}
		}
	}

	/** The conversation's job while its questions are under review, or null once approved, done or failed. */
	private VideoJob reviewingJob(String conversationId) {
		String jobId = reviews.get(conversationId);
		VideoJob job = jobId == null ? null : jobStore.find(jobId).orElse(null);
		if (job == null || job.approved() || job.status() == VideoJob.Status.DONE
				|| job.status() == VideoJob.Status.FAILED) {
			reviews.remove(conversationId);
			return null;
		}
		return job;
	}

	private void handleReview(VideoJob job, String message, ChatRequest request, SseEmitter emitter) {
		if (job.status() != VideoJob.Status.AWAITING_REVIEW) {
			send(emitter, "reply", Map.of("text", "I'm still working on the questions; I'll show them here shortly."));
			emitter.complete();
			return;
		}
		send(emitter, "status", Map.of("text", "Thinking..."));
		List<GkQuestion> candidates = job.questions();
		ReviewAction action = router.call("intent", client -> parseReview(
				client.prompt().system(reviewPrompt(candidates)).user(message + "\n\n" + REVIEW_FORMAT.getFormat())
					.call().content()));
		List<Integer> remove = action.removeIndexes(candidates.size());
		Extras extras = Extras.of(candidates, request.maps(), request.pictures(), action);
		boolean edits = !remove.isEmpty() || action.addCount() > 0;
		if (!edits && extras.changed()) {
			send(emitter, "extras", Map.of("maps", extras.maps(), "pictures", extras.pictures()));
		}
		List<Integer> selected = request.selected();
		if (Boolean.TRUE.equals(action.approve()) && !edits) {
			List<Integer> chosen = selected != null && !selected.isEmpty() ? selected
					: firstIndexes(Math.min(job.request().questionCount(), candidates.size()));
			send(emitter, "reply", Map.of("text", extras.describe() + "Making the video with " + chosen.size()
					+ " questions."));
			send(emitter, "job", Map.of("jobId", job.id(), "request", job.request()));
			JobStreams.forward(job, emitter, false);
			jobService.approve(job, chosen, extras.maps(), extras.pictures(), request.answerPictures(),
					request.voice(), request.accent(), request.gender());
			return;
		}
		if (!edits && extras.changed()) {
			send(emitter, "reply", Map.of("text", extras.describe().strip()));
			emitter.complete();
			return;
		}
		if (!edits) {
			send(emitter, "reply", Map.of("text", extras.describe() + "I didn't catch a change. Try \"replace Q3 "
					+ "with a question about dams\", \"make Q2 harder\", \"drop 4 and 6\", \"add 2 more\" or \"show "
					+ "the map on Q1\". Or tick the questions you want and press Make video."));
			emitter.complete();
			return;
		}
		send(emitter, "reply", Map.of("text", describe(remove, action.addCount(), action.instruction())));
		send(emitter, "job", Map.of("jobId", job.id(), "request", job.request()));
		JobStreams.forward(job, emitter, false);
		jobService.revise(job, remove, action.addCount(), action.instruction());
	}

	static String describe(List<Integer> remove, int add, String instruction) {
		StringBuilder text = new StringBuilder("OK: ");
		if (!remove.isEmpty()) {
			text.append("removing ").append(remove.stream().map(i -> "Q" + (i + 1)).collect(Collectors.joining(", ")));
			text.append(add > 0 ? " and " : ".");
		}
		if (add > 0) {
			text.append("writing ").append(add).append(add == 1 ? " new question" : " new questions");
			text.append(instruction == null || instruction.isBlank() ? "." : " (" + instruction.strip() + ").");
		}
		return text.toString();
	}

	private static List<Integer> firstIndexes(int count) {
		return IntStream.range(0, count).boxed().toList();
	}

	static String reviewPrompt(List<GkQuestion> candidates) {
		StringBuilder prompt = new StringBuilder("""
				You read a message from a person reviewing draft quiz questions and turn it into an edit.
				- approve: true only when the person is happy and wants the video made now.
				- remove: numbers of the questions to drop or replace. "Replace Q3" or "make Q2 harder"
				  removes 3 or 2. Use the numbers below; [] when nothing is removed.
				- add: how many new questions to write: one for each replaced question plus any extra the
				  person asks for; 0 when they only remove questions.
				- instruction: what the new questions should be about or be like, as a short phrase. When
				  replacing a question, include what it should change, for example "harder than: <question>".
				  null when nothing is added.
				- mapsOn / mapsOff: numbers of the questions whose suggested answer map to show or hide
				  ("show the map on Q3", "no maps" lists every question with a map). [] when not mentioned.
				- picturesOn / picturesOff: the same for the optional pictures shown with questions.
				  Questions marked [map: ...] or [picture: ...] below have one; others cannot get one.
				QUESTIONS:
				""");
		for (int i = 0; i < candidates.size(); i++) {
			GkQuestion q = candidates.get(i);
			prompt.append(i + 1).append(". ").append(q.question()).append(" (answer: ").append(q.answer()).append(")");
			if (q.answerMap() != null) {
				prompt.append(" [map: ").append(q.answerMap().name()).append(']');
			}
			if (q.hasOptionalPicture()) {
				prompt.append(" [picture: ").append(q.visual().subject()).append(']');
			}
			prompt.append('\n');
		}
		return prompt.toString();
	}

	static ReviewAction parseReview(String reply) {
		int start = reply.indexOf('{');
		int end = reply.lastIndexOf('}');
		if (start < 0 || end <= start) {
			throw new IllegalStateException("model reply had no JSON object");
		}
		return JSON.readValue(reply.substring(start, end + 1), ReviewAction.class);
	}

	private static void send(SseEmitter emitter, String name, Object data) {
		JobStreams.send(emitter, name, data);
	}

	@PreDestroy
	void shutdown() {
		executor.shutdownNow();
	}

	/**
	 * While questions are under review, {@code selected} lists the ticked candidates and
	 * {@code maps} and {@code pictures} the candidates whose map or picture is ticked (all 0-based).
	 */
	public record ChatRequest(String conversationId, String message, List<Integer> selected, List<Integer> maps,
			List<Integer> pictures, List<Integer> answerPictures, String voice,
			String accent, String gender) {

		public ChatRequest(String conversationId, String message, List<Integer> selected, List<Integer> maps,
				List<Integer> pictures) {
			this(conversationId, message, selected, maps, pictures, null, null, null, null);
		}
	}

	/** A review message as the model reads it; question numbers are 1-based. */
	public record ReviewAction(Boolean approve, List<Integer> remove, Integer add, String instruction,
			List<Integer> mapsOn, List<Integer> mapsOff, List<Integer> picturesOn, List<Integer> picturesOff) {

		public ReviewAction(Boolean approve, List<Integer> remove, Integer add, String instruction) {
			this(approve, remove, add, instruction, null, null, null, null);
		}

		/** The 0-based positions to remove, ignoring numbers that are out of range. */
		List<Integer> removeIndexes(int candidates) {
			return indexes(remove, candidates);
		}

		static List<Integer> indexes(List<Integer> numbers, int candidates) {
			return numbers == null ? List.of()
					: numbers.stream().filter(n -> n != null && n >= 1 && n <= candidates).distinct().sorted()
						.map(n -> n - 1).toList();
		}

		int addCount() {
			return add == null ? 0 : Math.max(0, Math.min(add, VideoRequest.MAX_QUESTIONS));
		}
	}

	/**
	 * The ticked answer maps and optional pictures (0-based) after a review message, and what
	 * changed. Only candidates that have a map or picture can be ticked.
	 */
	record Extras(List<Integer> maps, List<Integer> pictures, List<String> notes) {

		static Extras of(List<GkQuestion> candidates, List<Integer> maps, List<Integer> pictures,
				ReviewAction action) {
			List<String> notes = new ArrayList<>();
			List<Integer> newMaps = toggle(candidates, maps, action.mapsOn(), action.mapsOff(),
					q -> q.answerMap() != null, "map", notes);
			List<Integer> newPictures = toggle(candidates, pictures, action.picturesOn(), action.picturesOff(),
					GkQuestion::hasOptionalPicture, "picture", notes);
			return new Extras(newMaps, newPictures, notes);
		}

		private static List<Integer> toggle(List<GkQuestion> candidates, List<Integer> ticked, List<Integer> on,
				List<Integer> off, Predicate<GkQuestion> has, String what, List<String> notes) {
			TreeSet<Integer> result = new TreeSet<>();
			if (ticked != null) {
				ticked.stream().filter(i -> i != null && i >= 0 && i < candidates.size()).forEach(result::add);
			}
			List<String> added = new ArrayList<>();
			List<String> missing = new ArrayList<>();
			for (int i : ReviewAction.indexes(on, candidates.size())) {
				if (!has.test(candidates.get(i))) {
					missing.add("Q" + (i + 1));
				}
				else if (result.add(i)) {
					added.add("Q" + (i + 1));
				}
			}
			List<String> removed = new ArrayList<>();
			for (int i : ReviewAction.indexes(off, candidates.size())) {
				if (result.remove(i)) {
					removed.add("Q" + (i + 1));
				}
			}
			if (!added.isEmpty()) {
				notes.add(what + " on for " + String.join(", ", added));
			}
			if (!removed.isEmpty()) {
				notes.add(what + " off for " + String.join(", ", removed));
			}
			if (!missing.isEmpty()) {
				notes.add("no " + what + " available for " + String.join(", ", missing));
			}
			return List.copyOf(result);
		}

		boolean changed() {
			return notes.stream().anyMatch(n -> n.contains(" on for ") || n.contains(" off for "));
		}

		/** A sentence about the changes, ending in a space, or empty when nothing was asked for. */
		String describe() {
			if (notes.isEmpty()) {
				return "";
			}
			String text = String.join("; ", notes);
			return Character.toUpperCase(text.charAt(0)) + text.substring(1) + ". ";
		}
	}

	/** Video details stated so far; null means not stated. */
	public record Details(String topic, Integer questionCount, String language, String difficulty,
			Boolean currentAffairs, String theme, String visuals) {

		static final Details EMPTY = new Details(null, null, null, null, null, null, null);

		public Details {
			topic = blank(topic) ? null : topic.strip();
			language = blank(language) ? null : language.toLowerCase().startsWith("hi") ? "hi"
					: language.toLowerCase().startsWith("en") ? "en" : null;
			difficulty = blank(difficulty) ? null : difficulty;
			theme = blank(theme) ? null : theme;
			visuals = blank(visuals) ? null : visuals.strip().toLowerCase();
			visuals = "on".equals(visuals) || "off".equals(visuals) ? visuals : null;
		}

		Details merge(Details newer) {
			return new Details(pick(newer.topic, topic), pick(newer.questionCount, questionCount),
					pick(newer.language, language), pick(newer.difficulty, difficulty),
					pick(newer.currentAffairs, currentAffairs), pick(newer.theme, theme),
					pick(newer.visuals, visuals));
		}

		Details withLanguage(String value) {
			return new Details(topic, questionCount, value, difficulty, currentAffairs, theme, visuals);
		}

		VideoRequest toRequest() {
			return new VideoRequest(topic, questionCount, language, difficulty, currentAffairs, theme, visuals);
		}

		private static <T> T pick(T preferred, T fallback) {
			return preferred != null ? preferred : fallback;
		}
	}

}
