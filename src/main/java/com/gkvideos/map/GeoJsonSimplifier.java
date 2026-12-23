package com.gkvideos.map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reduces geometry detail to what a given zoom needs: snaps points to a grid of
 * {@code tolerance} degrees and drops repeated points. Rings that would collapse are kept as is.
 */
final class GeoJsonSimplifier {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private GeoJsonSimplifier() {
	}

	static String simplify(String geometryJson, double tolerance) {
		if (tolerance <= 0) {
			return geometryJson;
		}
		JsonNode geometry = JSON.readTree(geometryJson);
		String type = geometry.path("type").asString("");
		JsonNode coordinates = geometry.path("coordinates");
		double scale = Math.pow(10, Math.max(0, Math.min(6, (int) Math.ceil(-Math.log10(tolerance)))));
		JsonNode simplified = switch (type) {
			case "LineString" -> line(coordinates, tolerance, scale, 2);
			case "MultiLineString" -> lines(coordinates, tolerance, scale, 2);
			case "Polygon" -> lines(coordinates, tolerance, scale, 4);
			case "MultiPolygon" -> {
				ArrayNode polygons = JSON.createArrayNode();
				coordinates.forEach(polygon -> polygons.add(lines(polygon, tolerance, scale, 4)));
				yield polygons;
			}
			default -> coordinates;
		};
		ObjectNode result = JSON.createObjectNode();
		result.put("type", type);
		result.set("coordinates", simplified);
		return JSON.writeValueAsString(result);
	}

	private static ArrayNode lines(JsonNode lines, double tolerance, double scale, int minPoints) {
		ArrayNode result = JSON.createArrayNode();
		lines.forEach(line -> result.add(line(line, tolerance, scale, minPoints)));
		return result;
	}

	private static JsonNode line(JsonNode points, double tolerance, double scale, int minPoints) {
		ArrayNode result = JSON.createArrayNode();
		double lastX = Double.NaN;
		double lastY = Double.NaN;
		for (JsonNode point : points) {
			double x = Math.round(Math.round(point.get(0).asDouble() / tolerance) * tolerance * scale) / scale;
			double y = Math.round(Math.round(point.get(1).asDouble() / tolerance) * tolerance * scale) / scale;
			if (x != lastX || y != lastY) {
				result.add(JSON.createArrayNode().add(x).add(y));
				lastX = x;
				lastY = y;
			}
		}
		if (minPoints == 4 && result.size() > 0) {
			JsonNode first = result.get(0);
			JsonNode last = result.get(result.size() - 1);
			if (!first.equals(last)) {
				result.add(first.deepCopy());
			}
		}
		return result.size() >= minPoints ? result : points;
	}

}
