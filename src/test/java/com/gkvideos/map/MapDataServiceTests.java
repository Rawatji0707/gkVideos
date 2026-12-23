package com.gkvideos.map;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class MapDataServiceTests {

	private final MapDataService data = MapFixtures.loaded();

	private final LocalGazetteer gazetteer = new LocalGazetteer(data);

	@Test
	void loadsEveryLayerAndSkipsNonRivers() {
		assertThat(data.ready()).isTrue();
		assertThat(data.summary()).contains("countries=3", "states=3", "rivers=1", "places=4");
	}

	@Test
	void findsCountriesByEnglishOrHindiName() {
		assertThat(data.country("Republic of India")).get().extracting(GeoFeature::id).isEqualTo("IND");
		assertThat(data.country("भारत")).get().extracting(GeoFeature::id).isEqualTo("IND");
		assertThat(data.country("the United Kingdom")).get().extracting(GeoFeature::id).isEqualTo("GBR");
	}

	@Test
	void findsStatesByAlternativeNamesAndAliases() {
		assertThat(gazetteer.locate(new PlaceQuery(PlaceKind.STATE, "Keralam", List.of(), "India")))
			.get().extracting(GeoPlace::featureId).isEqualTo("IND-2051");
		GeoPlace odisha = gazetteer.locate(new PlaceQuery(PlaceKind.STATE, "Orissa state", List.of(), null)).orElseThrow();
		assertThat(odisha.name()).isEqualTo("Odisha");
		assertThat(odisha.nameHi()).isEqualTo("ओड़िशा");
		assertThat(odisha.layer()).isEqualTo(MapDataService.STATES);
	}

	@Test
	void mergesRiverPiecesAndUnderstandsGanga() {
		GeoPlace ganga = gazetteer.locate(new PlaceQuery(PlaceKind.RIVER, "Ganga", List.of(), "India")).orElseThrow();
		assertThat(ganga.name()).isEqualTo("Ganges");
		assertThat(ganga.bbox()).containsExactly(78.0, 22.0, 88.5, 30.0);
		String geometry = data.geometry(MapDataService.RIVERS, ganga.featureId()).orElseThrow();
		assertThat(geometry).startsWith("{\"type\":\"MultiLineString\"").contains("[88.5,22.0]", "[78.0,30.0]");
	}

	@Test
	void countryHintPicksTheRightCity() {
		GeoPlace india = gazetteer.locate(new PlaceQuery(PlaceKind.CITY, "Hyderabad", List.of(), "India")).orElseThrow();
		GeoPlace pakistan = gazetteer.locate(new PlaceQuery(PlaceKind.CITY, "Hyderabad", List.of(), "Pakistan"))
			.orElseThrow();
		assertThat(india.lon()).isEqualTo(78.5);
		assertThat(pakistan.lon()).isEqualTo(68.4);
		assertThat(india.layer()).isNull();
	}

	@Test
	void oldCityNamesResolveThroughAliases() {
		assertThat(gazetteer.locate(new PlaceQuery(PlaceKind.CITY, "Bombay", List.of(), null)))
			.get().extracting(GeoPlace::name).isEqualTo("Mumbai");
	}

	@Test
	void countriesInBoxAndUnknownNames() {
		assertThat(data.countriesIn(new double[] { 70, 20, 80, 30 })).extracting(GeoFeature::id)
			.containsExactlyInAnyOrder("IND", "PAK");
		assertThat(gazetteer.locate(new PlaceQuery(PlaceKind.CITY, "Atlantis", List.of(), null))).isEmpty();
	}

	@Test
	void findsTheCountryContainingAPoint() {
		assertThat(data.countryAt(77.2, 28.6)).get().extracting(GeoFeature::id).isEqualTo("IND");
		assertThat(data.countryAt(65.0, 30.0)).get().extracting(GeoFeature::id).isEqualTo("PAK");
		assertThat(data.countryAt(-40.0, 0.0)).isEmpty();
	}

	@Test
	void missingCountriesMakeTheServiceUnavailable() {
		MapDataService empty = new MapDataService(Map::of);
		empty.load();
		assertThat(empty.state()).isEqualTo(MapDataService.State.UNAVAILABLE);
		assertThat(new LocalGazetteer(empty).locate(new PlaceQuery(PlaceKind.COUNTRY, "India", List.of(), null)))
			.isEmpty();
	}

}
