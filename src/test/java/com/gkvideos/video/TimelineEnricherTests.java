package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

class TimelineEnricherTests {

	private final VideoRequest request = new VideoRequest("Rivers", 1, "en", null, null, "ocean");

	private final List<String> progress = new ArrayList<>();

	@Test
	void withoutEnrichersTheTimelineIsUntouched() {
		Timeline timeline = timeline();
		assertThat(VideoJobService.enrich(List.of(), request, timeline, progress::add)).isSameAs(timeline);
	}

	@Test
	void overlaysAndLongerSegmentsAreAccepted() {
		Timeline enriched = VideoJobService.enrich(List.of(enricher("extra", (r, t) -> {
			List<Timeline.Segment> segments = new ArrayList<>(t.segments());
			segments.set(1, segments.get(1).withOverlay("demo", "data", 1000));
			return t.withSegments(segments).withPlugin("demo");
		})), request, timeline(), progress::add);
		assertThat(enriched.totalMs()).isEqualTo(11000);
		assertThat(enriched.plugins()).containsExactly("demo");
		assertThat(enriched.segments().get(1).overlays()).containsEntry("demo", "data");
	}

	@Test
	void openingHookSurvivesEnrichers() {
		Timeline enriched = VideoJobService.enrich(List.of(enricher("extra", (r, t) -> {
			List<Timeline.Segment> segments = new ArrayList<>(t.segments());
			segments.set(1, segments.get(1).withOverlay("demo", "data", 1000));
			return t.withSegments(segments).withPlugin("demo");
		})), request, timeline().withHook("  India's Temple Mysteries! 🔱 "), progress::add);

		assertThat(enriched.hook()).isEqualTo("India's Temple Mysteries! 🔱");
		assertThat(timeline().withHook("  ").hook()).isNull();
	}

	@Test
	void failingOrReorderingEnrichersAreSkipped() {
		TimelineEnricher failing = enricher("failing", (r, t) -> {
			throw new IllegalStateException("boom");
		});
		TimelineEnricher reordering = enricher("reordering",
				(r, t) -> t.withSegments(List.of(t.segments().get(1), t.segments().get(0))));
		TimelineEnricher shortening = enricher("shortening", (r, t) -> {
			Timeline.Segment s = t.segments().get(0);
			return t.withSegments(List.of(new Timeline.Segment(s.type(), s.number(), s.question(), s.text(), 1,
					s.audioFile()), t.segments().get(1)));
		});
		Timeline timeline = timeline();
		assertThat(VideoJobService.enrich(List.of(failing, reordering, shortening), request, timeline, progress::add))
			.isSameAs(timeline);
		assertThat(progress).hasSize(3);
	}

	private interface Body {

		Timeline apply(VideoRequest request, Timeline timeline);

	}

	private static TimelineEnricher enricher(String name, Body body) {
		return new TimelineEnricher() {
			@Override
			public String name() {
				return name;
			}

			@Override
			public Timeline enrich(VideoRequest request, Timeline timeline, Consumer<String> progress) {
				return body.apply(request, timeline);
			}
		};
	}

	private static Timeline timeline() {
		GkQuestion q = new GkQuestion("Longest river?", List.of("Ganga", "Yamuna", "Godavari", "Kaveri"), 0, "");
		List<Timeline.Segment> segments = List.of(
				new Timeline.Segment(Timeline.Type.QUESTION, 1, q, null, 6000, "q1_question.mp3"),
				new Timeline.Segment(Timeline.Type.ANSWER, 1, q, null, 4000, "q1_answer.mp3"));
		return new Timeline("job", "Quiz", "en", "ocean", 720, 1280, Timeline.END_MARKER, segments, 10000, List.of());
	}

}
