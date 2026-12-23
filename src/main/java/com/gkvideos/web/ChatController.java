package com.gkvideos.web;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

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

	private final LlmRouter router;

	private final VideoJobService jobService;

	private final Map<String, Deque<Message>> conversations = new ConcurrentHashMap<>();

	private final Map<String, Details> drafts = new ConcurrentHashMap<>();

	private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
		Thread thread = new Thread(runnable, "chat");
		thread.setDaemon(true);
		return thread;
	});

	public ChatController(LlmRouter router, VideoJobService jobService) {
		this.router = router;
		this.jobService = jobService;
	}

	@PostMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public SseEmitter chat(@RequestBody ChatRequest request) {
		String conversationId = request.conversationId() == null || request.conversationId().isBlank()
				? UUID.randomUUID().toString() : request.conversationId();
		String message = request.message() == null ? "" : request.message().strip();
		SseEmitter emitter = new SseEmitter(0L);
		executor.execute(() -> handle(conversationId, message, emitter));
		return emitter;
	}

	private void handle(String conversationId, String message, SseEmitter emitter) {
		try {
			send(emitter, "conversation", Map.of("conversationId", conversationId));
			if (message.isEmpty()) {
				send(emitter, "reply", Map.of("text", "Which topic should the quiz be about?"));
				emitter.complete();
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
			send(emitter, "job", Map.of("jobId", job.id(), "request", job.request()));
			stream(job, emitter);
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
		List<Message> history = new ArrayList<>(conversations.getOrDefault(conversationId, new ArrayDeque<>()));
		String user = message + "\n\n" + FORMAT.getFormat();
		return router.call("intent",
				client -> parse(client.prompt().system(SYSTEM).messages(history).user(user).call().content()));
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
					+ request.difficulty() + ") का हिंदी वीडियो बना रहा हूँ। प्रगति यहाँ दिखेगी।";
		}
		String pictures = switch (request.visuals()) {
			case VideoRequest.VISUALS_ON -> " with pictures";
			case VideoRequest.VISUALS_OFF -> " without pictures";
			default -> "";
		};
		return "Great! Making a " + request.questionCount() + "-question " + request.difficulty() + " quiz on "
				+ request.topic() + " in English" + (request.currentAffairs() ? " with current affairs" : "")
				+ pictures + ". I'll post progress here.";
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

	private void stream(VideoJob job, SseEmitter emitter) {
		Consumer<VideoJob.JobEvent> listener = new Consumer<>() {
			@Override
			public void accept(VideoJob.JobEvent event) {
				send(emitter, event.type(), event);
				if (!"progress".equals(event.type())) {
					emitter.complete();
				}
			}
		};
		emitter.onCompletion(() -> job.unsubscribe(listener));
		emitter.onTimeout(() -> job.unsubscribe(listener));
		emitter.onError(ex -> job.unsubscribe(listener));
		job.subscribe(listener);
	}

	private static void send(SseEmitter emitter, String name, Object data) {
		try {
			emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
		}
		catch (IOException | IllegalStateException ex) {
			throw new IllegalStateException("client disconnected", ex);
		}
	}

	@PreDestroy
	void shutdown() {
		executor.shutdownNow();
	}

	public record ChatRequest(String conversationId, String message) {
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
