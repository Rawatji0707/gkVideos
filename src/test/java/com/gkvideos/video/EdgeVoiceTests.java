package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import com.gkvideos.config.GkProperties;

class EdgeVoiceTests {

	private static EdgeTtsEngine engine() {
		GkProperties props = new GkProperties(Path.of("gk-output"), "http://localhost:8080",
				new GkProperties.Tavily("", "https://api.tavily.com", 5, 1000, 6000, "basic"),
				new GkProperties.Wikipedia(false, "https://en.wikipedia.org/w/api.php", "test", 2, 1200),
				GkProperties.Tts.edgeOnly(), new GkProperties.Media("ffmpeg", "ffprobe"),
				new GkProperties.Render("playwright", 720, 1280, 3, true));
		return new EdgeTtsEngine(props);
	}

	@Test
	void picksTheBritishOrIndianVoiceOfTheGenderForEnglish() {
		EdgeTtsEngine edge = engine();

		assertThat(edge.voiceFor(false, VoiceType.of("british", "female"))).isEqualTo("en-GB-SoniaNeural");
		assertThat(edge.voiceFor(false, VoiceType.of("british", "male"))).isEqualTo("en-GB-RyanNeural");
		assertThat(edge.voiceFor(false, VoiceType.of("indian", "female"))).isEqualTo("en-IN-NeerjaNeural");
		assertThat(edge.voiceFor(false, VoiceType.of("indian", "male"))).isEqualTo("en-IN-PrabhatNeural");
	}

	@Test
	void hindiOnlyFollowsTheGenderWhateverTheAccent() {
		EdgeTtsEngine edge = engine();

		assertThat(edge.voiceFor(true, VoiceType.of("british", "female"))).isEqualTo("hi-IN-SwaraNeural");
		assertThat(edge.voiceFor(true, VoiceType.of("british", "male"))).isEqualTo("hi-IN-MadhurNeural");
		assertThat(edge.voiceFor(true, VoiceType.of("indian", "male"))).isEqualTo("hi-IN-MadhurNeural");
	}

	@Test
	void noPickKeepsTheIndianFemaleVoice() {
		EdgeTtsEngine edge = engine();

		assertThat(edge.voiceFor(false, null)).isEqualTo("en-IN-NeerjaNeural");
		assertThat(edge.voiceFor(true, null)).isEqualTo("hi-IN-SwaraNeural");
	}

	@Test
	void offersTheFourEnglishVoicesBritishFirst() {
		assertThat(engine().voiceOptions()).extracting(VoiceOption::label)
			.containsExactly("British female", "British male", "Indian female", "Indian male");
	}

	@Test
	void voiceTypesAreNormalisedAndUnknownValuesDropped() {
		assertThat(VoiceType.of(" British ", "MALE")).isEqualTo(new VoiceType("british", "male"));
		assertThat(VoiceType.of("martian", "female")).isEqualTo(new VoiceType(null, "female"));
		assertThat(VoiceType.of(null, null)).isNull();
		assertThat(VoiceType.of("", "robot")).isNull();
	}

}
