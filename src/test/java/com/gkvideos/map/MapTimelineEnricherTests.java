package com.gkvideos.map;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gkvideos.video.AnswerMap;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.QuestionVisual;
import com.gkvideos.video.Timeline;
import com.gkvideos.video.VideoRequest;

class MapTimelineEnricherTests {

	static final MapProperties PROPS = new MapProperties(true, Path.of("gk-data"), false, 3500, 1500,
			new MapProperties.Nominatim(false, "http://unused", "test", 1100));

	private final MapDataService data = MapFixtures.loaded();

	private final VideoRequest request = new VideoRequest("Indian geography", 2, "en", null, null, "ocean");

	private final GkQuestion kerala = new GkQuestion("Which state is called God's Own Country?",
			List.of("Goa", "Kerala", "Assam", "Sikkim"), 1, "Kerala is known as God's Own Country.");

	private final GkQuestion nehru = new GkQuestion("Who was the first Prime Minister of India?",
			List.of("Nehru", "Patel", "Bose", "Gandhi"), 0, "");

	private final AnswerMap keralaMap = new AnswerMap("state", "Kerala", List.of(), "India");

	@Test
	void addsApprovedMapsToAnswersAndHoldsThemLonger() {
		Timeline before = timeline(kerala.withAnswerMap(keralaMap), nehru);
		Timeline after = enricher().enrich(request, before, p -> {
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
		VideoRequest hindi = new VideoRequest("भूगोल", 2, "hi", null, null, "ocean");
		Timeline after = enricher().enrich(hindi, timeline(kerala.withAnswerMap(keralaMap), nehru), p -> {
		});
		assertThat(((MapScene) after.segments().get(2).overlays().get("map")).label()).isEqualTo("केरल");
	}

	@Test
	void cityInsideItsCountryIsAMarker() {
		GkQuestion capital = nehru.withAnswerMap(new AnswerMap("city", "New Delhi", List.of(), "India"));
		Timeline after = enricher().enrich(request, timeline(kerala, capital), p -> {
		});
		MapScene scene = (MapScene) after.segments().get(5).overlays().get("map");
		assertThat(scene.type()).isEqualTo(MapScene.MARKER);
		assertThat(scene.featureUrl()).isNull();
		assertThat(scene.focusCountry()).isEqualTo("IND");
		assertThat(scene.view()[0]).isLessThan(68.0);
	}

	@Test
	void markerWithoutCountryHintIsFramedByTheCountryItIsIn() {
		GkQuestion capital = nehru.withAnswerMap(new AnswerMap("city", "New Delhi", List.of(), null));
		Timeline after = enricher().enrich(request, timeline(kerala, capital), p -> {
		});
		assertThat(((MapScene) after.segments().get(5).overlays().get("map")).focusCountry()).isEqualTo("IND");
	}

	@Test
	void nothingChangesWithoutApprovedMapsOrData() {
		Timeline plain = timeline(kerala, nehru);
		assertThat(enricher().enrich(request, plain, p -> {
		})).isSameAs(plain);
		MapDataService empty = new MapDataService(Map::of);
		Timeline approved = timeline(kerala.withAnswerMap(keralaMap), nehru);
		assertThat(new MapTimelineEnricher(empty, new LocalGazetteer(empty), PROPS).enrich(request, approved, p -> {
		})).isSameAs(approved);
	}

	@Test
	void suggestsAnswersThatArePlacesAndModelPicksThatCanBeFound() {
		GkQuestion anthem = new GkQuestion("Where is the Red Fort?", List.of("Agra", "Delhi", "Jaipur", "Lucknow"), 1,
				"The Red Fort is in Delhi.");
		PlaceSource source = (r, q) -> Map.of(1, new PlaceQuery(PlaceKind.STATE, "Kerala", List.of(), "India"), 2,
				new PlaceQuery(PlaceKind.CITY, "Atlantis", List.of(), null), 3,
				new PlaceQuery(PlaceKind.CITY, "New Delhi", List.of("Delhi"), "India"));
		MapSuggester suggester = new MapSuggester(data, source, new LocalGazetteer(data));

		Map<Integer, AnswerMap> maps = suggester.suggest(request, List.of(kerala, nehru, anthem));

		assertThat(maps).containsOnlyKeys(0, 2);
		assertThat(maps.get(0)).isEqualTo(new AnswerMap("state", "Kerala", List.of(), null));
	}

	@Test
	void answersThatArePlacesAreSuggestedEvenWhenThePickerFails() {
		PlaceSource broken = (r, q) -> {
			throw new IllegalStateException("model down");
		};
		Map<Integer, AnswerMap> maps = new MapSuggester(data, broken, new LocalGazetteer(data)).suggest(request,
				List.of(kerala, nehru));
		assertThat(maps).containsOnlyKeys(0);
		assertThat(new MapSuggester(data, broken, new LocalGazetteer(data))
			.suggest(new VideoRequest("भूगोल", 2, "hi", null, null, "ocean"), List.of(kerala, nehru))).isEmpty();

		GkQuestion highlighted = kerala.withVisual(new QuestionVisual("map", "Kerala", "identify", "state", "India",
				null));
		List<List<GkQuestion>> seen = new ArrayList<>();
		PlaceSource recording = (r, q) -> {
			seen.add(q);
			return Map.of(1, new PlaceQuery(PlaceKind.STATE, "Kerala", List.of(), "India"));
		};
		Map<Integer, AnswerMap> skipping = new MapSuggester(data, recording, new LocalGazetteer(data)).suggest(request,
				List.of(highlighted, kerala));
		assertThat(seen).singleElement().asList().containsExactly(kerala);
		assertThat(skipping).containsOnlyKeys(1);
	}

	private MapTimelineEnricher enricher() {
		return new MapTimelineEnricher(data, new LocalGazetteer(data), PROPS);
	}

	private Timeline timeline(GkQuestion... questions) {
		List<Timeline.Segment> segments = new ArrayList<>();
		for (int i = 0; i < questions.length; i++) {
			GkQuestion q = questions[i];
			int n = i + 1;
			segments.add(new Timeline.Segment(Timeline.Type.QUESTION, n, q, null, 6000, "q" + n + "_question.mp3"));
			segments.add(new Timeline.Segment(Timeline.Type.COUNTDOWN, n, q, null, 5000, null));
			segments.add(new Timeline.Segment(Timeline.Type.ANSWER, n, q, null, 4000, "q" + n + "_answer.mp3"));
		}
		long total = segments.stream().mapToLong(Timeline.Segment::durationMs).sum();
		return new Timeline("job1", "Quiz", "en", "ocean", 720, 1280, Timeline.END_MARKER, segments, total, List.of());
	}

}
