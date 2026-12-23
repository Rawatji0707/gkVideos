package com.gkvideos.map;

import java.util.Locale;

/**
 * Everything the player's map overlay needs for one map. Boxes are west, south, east, north.
 * {@code view} is what the map zooms to; {@code countriesUrl} and {@code featureUrl} return GeoJSON.
 * {@code labelled} is false for question pictures, where the name would give the answer away.
 */
public record MapScene(String type, String label, double lon, double lat, double[] view, String countriesUrl,
		String featureUrl, String focusCountry, long delayMs, String attribution, boolean labelled) {

	public static final String REGION = "region";

	public static final String LINE = "line";

	public static final String MARKER = "marker";

	private static final double MIN_SPAN = 4;

	private static final double MARKER_SPAN = 10;

	static MapScene of(GeoPlace place, String label, GeoFeature country, long delayMs) {
		return of(place, label, country, delayMs, 0.15, true);
	}

	/** {@code padding} is how much room to leave around the place, as a fraction of its size. */
	static MapScene of(GeoPlace place, String label, GeoFeature country, long delayMs, double padding,
			boolean labelled) {
		String type = place.layer() == null ? MARKER : MapDataService.RIVERS.equals(place.layer()) ? LINE : REGION;
		double[] view = MARKER.equals(type) ? markerView(place, country) : pad(place.bbox(), padding, MIN_SPAN);
		double[] context = pad(view, 0.6, 0);
		String tolerance = tolerance(view);
		String countriesUrl = "/api/map/countries?bbox=" + join(context) + "&tolerance=" + tolerance;
		String featureUrl = place.layer() == null ? null
				: "/api/map/features/" + place.layer() + "/" + place.featureId() + "?tolerance=" + tolerance;
		String attribution = GeoPlace.OPENSTREETMAP.equals(place.source())
				? "Map: Natural Earth · Location: © OpenStreetMap contributors" : "Map: Natural Earth";
		return new MapScene(type, labelled ? label : "", place.lon(), place.lat(), view, countriesUrl, featureUrl,
				country == null ? null : country.id(), delayMs, attribution, labelled);
	}

	/** A city is shown inside its country when the country is small enough to still see the dot. */
	private static double[] markerView(GeoPlace place, GeoFeature country) {
		if (country != null && country.intersects(new double[] { place.lon(), place.lat(), place.lon(), place.lat() })
				&& span(country.bbox()) <= 45) {
			return pad(country.bbox(), 0.1, MIN_SPAN);
		}
		double half = MARKER_SPAN / 2;
		return new double[] { place.lon() - half, place.lat() - half, place.lon() + half, place.lat() + half };
	}

	static double[] pad(double[] box, double fraction, double minSpan) {
		double width = Math.max(box[2] - box[0], minSpan);
		double height = Math.max(box[3] - box[1], minSpan);
		double cx = (box[0] + box[2]) / 2;
		double cy = (box[1] + box[3]) / 2;
		double w = width * (1 + fraction) / 2;
		double h = height * (1 + fraction) / 2;
		return new double[] { Math.max(-180, cx - w), Math.max(-85, cy - h), Math.min(180, cx + w), Math.min(85, cy + h) };
	}

	private static double span(double[] box) {
		return Math.max(box[2] - box[0], box[3] - box[1]);
	}

	/** About one grid step per two screen pixels on a 600-pixel map. */
	static String tolerance(double[] view) {
		double step = span(view) / 300;
		return String.format(Locale.ROOT, "%.4f", Math.max(0.0005, Math.min(0.2, step)));
	}

	private static String join(double[] box) {
		return String.format(Locale.ROOT, "%.3f,%.3f,%.3f,%.3f", box[0], box[1], box[2], box[3]);
	}

}
