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
	static final long ANSWER_HOLD_MS = 500;

	/** Silent "comment your score" card at the end. */
	static final long OUTRO_MS = 2000;

	private final GkProperties props;

	private final List<TtsEngine> engines;

	TtsService(GkProperties props, List<TtsEngine> engines) {
		this.props = props;
		this.engines = engines;
	}

	public Timeline narrate(String jobId, Path jobDir, VideoRequest request, List<GkQuestion> questions,
			Consumer<String> progress) {
		List<TtsEngine> route = route();
		RuntimeException last = null;
		for (TtsEngine engine : route) {
			try {
				progress.accept("Voice engine: " + engine.name());
				return narrate(engine, jobId, jobDir, request, questions, progress);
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
			List<GkQuestion> questions, Consumer<String> progress) {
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
		String title = hi ? request.topic() + " - GK क्विज़" : request.topic() + " - GK Quiz";
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			int number = i + 1;
			progress.accept("Recording voice for question " + number + " of " + questions.size());
			segments.add(spoken(engine, Timeline.Type.QUESTION, number, q, questionSpeech(q), hi,
					audioDir.resolve("q" + number + "_question"), QUESTION_PAD_MS));
			segments.add(new Timeline.Segment(Timeline.Type.COUNTDOWN, number, q, null, seconds * 1000L, null));
			segments.add(spoken(engine, Timeline.Type.ANSWER, number, q, answerSpeech(q), hi,
					audioDir.resolve("q" + number + "_answer"), ANSWER_CHIME_MS + ANSWER_HOLD_MS));
		}
		segments.add(new Timeline.Segment(Timeline.Type.OUTRO, 0, null,
				hi ? "आपका स्कोर क्या है?" : "What's your score?", OUTRO_MS, null));

		long total = segments.stream().mapToLong(Timeline.Segment::durationMs).sum();
		return new Timeline(jobId, title, request.language(), request.theme(), props.render().width(),
				props.render().height(), Timeline.END_MARKER, segments, total, List.of());
	}

	private Timeline.Segment spoken(TtsEngine engine, Timeline.Type type, int number, GkQuestion question,
			String speech, boolean hindi, Path basePath, long padMs) {
		Path file = engine.synthesize(speech, hindi, basePath);
		return new Timeline.Segment(type, number, question, null, durationMs(file) + padMs, file.toString());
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
