package com.gkvideos.visual;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.QuestionVisual;
import com.gkvideos.video.Timeline;
import com.gkvideos.video.VideoRequest;
import com.gkvideos.video.Visual;

class VisualTimelineEnricherTests {

	private final VisualTimelineEnricher enricher = new VisualTimelineEnricher(
			new VisualProperties(true, List.of("pd"), 2000));

	private final VideoRequest request = new VideoRequest("Flags", 2, "en", null, null, "ocean");

	@Test
	void pictureStaysForQuestionCountdownAndAnswer() {
		Visual visual = new Visual("image", Map.of("url", "/api/visual/images/a.jpg"), "pd", "Image: X · Public domain");
		GkQuestion pictured = new GkQuestion("Whose flag is this?", List.of("India", "Nepal", "Peru", "Chad"), 0, "",
				new QuestionVisual("commons", "Flag of India", "identify", null, null, visual));
		GkQuestion plain = new GkQuestion("Capital of Peru?", List.of("Lima", "Quito", "Cusco", "Bogota"), 0, "");
		Timeline before = timeline(pictured, plain);

		Timeline after = enricher.enrich(request, before, p -> {
		});

		assertThat(after.plugins()).containsExactly("image");
		assertThat(after.totalMs()).isEqualTo(before.totalMs() + 2000);
		assertThat(after.segments().get(0).overlays()).isEmpty();
		Object media = after.segments().get(1).overlays().get(VisualTimelineEnricher.MEDIA);
		assertThat(media).isEqualTo(Map.of("plugin", "image", "scene", visual.data(), "attribution",
				"Image: X · Public domain"));
		assertThat(after.segments().get(2).overlays().get("media")).isEqualTo(media);
		assertThat(after.segments().get(3).overlays().get("media")).isEqualTo(media);
		assertThat(after.segments().get(1).durationMs()).isEqualTo(8000);
		assertThat(after.segments().get(4).overlays()).isEmpty();
	}

	@Test
	void timelineWithoutPicturesIsReturnedUnchanged() {
		GkQuestion plain = new GkQuestion("Capital of Peru?", List.of("Lima", "Quito", "Cusco", "Bogota"), 0, "");
		Timeline before = timeline(plain, plain);
		assertThat(enricher.enrich(request, before, p -> {
		})).isSameAs(before);
	}

	private static Timeline timeline(GkQuestion first, GkQuestion second) {
		List<Timeline.Segment> segments = List.of(
				new Timeline.Segment(Timeline.Type.INTRO, 0, null, "Quiz", 3000, "intro.mp3"),
				new Timeline.Segment(Timeline.Type.QUESTION, 1, first, null, 6000, "q1.mp3"),
				new Timeline.Segment(Timeline.Type.COUNTDOWN, 1, first, null, 5000, null),
				new Timeline.Segment(Timeline.Type.ANSWER, 1, first, null, 4000, "a1.mp3"),
				new Timeline.Segment(Timeline.Type.QUESTION, 2, second, null, 6000, "q2.mp3"));
		long total = segments.stream().mapToLong(Timeline.Segment::durationMs).sum();
		return new Timeline("job", "Quiz", "en", "ocean", 720, 1280, Timeline.END_MARKER, segments, total, List.of());
	}

}
