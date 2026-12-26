package com.gkvideos.video;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.gkvideos.config.GkProperties;

/**
 * Voices every segment and turns the clip lengths into the video timeline. Engines come from gk.tts.routes and are
 * tried in order; one engine voices the whole video, so a failure part way through redoes it with the next engine
 * instead of mixing two voices.
 */
@Service
public class TtsService {

	private static final Logger log = LoggerFactory.getLogger(TtsService.class);

	/** The answer voice starts this late so the reveal chime plays on its own. */
	static final long ANSWER_CHIME_MS = 500;

	static final long QUESTION_PAD_MS = 300;

	/** How long the revealed answer stays after it is spoken. */
	static final long ANSWER_HOLD_MS = 300;

	/** Silent "how many did you get right?" card at the end, long enough to read its two lines. */
	static final long OUTRO_MS = 3500;

	private final GkProperties props;

	private final List<TtsEngine> engines;

	TtsService(GkProperties props, List<TtsEngine> engines) {
		this.props = props;
		this.engines = engines;
	}

	/** A voice the user can pick on the review page. {@code reason} says why an unavailable one cannot be used. */
	public record Voice(String name, String label, boolean available, boolean preferred, String reason,
			List<VoiceOption> types) {
	}

	/** Every engine for the review page's voice choice; the one first in the configured route is preferred. */
	public List<Voice> voices() {
		List<TtsEngine> route = route();
		String first = route.isEmpty() ? "" : route.get(0).name();
		return engines.stream()
			.sorted(java.util.Comparator.comparing((TtsEngine e) -> !e.name().equals(first)))
			.map(e -> new Voice(e.name(), e.label(), e.available(), e.name().equals(first),
					e.available() ? "" : e.unavailableReason(), e.voiceOptions()))
			.toList();
	}

	public Timeline narrate(String jobId, Path jobDir, VideoRequest request, List<GkQuestion> questions,
			Consumer<String> progress) {
		return narrate(jobId, jobDir, request, questions, null, progress);
	}

	/** As above, with the voice engine the user picked; an unknown or unusable choice uses the configured route. */
	public Timeline narrate(String jobId, Path jobDir, VideoRequest request, List<GkQuestion> questions,
			String voice, Consumer<String> progress) {
		return narrate(jobId, jobDir, request, questions, voice, null, progress);
	}

	/** As above, in the voice type picked on the review page; null keeps the engine default. */
	public Timeline narrate(String jobId, Path jobDir, VideoRequest request, List<GkQuestion> questions,
			String voice, VoiceType type, Consumer<String> progress) {
		List<TtsEngine> route = route(voice, progress);
		RuntimeException last = null;
		for (TtsEngine engine : route) {
			try {
				progress.accept("Voice engine: " + engine.name());
				return narrate(engine, jobId, jobDir, request, questions, type, progress);
			}
			catch (RuntimeException ex) {
				last = ex;
				log.warn("Voice engine {} failed: {}", engine.name(), ex.getMessage());
				progress.accept("Voice engine " + engine.name() + " failed: " + ex.getMessage());
			}
		}
		throw new IllegalStateException("No voice engine worked (tried "
				+ route.stream().map(TtsEngine::name).toList() + ")", last);
	}

	/**
	 * The engine the user picked, with edge behind it in case it fails; without a usable pick, the configured
	 * route.
	 */
	private List<TtsEngine> route(String voice, Consumer<String> progress) {
		if (voice == null || voice.isBlank()) {
			return route();
		}
		TtsEngine picked = engines.stream().filter(e -> e.name().equalsIgnoreCase(voice.strip())).findFirst().orElse(null);
		if (picked == null || !picked.available()) {
			progress.accept("Voice '" + voice.strip() + "' is not available, using the default");
			return route();
		}
		List<TtsEngine> route = new ArrayList<>(List.of(picked));
		engines.stream().filter(e -> e.name().equals("edge") && !route.contains(e)).findFirst().ifPresent(route::add);
		return route;
	}

	/** The configured engines that are ready to use, in order; edge is the last resort if nothing else is. */
	private List<TtsEngine> route() {
		List<TtsEngine> route = new ArrayList<>();
		for (String name : props.tts().routeList()) {
			engines.stream()
				.filter(e -> e.name().equalsIgnoreCase(name) && e.available() && !route.contains(e))
				.findFirst()
				.ifPresentOrElse(route::add, () -> log.info("Voice engine '{}' skipped: unknown or not configured", name));
		}
		if (route.isEmpty()) {
			engines.stream().filter(e -> e.name().equals("edge")).findFirst().ifPresent(route::add);
		}
		return route;
	}

	private Timeline narrate(TtsEngine engine, String jobId, Path jobDir, VideoRequest request,
			List<GkQuestion> questions, VoiceType type, Consumer<String> progress) {
		Path audioDir = jobDir.resolve("audio");
		try {
			Files.createDirectories(audioDir);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		boolean hi = request.hindi();
		List<Timeline.Segment> segments = new ArrayList<>();

		// No intro: viewers swipe within a second, so the video opens on question 1.
		int seconds = props.render().countdownSeconds();
		// The "GK QUIZ" pill already names the format, so the title is just the topic.
		String title = request.topic();
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			int number = i + 1;
			progress.accept("Recording voice for question " + number + " of " + questions.size());
			segments.add(spoken(engine, Timeline.Type.QUESTION, number, q, questionSpeech(q), hi,
					type, audioDir.resolve("q" + number + "_question"), QUESTION_PAD_MS));
			segments.add(new Timeline.Segment(Timeline.Type.COUNTDOWN, number, q, null, seconds * 1000L, null));
			segments.add(answer(engine, number, q, hi, type, audioDir.resolve("q" + number + "_answer")));
		}
		segments.add(new Timeline.Segment(Timeline.Type.OUTRO, 0, null,
				hi ? "आपके कितने जवाब सही हुए?" : "How many did you get right?", OUTRO_MS, null));

		long total = segments.stream().mapToLong(Timeline.Segment::durationMs).sum();
		return new Timeline(jobId, title, request.language(), request.theme(), props.render().width(),
				props.render().height(), Timeline.END_MARKER, segments, total, List.of());
	}

	private Timeline.Segment spoken(TtsEngine engine, Timeline.Type type, int number, GkQuestion question,
			String speech, boolean hindi, VoiceType voiceType, Path basePath, long padMs) {
		Path file = engine.synthesize(speech, hindi, voiceType, basePath);
		return new Timeline.Segment(type, number, question, null, durationMs(file) + padMs, file.toString());
	}

	/**
	 * The answer segment carries the silent caption as its text and stays until the caption has been read
	 * and an approved answer picture has been seen.
	 */
	private Timeline.Segment answer(TtsEngine engine, int number, GkQuestion question, boolean hindi,
			VoiceType type, Path basePath) {
		Path file = engine.synthesize(answerSpeech(question), hindi, type, basePath);
		String caption = question.caption();
		boolean picture = question.answerPicture() != null;
		long spoken = durationMs(file) + ANSWER_CHIME_MS + ANSWER_HOLD_MS;
		long read = caption == null && !picture ? 0
				: AnswerCaption.DELAY_MS
						+ (caption == null ? AnswerCaption.MIN_READ_MS : AnswerCaption.readMs(caption))
						+ (picture ? AnswerCaption.PICTURE_EXTRA_MS : 0);
		return new Timeline.Segment(Timeline.Type.ANSWER, number, question, caption, Math.max(spoken, read),
				file.toString());
	}

	long durationMs(Path file) {
		String output = ProcessRunner.run(List.of(props.media().ffprobe(), "-v", "error", "-show_entries",
				"format=duration", "-of", "default=noprint_wrappers=1:nokey=1", file.toString()), Duration.ofSeconds(30));
		return Math.round(Double.parseDouble(output.strip().lines().reduce((first, second) -> second).orElseThrow())
				* 1000);
	}

	/** Only the question is spoken; the number and options are left on screen. */
	static String questionSpeech(GkQuestion q) {
		return q.question();
	}

	/** Just the answer, so the next question follows quickly. */
	static String answerSpeech(GkQuestion q) {
		return q.answer();
	}

}
