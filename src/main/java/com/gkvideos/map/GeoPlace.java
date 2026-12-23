package com.gkvideos.map;

/**
 * A located place. {@code bbox} is west, south, east, north. {@code layer} and {@code featureId}
 * point at a drawable shape (state, country or river) and are null for plain points.
 */
public record GeoPlace(PlaceKind kind, String name, String nameHi, double lon, double lat, double[] bbox,
		String layer, String featureId, String source) {

	public static final String NATURAL_EARTH = "natural-earth";

	public static final String OPENSTREETMAP = "openstreetmap";

}
