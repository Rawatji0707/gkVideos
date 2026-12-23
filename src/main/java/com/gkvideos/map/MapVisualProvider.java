package com.gkvideos.map;

import java.util.List;
import java.util.Optional;

import com.gkvideos.video.Visual;
import com.gkvideos.visual.LicencePolicy;
import com.gkvideos.visual.VisualProvider;
import com.gkvideos.visual.VisualRequest;

/**
 * Question pictures drawn from the local map data. Identify pictures show the place with its
 * neighbours and no name; context pictures carry the name because it is already in the question.
 */
public class MapVisualProvider implements VisualProvider {

	private static final double IDENTIFY_PADDING = 1.5;

	private static final double CONTEXT_PADDING = 0.4;

	private final MapDataService data;

	private final GeoLocator locator;

	public MapVisualProvider(MapDataService data, GeoLocator locator) {
		this.data = data;
		this.locator = locator;
	}

	@Override
	public String id() {
		return "map";
	}

	@Override
	public String capability() {
		return "draws a map that highlights a country or a state/province, traces a river, or pins a city."
				+ " Set kind to country, state, river or city and give the country.";
	}

	@Override
	public Optional<Visual> resolve(VisualRequest request) {
		if (!data.ready()) {
			return Optional.empty();
		}
		PlaceKind kind = Optional.ofNullable(PlaceKind.parse(request.kind())).orElse(PlaceKind.ANY);
		if (kind == PlaceKind.LANDMARK) {
			return Optional.empty();
		}
		PlaceQuery query = new PlaceQuery(kind, request.subject(), List.of(), request.country());
		Optional<GeoPlace> place = kind == PlaceKind.ANY ? new LocalGazetteer(data).locate(query)
				: locator.locate(query);
		return place.map(p -> {
			GeoFeature country = MapTimelineEnricher.countryFor(data, p, request.country());
			String label = MapTimelineEnricher.label(p, request.subject(), request.hindi());
			boolean labelled = !request.identify();
			MapScene scene = MapScene.of(p, label, country, 0, labelled ? CONTEXT_PADDING : IDENTIFY_PADDING,
					labelled);
			// The picture is drawn here from public-domain Natural Earth shapes; OpenStreetMap only adds a position.
			return new Visual("map", scene, LicencePolicy.PUBLIC_DOMAIN, scene.attribution());
		});
	}

}
