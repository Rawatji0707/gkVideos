package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gkvideos.config.GkProperties;

class TtsServiceTests {

	private static final GkQuestion QUESTION = new GkQuestion("Capital of India?",
			List.of("Mumbai", "New Delhi", "Kolkata", "Chennai"), 1, "New Delhi");

	private static final VideoRequest REQUEST = new VideoRequest("India", 1, "en", "easy", false, null);

	@Test
	void fallsBackToNextEngineAndRedoesTheWholeVideo() {
		FakeEngine sarvam = new FakeEngine("sarvam", true, 2);
		FakeEngine edge = new FakeEngine("edge", true, -1);

		Timeline timeline = service("sarvam,edge", sarvam, edge).narrate("job", Path.of("target/tts-test"), REQUEST,
				List.of(QUESTION), s -> {
				});

		assertThat(sarvam.calls).hasSize(2);
		assertThat(edge.calls).hasSize(2);
		assertThat(timeline.segments().get(0).audioFile()).endsWith("q1_question.fake");
	}

	@Test
	void skipsEnginesThatAreNotConfigured() {
		FakeEngine sarvam = new FakeEngine("sarvam", false, -1);
		FakeEngine edge = new FakeEngine("edge", true, -1);

		service("sarvam,edge", sarvam, edge).narrate("job", Path.of("target/tts-test"), REQUEST, List.of(QUESTION),
				s -> {
				});

		assertThat(sarvam.calls).isEmpty();
		assertThat(edge.calls).hasSize(2);
	}

	@Test
	void usesEdgeWhenNothingInTheRouteIsUsable() {
		FakeEngine sarvam = new FakeEngine("sarvam", false, -1);
		FakeEngine edge = new FakeEngine("edge", true, -1);

		service("sarvam", sarvam, edge).narrate("job", Path.of("target/tts-test"), REQUEST, List.of(QUESTION), s -> {
		});

		assertThat(edge.calls).hasSize(2);
	}

	@Test
	void theVoiceTheUserPicksBeatsTheConfiguredRoute() {
		FakeEngine sarvam = new FakeEngine("sarvam", true, -1);
		FakeEngine edge = new FakeEngine("edge", true, -1);

		service("edge", sarvam, edge).narrate("job", Path.of("target/tts-test"), REQUEST, List.of(QUESTION), "sarvam",
				s -> {
				});
		assertThat(sarvam.calls).hasSize(2);
		assertThat(edge.calls).isEmpty();

		sarvam.calls.clear();
		service("sarvam,edge", sarvam, edge).narrate("job", Path.of("target/tts-test"), REQUEST, List.of(QUESTION),
				"edge", s -> {
				});
		assertThat(sarvam.calls).isEmpty();
		assertThat(edge.calls).hasSize(2);
	}

	@Test
	void theVoiceTypeIsPassedToEveryClipAndKeptWhenFallingBack() {
		FakeEngine sarvam = new FakeEngine("sarvam", true, 1);
		FakeEngine edge = new FakeEngine("edge", true, -1);
		VoiceType type = VoiceType.of("british", "male");

		service("edge", sarvam, edge).narrate("job", Path.of("target/tts-test"), REQUEST, List.of(QUESTION), "sarvam",
				type, s -> {
				});

		assertThat(edge.types).containsExactly(type, type);
	}

	@Test
	void noVoiceTypeLeavesTheEngineDefault() {
		FakeEngine edge = new FakeEngine("edge", true, -1);

		service("edge", edge).narrate("job", Path.of("target/tts-test"), REQUEST, List.of(QUESTION), s -> {
		});

		assertThat(edge.types).containsOnlyNulls();
	}

	@Test
	void edgeHasABritishAndAnIndianVoiceForEachGender() {
		GkProperties.Tts tts = GkProperties.Tts.edgeOnly();

		assertThat(tts.englishVoice()).isEqualTo("en-IN-NeerjaNeural");
		assertThat(tts.englishMaleVoice()).isEqualTo("en-IN-PrabhatNeural");
		assertThat(tts.britishVoice()).isEqualTo("en-GB-SoniaNeural");
		assertThat(tts.britishMaleVoice()).isEqualTo("en-GB-RyanNeural");
		assertThat(tts.hindiMaleVoice()).isEqualTo("hi-IN-MadhurNeural");
	}

	@Test
	void aPickedVoiceThatFailsFallsBackToEdge() {
		FakeEngine sarvam = new FakeEngine("sarvam", true, 1);
		FakeEngine edge = new FakeEngine("edge", true, -1);

		service("edge", sarvam, edge).narrate("job", Path.of("target/tts-test"), REQUEST, List.of(QUESTION), "sarvam",
				s -> {
				});

		assertThat(edge.calls).hasSize(2);
	}

	@Test
	void anUnusableOrUnknownPickUsesTheConfiguredRoute() {
		FakeEngine sarvam = new FakeEngine("sarvam", false, -1);
		FakeEngine edge = new FakeEngine("edge", true, -1);
		List<String> messages = new ArrayList<>();

		service("edge", sarvam, edge).narrate("job", Path.of("target/tts-test"), REQUEST, List.of(QUESTION), "sarvam",
				messages::add);
		service("edge", sarvam, edge).narrate("job", Path.of("target/tts-test"), REQUEST, List.of(QUESTION), "nope",
				s -> {
				});

		assertThat(sarvam.calls).isEmpty();
		assertThat(edge.calls).hasSize(4);
		assertThat(messages).anyMatch(m -> m.contains("not available"));
	}

	@Test
	void listsEveryVoiceWithTheConfiguredOneFirst() {
		FakeEngine sarvam = new FakeEngine("sarvam", false, -1);
		FakeEngine edge = new FakeEngine("edge", true, -1);

		List<TtsService.Voice> voices = service("edge", sarvam, edge).voices();

		assertThat(voices).extracting(TtsService.Voice::name).containsExactly("edge", "sarvam");
		assertThat(voices).extracting(TtsService.Voice::preferred).containsExactly(true, false);
		assertThat(voices).extracting(TtsService.Voice::available).containsExactly(true, false);
		assertThat(voices.get(1).reason()).isNotBlank();
		assertThat(voices.get(0).types()).extracting(VoiceOption::gender).containsExactly("female", "male");
	}

	@Test
	void failsWhenEveryEngineFails() {
		FakeEngine edge = new FakeEngine("edge", true, 1);

		assertThatThrownBy(() -> service("edge", edge).narrate("job", Path.of("target/tts-test"), REQUEST,
				List.of(QUESTION), s -> {
				})).isInstanceOf(IllegalStateException.class).hasMessageContaining("No voice engine worked");
	}

	@Test
	void answerCarriesTheCaptionAndStaysUntilItIsRead() {
		GkQuestion q = new GkQuestion("Largest brackish water lagoon in India?",
				List.of("Dal Lake", "Chilika Lake", "Wular Lake", "Sambhar Lake"), 1,
				"Located in Odisha, Chilika is India's largest brackish water lagoon. It is also a paradise for birds.");

		Timeline.Segment answer = service("edge", new FakeEngine("edge", true, -1))
			.narrate("job", Path.of("target/tts-test"), REQUEST, List.of(q), s -> {
			})
			.segments()
			.get(2);

		assertThat(answer.type()).isEqualTo(Timeline.Type.ANSWER);
		assertThat(answer.text()).isEqualTo("Located in Odisha, Chilika is India's largest brackish water lagoon.");
		// The caption appears DELAY_MS after the card starts (the chime only delays the voice).
		long read = AnswerCaption.DELAY_MS + AnswerCaption.readMs(answer.text());
		assertThat(answer.durationMs()).isEqualTo(read).isGreaterThan(1500 + TtsService.ANSWER_CHIME_MS
				+ TtsService.ANSWER_HOLD_MS);
	}

	@Test
	void approvedAnswerPictureAddsTimeToBeTakenIn() {
		AnswerPicture picture = new AnswerPicture("Chilika Lake", "/api/visual/images/a.jpg", "pd", "Commons");
		GkQuestion text = new GkQuestion("Largest lagoon?", List.of("Dal Lake", "Chilika Lake", "Wular Lake", "Sambhar Lake"),
				1, "Chilika is India's largest brackish water lagoon.");
		GkQuestion bare = new GkQuestion("Largest lagoon?", List.of("Dal Lake", "Chilika Lake", "Wular Lake", "Sambhar Lake"),
				1, "");
		TtsService service = service("edge", new FakeEngine("edge", true, -1));

		Timeline.Segment plain = service.narrate("job", Path.of("target/tts-test"), REQUEST, List.of(text), s -> {
		}).segments().get(2);
		Timeline.Segment withPicture = service.narrate("job", Path.of("target/tts-test"), REQUEST,
				List.of(text.withAnswerPicture(picture)), s -> {
				}).segments().get(2);
		Timeline.Segment pictureOnly = service.narrate("job", Path.of("target/tts-test"), REQUEST,
				List.of(bare.withAnswerPicture(picture)), s -> {
				}).segments().get(2);

		// The answer stays for the longer of its voice and the time to read, plus a moment for the picture.
		long voice = 1500 + TtsService.ANSWER_CHIME_MS + TtsService.ANSWER_HOLD_MS;
		long read = AnswerCaption.DELAY_MS + AnswerCaption.readMs(text.caption());
		assertThat(plain.durationMs()).isEqualTo(Math.max(voice, read));
		assertThat(withPicture.durationMs()).isEqualTo(Math.max(voice, read + AnswerCaption.PICTURE_EXTRA_MS));
		assertThat(pictureOnly.text()).isNull();
		assertThat(pictureOnly.durationMs()).isEqualTo(Math.max(voice, AnswerCaption.DELAY_MS
				+ AnswerCaption.MIN_READ_MS + AnswerCaption.PICTURE_EXTRA_MS));
	}

	@Test
	void answerWithoutExplanationKeepsItsSpokenLength() {
		GkQuestion q = new GkQuestion("Capital of India?", List.of("Mumbai", "New Delhi", "Kolkata", "Chennai"), 1, "");

		Timeline.Segment answer = service("edge", new FakeEngine("edge", true, -1))
			.narrate("job", Path.of("target/tts-test"), REQUEST, List.of(q), s -> {
			})
			.segments()
			.get(2);

		assertThat(answer.text()).isNull();
		assertThat(answer.durationMs()).isEqualTo(1500 + TtsService.ANSWER_CHIME_MS + TtsService.ANSWER_HOLD_MS);
	}

	private static TtsService service(String routes, TtsEngine... engines) {
		GkProperties.Tts edge = GkProperties.Tts.edgeOnly();
		GkProperties.Tts tts = new GkProperties.Tts(edge.command(), edge.englishVoice(), edge.hindiVoice(),
				edge.englishMaleVoice(), edge.hindiMaleVoice(), edge.britishVoice(), edge.britishMaleVoice(), edge.rate(), routes, edge.sarvam());
		GkProperties props = new GkProperties(Path.of("gk-output"), "http://localhost:8080",
				new GkProperties.Tavily("", "https://api.tavily.com", 5, 1000, 6000, "basic"),
				new GkProperties.Wikipedia(false, "https://en.wikipedia.org/w/api.php", "test", 2, 1200), tts,
				new GkProperties.Media("ffmpeg", "ffprobe"), new GkProperties.Render("playwright", 720, 1280, 3, true));
		return new TtsService(props, List.of(engines)) {
			@Override
			long durationMs(Path file) {
				return 1500;
			}
		};
	}

	/** Records its calls and throws on the given 1-based call number (never when it is -1). */
	private static final class FakeEngine implements TtsEngine {

		final List<String> calls = new ArrayList<>();

		final List<VoiceType> types = new ArrayList<>();

		private final String name;

		private final boolean available;

		private final int failOnCall;

		FakeEngine(String name, boolean available, int failOnCall) {
			this.name = name;
			this.available = available;
			this.failOnCall = failOnCall;
		}

		@Override
		public String name() {
			return name;
		}

		@Override
		public boolean available() {
			return available;
		}

		@Override
		public Path synthesize(String text, boolean hindi, VoiceType type, Path basePath) {
			types.add(type);
			return synthesize(text, hindi, basePath);
		}

		@Override
		public Path synthesize(String text, boolean hindi, Path basePath) {
			calls.add(text);
			if (calls.size() == failOnCall) {
				throw new IllegalStateException(name + " broke");
			}
			return basePath.resolveSibling(basePath.getFileName() + ".fake");
		}

	}

}
