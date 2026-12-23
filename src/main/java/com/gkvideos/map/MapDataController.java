package com.gkvideos.map;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Serves simplified GeoJSON from the local Natural Earth data to the player's map overlay. */
@RestController
@RequestMapping("/api/map")
@ConditionalOnProperty(prefix = "gk.map", name = "enabled", havingValue = "true")
public class MapDataController {

	private static final double MIN_TOLERANCE = 0.0005;

	private static final int MAX_CACHED = 2000;

	private final MapDataService data;

	private final Map<String, String> simplified = new ConcurrentHashMap<>();

	public MapDataController(MapDataService data) {
		this.data = data;
	}

	@GetMapping("/status")
	public Map<String, String> status() {
		return Map.of("state", data.state().name(), "layers", data.summary(), "problem", data.problem());
	}

	@GetMapping(value = "/countries", produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<String> countries(@RequestParam String bbox,
			@RequestParam(defaultValue = "0.05") double tolerance) {
		requireReady();
		double[] box = parseBox(bbox);
		double tol = Math.max(MIN_TOLERANCE, tolerance);
		StringBuilder json = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
		boolean first = true;
		for (GeoFeature country : data.countriesIn(box)) {
			String geometry = geometry(MapDataService.COUNTRIES, country.id(), tol);
			if (geometry == null) {
				continue;
			}
			if (!first) {
				json.append(',');
			}
			first = false;
			json.append("{\"type\":\"Feature\",\"id\":\"").append(country.id()).append("\",\"geometry\":")
				.append(geometry).append('}');
		}
		return ResponseEntity.ok(json.append("]}").toString());
	}

	@GetMapping(value = "/features/{layer}/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<String> feature(@PathVariable String layer, @PathVariable String id,
			@RequestParam(defaultValue = "0.01") double tolerance) {
		requireReady();
		String geometry = geometry(layer, id, Math.max(MIN_TOLERANCE, tolerance));
		if (geometry == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown map feature");
		}
		return ResponseEntity.ok("{\"type\":\"Feature\",\"id\":\"" + id.replace("\"", "") + "\",\"geometry\":"
				+ geometry + "}");
	}

	private String geometry(String layer, String id, double tolerance) {
		String key = layer + "/" + id + "@" + String.format(Locale.ROOT, "%.4f", tolerance);
		String cached = simplified.get(key);
		if (cached != null) {
			return cached;
		}
		String result = data.geometry(layer, id).map(g -> GeoJsonSimplifier.simplify(g, tolerance)).orElse(null);
		if (result != null) {
			if (simplified.size() > MAX_CACHED) {
				simplified.clear();
			}
			simplified.put(key, result);
		}
		return result;
	}

	private void requireReady() {
		if (!data.ready()) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Map data is " + data.state());
		}
	}

	static double[] parseBox(String bbox) {
		String[] parts = bbox.split(",");
		if (parts.length != 4) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "bbox must be west,south,east,north");
		}
		double[] box = new double[4];
		try {
			for (int i = 0; i < 4; i++) {
				box[i] = Double.parseDouble(parts[i].strip());
			}
		}
		catch (NumberFormatException ex) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "bbox must contain numbers");
		}
		return box;
	}

}
