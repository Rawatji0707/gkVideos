package com.gkvideos.video;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.springframework.stereotype.Service;

import com.gkvideos.config.GkProperties;

/** Voices every segment with edge-tts and turns the clip lengths into the video timeline. */
@Service
public class TtsService {

	private static final String[] LABELS = { "A", "B", "C", "D" };

	private final GkProperties props;

	public TtsService(GkProperties props) {
		this.props = props;
	}

	public Timeline narrate(String jobId, Path jobDir, VideoRequest request, List<GkQuestion> questions,
			Consumer<String> progress) {
		Path audioDir = jobDir.resolve("audio");
		try {
			Files.createDirectories(audioDir);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		boolean hi = request.hindi();
		String voice = hi ? props.tts().hindiVoice() : props.tts().englishVoice();
		List<Timeline.Segment> segments = new ArrayList<>();

		String title = hi ? request.topic() + " - GK क्विज़" : request.topic() + " - GK Quiz";
		String introText = hi
				? "नमस्कार! आज का जीके क्विज़: " + request.topic() + ". कुल " + questions.size() + " प्रश्न. चलिए शुरू करते हैं!"
				: "Welcome to today's GK quiz on " + request.topic() + ". " + questions.size()
						+ " questions. Let's begin!";
		segments.add(spoken(Timeline.Type.INTRO, 0, null, title, introText, voice, audioDir.resolve("intro.mp3"), 600));

		int countdownMs = props.render().countdownSeconds() * 1000;
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			int number = i + 1;
			progress.accept("Recording voice for question " + number + " of " + questions.size());
			segments.add(spoken(Timeline.Type.QUESTION, number, q, null, questionSpeech(q, number, hi), voice,
					audioDir.resolve("q" + number + "_question.mp3"), 400));
			segments.add(new Timeline.Segment(Timeline.Type.COUNTDOWN, number, q, null, countdownMs, null));
			segments.add(spoken(Timeline.Type.ANSWER, number, q, null, answerSpeech(q, hi), voice,
					audioDir.resolve("q" + number + "_answer.mp3"), 1200));
		}

		String outroText = hi ? "देखने के लिए धन्यवाद! ऐसे और क्विज़ के लिए लाइक और सब्सक्राइब करें।"
				: "Thanks for watching! Like and subscribe for more GK quizzes.";
		segments.add(spoken(Timeline.Type.OUTRO, 0, null, hi ? "धन्यवाद!" : "Thanks for watching!", outroText, voice,
				audioDir.resolve("outro.mp3"), 800));

		long total = segments.stream().mapToLong(Timeline.Segment::durationMs).sum();
		return new Timeline(jobId, title, request.language(), request.theme(), props.render().width(),
				props.render().height(), Timeline.END_MARKER, segments, total, List.of());
	}

	private Timeline.Segment spoken(Timeline.Type type, int number, GkQuestion question, String text, String speech,
			String voice, Path file, long padMs) {
		synthesize(speech, voice, file);
		return new Timeline.Segment(type, number, question, text, durationMs(file) + padMs, file.toString());
	}

	private void synthesize(String text, String voice, Path file) {
		try {
			Path textFile = file.resolveSibling(file.getFileName() + ".txt");
			Files.writeString(textFile, text, StandardCharsets.UTF_8);
			ProcessRunner.run(List.of(props.tts().command(), "--voice", voice, "--rate=" + props.tts().rate(),
					"--file", textFile.toString(), "--write-media", file.toString()), Duration.ofSeconds(90));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		if (!Files.exists(file)) {
			throw new IllegalStateException("edge-tts did not create " + file);
		}
	}

	long durationMs(Path file) {
		String output = ProcessRunner.run(List.of(props.media().ffprobe(), "-v", "error", "-show_entries",
				"format=duration", "-of", "default=noprint_wrappers=1:nokey=1", file.toString()), Duration.ofSeconds(30));
		return Math.round(Double.parseDouble(output.strip().lines().reduce((first, second) -> second).orElseThrow())
				* 1000);
	}

	private static String questionSpeech(GkQuestion q, int number, boolean hi) {
		StringBuilder speech = new StringBuilder(hi ? "प्रश्न " : "Question ").append(number).append(". ")
			.append(q.question()).append(' ');
		for (int i = 0; i < 4; i++) {
			speech.append(hi ? "विकल्प " : "Option ").append(LABELS[i]).append(": ").append(q.options().get(i))
				.append(". ");
		}
		return speech.toString();
	}

	private static String answerSpeech(GkQuestion q, boolean hi) {
		String answer = (hi ? "सही उत्तर है " : "The correct answer is ") + LABELS[q.answerIndex()] + ": " + q.answer()
				+ ". ";
		return q.explanation().isBlank() ? answer : answer + q.explanation();
	}

}
