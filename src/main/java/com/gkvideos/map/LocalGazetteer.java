package com.gkvideos.map;

import java.util.List;
import java.util.Optional;

/** Looks places up in the offline Natural Earth layers. */
public class LocalGazetteer implements GeoLocator {

	private static final List<String> ANY_ORDER = List.of(MapDataService.COUNTRIES, MapDataService.STATES,
			MapDataService.PLACES, MapDataService.RIVERS);

	private static final double CITY_REGION_SPAN = 2;

	private final MapDataService data;

	public LocalGazetteer(MapDataService data) {
		this.data = data;
	}

	@Override
	public Optional<GeoPlace> locate(PlaceQuery query) {
		if (!data.ready() || query.kind() == null) {
			return Optional.empty();
		}
		List<String> layers = switch (query.kind()) {
			case COUNTRY -> List.of(MapDataService.COUNTRIES);
			case STATE -> List.of(MapDataService.STATES);
			case CITY -> List.of(MapDataService.PLACES);
			case RIVER -> List.of(MapDataService.RIVERS);
			case LANDMARK -> List.of();
			case ANY -> ANY_ORDER;
		};
		List<String> names = query.allNames();
		for (String layer : layers) {
			Optional<GeoFeature> found = data.find(layer, names, query.country());
			if (found.isPresent() && query.kind() == PlaceKind.ANY && MapDataService.STATES.equals(layer)) {
				GeoFeature state = found.get();
				Optional<GeoFeature> city = data.find(MapDataService.PLACES, names, query.country())
					.filter(c -> preferCity(state, c));
				if (city.isPresent()) {
					found = city;
				}
			}
			if (found.isPresent()) {
				return found.map(f -> toPlace(query.kind(), f));
			}
		}
		return Optional.empty();
	}

	/**
	 * Delhi and Astana are also tiny first-level regions, and Moscow shares its name with the
	 * region around it; a pin in the country reads better than either region.
	 */
	private static boolean preferCity(GeoFeature state, GeoFeature city) {
		double[] box = state.bbox();
		boolean tiny = Math.max(box[2] - box[0], box[3] - box[1]) < CITY_REGION_SPAN;
		boolean capitalInside = city.rank() >= MapDataService.NATIONAL_CAPITAL_RANK && state.intersects(city.bbox());
		return tiny || capitalInside;
	}

	private static GeoPlace toPlace(PlaceKind requested, GeoFeature f) {
		PlaceKind kind = requested != PlaceKind.ANY ? requested : switch (f.layer()) {
			case MapDataService.COUNTRIES -> PlaceKind.COUNTRY;
			case MapDataService.STATES -> PlaceKind.STATE;
			case MapDataService.RIVERS -> PlaceKind.RIVER;
			default -> PlaceKind.CITY;
		};
		boolean drawable = !MapDataService.PLACES.equals(f.layer());
		return new GeoPlace(kind, f.name(), f.nameHi(), f.lon(), f.lat(), f.bbox(), drawable ? f.layer() : null,
				drawable ? f.id() : null, GeoPlace.NATURAL_EARTH);
	}

}
