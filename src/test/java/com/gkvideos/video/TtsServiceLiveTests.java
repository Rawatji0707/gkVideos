package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import com.gkvideos.config.GkProperties;

/** Calls edge-tts and ffprobe; enable with -Dlive=true. */
@EnabledIfSystemProperty(named = "live", matches = "true")
class TtsServiceLiveTests {

	@TempDir
	Path jobDir;

	@Test
	void narratesHindiQuizIntoTimeline() {
		GkProperties props = new GkProperties(Path.of("gk-output"), "http://localhost:8080",
				new GkProperties.Tavily("", "https://api.tavily.com", 5, 1000, 6000, "basic"),
				new GkProperties.Wikipedia(false, "https://en.wikipedia.org/w/api.php", "test", 2, 1200),
				GkProperties.Tts.edgeOnly(),
				new GkProperties.Media("ffmpeg", "ffprobe"), new GkProperties.Render("playwright", 720, 1280, 5, true));
		GkQuestion question = new GkQuestion("भारत की राजधानी क्या है?", List.of("मुंबई", "नई दिल्ली", "कोलकाता", "चेन्नई"),
				1, "नई दिल्ली भारत की राजधानी है।");

		Timeline timeline = new TtsService(props, List.of(new EdgeTtsEngine(props))).narrate("test", jobDir,
				new VideoRequest("भारत", 1, "hi", "easy", false, null), List.of(question), System.out::println);

		timeline.segments().forEach(s -> System.out.println(s.type() + " " + s.durationMs() + " ms"));
		assertThat(timeline.segments()).extracting(Timeline.Segment::type)
			.containsExactly(Timeline.Type.QUESTION, Timeline.Type.COUNTDOWN, Timeline.Type.ANSWER, Timeline.Type.OUTRO);
		assertThat(timeline.segments().get(0).durationMs()).isGreaterThan(1000);
		assertThat(timeline.segments().get(3).audioFile()).isNull();
		assertThat(Files.exists(jobDir.resolve("audio/q1_question.mp3"))).isTrue();
	}

	/** Needs SARVAM_API_KEY in the environment; spends a few characters of Sarvam credit. */
	@Test
	@EnabledIfEnvironmentVariable(named = "SARVAM_API_KEY", matches = ".+")
	void narratesHindiQuizWithSarvam() {
		GkProperties.Tts edge = GkProperties.Tts.edgeOnly();
		GkProperties.Tts tts = new GkProperties.Tts(edge.command(), edge.englishVoice(), edge.hindiVoice(),
				edge.englishMaleVoice(), edge.hindiMaleVoice(), edge.britishVoice(), edge.britishMaleVoice(), edge.rate(), "sarvam",
				new GkProperties.Tts.Sarvam(System.getenv("SARVAM_API_KEY"), "https://api.sarvam.ai", "bulbul:v3",
						"priya", "ritu", "priya", "ritu", 1.0, 0.6, 24000));
		GkProperties props = new GkProperties(Path.of("gk-output"), "http://localhost:8080",
				new GkProperties.Tavily("", "https://api.tavily.com", 5, 1000, 6000, "basic"),
				new GkProperties.Wikipedia(false, "https://en.wikipedia.org/w/api.php", "test", 2, 1200), tts,
				new GkProperties.Media("ffmpeg", "ffprobe"), new GkProperties.Render("playwright", 720, 1280, 5, true));
		GkQuestion question = new GkQuestion("भारत की राजधानी क्या है?", List.of("मुंबई", "नई दिल्ली", "कोलकाता", "चेन्नई"),
				1, "नई दिल्ली भारत की राजधानी है।");

		Timeline timeline = new TtsService(props, List.of(new SarvamTtsEngine(props)))
			.narrate("test", jobDir, new VideoRequest("भारत", 1, "hi", "easy", false, null), List.of(question),
					System.out::println);

		assertThat(timeline.segments().get(0).durationMs()).isGreaterThan(1000);
		assertThat(Files.exists(jobDir.resolve("audio/q1_question.wav"))).isTrue();
	}

}
