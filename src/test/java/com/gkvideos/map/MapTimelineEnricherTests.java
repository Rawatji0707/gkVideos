package com.gkvideos.map;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.Timeline;
import com.gkvideos.video.VideoRequest;

class MapTimelineEnricherTests {

	static final MapProperties PROPS = new MapProperties(true, Path.of("gk-data"), false, 3500, 1500,
			new MapProperties.Nominatim(false, "http://unused", "test", 1100));

	private final MapDataService data = MapFixtures.loaded();

	private final VideoRequest request = new VideoRequest("Indian geography", 2, "en", null, null, "ocean");

	private final List<GkQuestion> questions = List.of(
			new GkQuestion("Which state is called God's Own Country?", List.of("Goa", "Kerala", "Assam", "Sikkim"), 1,
					"Kerala is known as God's Own Country."),
			new GkQuestion("Who was the first Prime Minister of India?", List.of("Nehru", "Patel", "Bose", "Gandhi"), 0,
					""));

	@Test
	void addsMapToAnswersOfPlacesAndHoldsThemLonger() {
		PlaceSource source = (r, q) -> Map.of(1, new PlaceQuery(PlaceKind.STATE, "Kerala", List.of(), "India"));
		Timeline before = timeline();
		Timeline after = enricher(source).enrich(request, before, p -> {
		});

		assertThat(after.plugins()).containsExactly("map");
		assertThat(after.totalMs()).isEqualTo(before.totalMs() + 3500);
		MapScene scene = (MapScene) after.segments().get(2).overlays().get("map");
		assertThat(scene.type()).isEqualTo(MapScene.REGION);
		assertThat(scene.label()).isEqualTo("Kerala");
		assertThat(scene.labelled()).isTrue();
		assertThat(scene.featureUrl()).startsWith("/api/map/features/states/IND-2051?tolerance=");
		assertThat(scene.countriesUrl()).startsWith("/api/map/countries?bbox=");
		assertThat(scene.attribution()).isEqualTo("Map: Natural Earth");
		assertThat(after.segments().get(5).overlays()).isEmpty();
		assertThat(after.segments().get(0)).isEqualTo(before.segments().get(0));
	}

	@Test
	void hindiVideosUseHindiLabels() {
		PlaceSource source = (r, q) -> Map.of(1, new PlaceQuery(PlaceKind.STATE, "Kerala", List.of(), "India"));
		VideoRequest hindi = new VideoRequest("भूगोल", 2, "hi", null, null, "ocean");
		Timeline after = enricher(source).enrich(hindi, timeline(), p -> {
		});
		assertThat(((MapScene) after.segments().get(2).overlays().get("map")).label()).isEqualTo("केरल");
	}

	@Test
	void cityInsideItsCountryIsAMarker() {
		PlaceSource source = (r, q) -> Map.of(2, new PlaceQuery(PlaceKind.CITY, "New Delhi", List.of(), "India"));
		Timeline after = enricher(source).enrich(request, timeline(), p -> {
		});
		MapScene scene = (MapScene) after.segments().get(5).overlays().get("map");
		assertThat(scene.type()).isEqualTo(MapScene.MARKER);
		assertThat(scene.featureUrl()).isNull();
		assertThat(scene.focusCountry()).isEqualTo("IND");
		assertThat(scene.view()[0]).isLessThan(68.0);
	}

	@Test
	void markerWithoutCountryHintIsFramedByTheCountryItIsIn() {
		PlaceSource source = (r, q) -> Map.of(2, new PlaceQuery(PlaceKind.CITY, "New Delhi", List.of(), null));
		Timeline after = enricher(source).enrich(request, timeline(), p -> {
		});
		assertThat(((MapScene) after.segments().get(5).overlays().get("map")).focusCountry()).isEqualTo("IND");
	}

	@Test
	void failingPickerFallsBackToAnswersInLocalData() {
		PlaceSource broken = (r, q) -> {
			throw new IllegalStateException("model down");
		};
		Timeline after = enricher(broken).enrich(request, timeline(), p -> {
		});
		assertThat(after.segments().get(2).overlays()).containsKey("map");
		assertThat(after.segments().get(5).overlays()).isEmpty();
	}

	@Test
	void nothingChangesWhenNoPlaceIsFoundOrDataIsMissing() {
		Timeline before = timeline();
		assertThat(enricher((r, q) -> Map.of()).enrich(request, before, p -> {
		})).isSameAs(before);
		MapDataService empty = new MapDataService(Map::of);
		MapTimelineEnricher noData = new MapTimelineEnricher(empty,
				(r, q) -> Map.of(1, new PlaceQuery(PlaceKind.STATE, "Kerala", List.of(), null)), new LocalGazetteer(empty),
				PROPS);
		assertThat(noData.enrich(request, before, p -> {
		})).isSameAs(before);
	}

	private MapTimelineEnricher enricher(PlaceSource source) {
		return new MapTimelineEnricher(data, source, new LocalGazetteer(data), PROPS);
	}

	private Timeline timeline() {
		List<Timeline.Segment> segments = new ArrayList<>();
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			int n = i + 1;
			segments.add(new Timeline.Segment(Timeline.Type.QUESTION, n, q, null, 6000, "q" + n + "_question.mp3"));
			segments.add(new Timeline.Segment(Timeline.Type.COUNTDOWN, n, q, null, 5000, null));
			segments.add(new Timeline.Segment(Timeline.Type.ANSWER, n, q, null, 4000, "q" + n + "_answer.mp3"));
		}
		long total = segments.stream().mapToLong(Timeline.Segment::durationMs).sum();
		return new Timeline("job1", "Quiz", "en", "ocean", 720, 1280, Timeline.END_MARKER, segments, total, List.of());
	}

}
