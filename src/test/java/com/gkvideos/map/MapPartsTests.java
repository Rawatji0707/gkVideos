package com.gkvideos.map;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gkvideos.video.GkQuestion;

class MapPartsTests {

	@TempDir
	Path temp;

	@Test
	void namesAreNormalizedWithoutLosingDevanagari() {
		assertThat(GeoNames.normalize("The Ganges River")).isEqualTo("ganges");
		assertThat(GeoNames.normalize("São Tomé")).isEqualTo("sao tome");
		assertThat(GeoNames.normalize("गंगा")).isNotEmpty();
		assertThat(GeoNames.alias("Ganga")).isEqualTo("Ganges");
		assertThat(GeoNames.alias("Yarlung Tsangpo")).isEqualTo("Brahmaputra");
	}

	@Test
	void simplifierSnapsPointsAndKeepsRingsClosed() {
		String polygon = "{\"type\":\"Polygon\",\"coordinates\":[[[0.01,0.01],[1.02,0.0],[1.03,0.01],[1.0,1.0],[0.0,1.0],[0.01,0.01]]]}";
		assertThat(GeoJsonSimplifier.simplify(polygon, 0.5)).isEqualTo(
				"{\"type\":\"Polygon\",\"coordinates\":[[[0.0,0.0],[1.0,0.0],[1.0,1.0],[0.0,1.0],[0.0,0.0]]]}");
		String tiny = "{\"type\":\"Polygon\",\"coordinates\":[[[0.01,0.01],[0.02,0.01],[0.02,0.02],[0.01,0.01]]]}";
		assertThat(GeoJsonSimplifier.simplify(tiny, 0.5)).contains("0.02");
	}

	@Test
	void installerAcceptsVerifiedFilesAndSkipsBadOnesOffline() throws Exception {
		Path good = Files.writeString(temp.resolve("good.geojson"), "{}");
		Files.writeString(temp.resolve("bad.geojson"), "changed");
		String sha = MapDataInstaller.sha256(good);
		List<MapDataInstaller.Dataset> datasets = List.of(
				new MapDataInstaller.Dataset("good", "good.geojson", "http://unused", sha, 2, "PD", null),
				new MapDataInstaller.Dataset("bad", "bad.geojson", "http://unused", sha, 2, "PD", null),
				new MapDataInstaller.Dataset("missing", "missing.geojson", "http://unused", sha, 2, "PD", null));
		assertThat(new MapDataInstaller(temp, datasets, false).ensure()).containsOnlyKeys("good");
	}

	@Test
	void manifestListsPinnedPublicDomainData() {
		assertThat(MapDataInstaller.manifest()).extracting(MapDataInstaller.Dataset::id)
			.containsExactlyInAnyOrder("countries", "states", "rivers", "places");
		assertThat(MapDataInstaller.manifest()).allSatisfy(d -> {
			assertThat(d.url()).contains("/v5.1.2/");
			assertThat(d.sha256()).hasSize(64);
		});
	}

	@Test
	void pickerKeepsOnlyPlacesNamedInTheQuestion() {
		List<GkQuestion> questions = List.of(
				new GkQuestion("Which river flows through Varanasi?", List.of("Ganga", "Yamuna", "Godavari", "Kaveri"), 0,
						"The Ganga flows past Varanasi."),
				new GkQuestion("Who wrote the national anthem?", List.of("Tagore", "Bankim", "Iqbal", "Naidu"), 0, ""),
				new GkQuestion("Capital of Kerala?", List.of("Kochi", "Thiruvananthapuram", "Kozhikode", "Thrissur"), 1,
						""));
		LlmPlacePicker.Picks picks = new LlmPlacePicker.Picks(List.of(
				new LlmPlacePicker.Pick(1, "river", "Ganges", List.of("Ganga"), "India"),
				new LlmPlacePicker.Pick(2, "city", "Kolkata", List.of(), "India"),
				new LlmPlacePicker.Pick(3, "capital", "Thiruvananthapuram", List.of(), "India"),
				new LlmPlacePicker.Pick(3, "state", "Kerala", List.of(), "India"),
				new LlmPlacePicker.Pick(null, "city", "Delhi", List.of(), "India"),
				new LlmPlacePicker.Pick(1, "galaxy", "Milky Way", List.of(), null)));
		Map<Integer, PlaceQuery> english = LlmPlacePicker.validate(picks, questions, false);
		assertThat(english).containsOnlyKeys(1, 3);
		assertThat(english.get(3).kind()).isEqualTo(PlaceKind.CITY);
		assertThat(LlmPlacePicker.validate(picks, questions, true)).containsOnlyKeys(1, 2, 3);
		assertThat(LlmPlacePicker.validate(null, questions, false)).isEmpty();
	}

	@Test
	void pickerAcceptsABareListFromSmallModels() {
		String bare = "```json\n[{\"number\":1,\"kind\":\"city\",\"name\":\"Dispur\",\"altNames\":[],\"country\":\"India\"}]\n```";
		assertThat(LlmPlacePicker.parse(bare).places()).extracting(LlmPlacePicker.Pick::name).containsExactly("Dispur");
		String full = "{\"places\":[{\"number\":2,\"kind\":\"river\",\"name\":\"Ganga\"}]}";
		assertThat(LlmPlacePicker.parse(full).places()).extracting(LlmPlacePicker.Pick::number).containsExactly(2);
	}

	@Test
	void geoCacheRemembersFoundAndMissingPlaces() {
		Path file = temp.resolve("cache").resolve("geocode.json");
		GeoPlace place = new GeoPlace(PlaceKind.LANDMARK, "Taj Mahal", "", 78.04, 27.17,
				new double[] { 78.03, 27.16, 78.05, 27.18 }, null, null, GeoPlace.OPENSTREETMAP);
		int[] calls = { 0 };
		GeoLocator online = q -> {
			calls[0]++;
			return "Taj Mahal".equals(q.name()) ? Optional.of(place) : Optional.empty();
		};
		GeoLocator cached = ChainedLocator.cached(online, new GeoCache(file));
		PlaceQuery taj = new PlaceQuery(PlaceKind.LANDMARK, "Taj Mahal", List.of(), "India");
		PlaceQuery nowhere = new PlaceQuery(PlaceKind.LANDMARK, "Nowhere", List.of(), null);
		assertThat(cached.locate(taj)).isPresent();
		assertThat(cached.locate(nowhere)).isEmpty();
		GeoLocator reloaded = ChainedLocator.cached(online, new GeoCache(file));
		assertThat(reloaded.locate(taj)).get().extracting(GeoPlace::lon).isEqualTo(78.04);
		assertThat(reloaded.locate(nowhere)).isEmpty();
		assertThat(calls[0]).isEqualTo(2);
	}

	@Test
	void cityThatIsAlsoATinyRegionIsShownAsACity() {
		MapDataService data = MapFixtures.loaded();
		GeoPlace delhi = new LocalGazetteer(data).locate(new PlaceQuery(PlaceKind.ANY, "New Delhi", List.of(), null))
			.orElseThrow();
		assertThat(delhi.kind()).isEqualTo(PlaceKind.CITY);
		assertThat(delhi.layer()).isNull();
		GeoPlace kerala = new LocalGazetteer(data).locate(new PlaceQuery(PlaceKind.ANY, "Kerala", List.of(), null))
			.orElseThrow();
		assertThat(kerala.layer()).isEqualTo(MapDataService.STATES);
	}

	@Test
	void mapsUseTheNameTheQuizAskedFor() {
		GeoPlace place = new GeoPlace(PlaceKind.CITY, "Nur-Sultan", "नूर-सुल्तान", 71.4, 51.1,
				new double[] { 71.4, 51.1, 71.4, 51.1 }, null, null, GeoPlace.NATURAL_EARTH);
		assertThat(MapTimelineEnricher.label(place, "Astana, Kazakhstan", false)).isEqualTo("Astana");
		assertThat(MapTimelineEnricher.label(place, " ", false)).isEqualTo("Nur-Sultan");
		assertThat(MapTimelineEnricher.label(place, "Astana", true)).isEqualTo("नूर-सुल्तान");
	}

	@Test
	void chainSkipsFailingLocators() {
		GeoPlace place = new GeoPlace(PlaceKind.CITY, "X", "", 1, 2, new double[] { 1, 2, 1, 2 }, null, null, "t");
		GeoLocator broken = q -> {
			throw new IllegalStateException("offline");
		};
		ChainedLocator chain = new ChainedLocator(List.of(broken, q -> Optional.of(place)));
		assertThat(chain.locate(new PlaceQuery(PlaceKind.CITY, "X", null, null))).contains(place);
	}

}
