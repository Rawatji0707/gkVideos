package com.gkvideos.map;

import java.util.List;

/**
 * One searchable map feature without its geometry. {@code bbox} is west, south, east, north;
 * {@code rank} orders equally named places (population for cities, size otherwise).
 */
public record GeoFeature(String layer, String id, String name, String nameHi, List<String> names,
		String countryA3, double[] bbox, double lon, double lat, double rank) {

	public boolean intersects(double[] other) {
		return bbox[0] <= other[2] && bbox[2] >= other[0] && bbox[1] <= other[3] && bbox[3] >= other[1];
	}

	public double area() {
		return Math.max(0, bbox[2] - bbox[0]) * Math.max(0, bbox[3] - bbox[1]);
	}

}
