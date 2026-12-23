package com.gkvideos.map;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

final class MapFixtures {

	private MapFixtures() {
	}

	static MapDataService loaded() {
		Map<String, Path> files = new LinkedHashMap<>();
		for (String layer : new String[] { MapDataService.COUNTRIES, MapDataService.STATES, MapDataService.RIVERS,
				MapDataService.PLACES }) {
			files.put(layer, resource("map/" + layer + ".geojson"));
		}
		MapDataService data = new MapDataService(() -> files);
		data.load();
		return data;
	}

	static Path resource(String name) {
		try {
			return Path.of(MapFixtures.class.getClassLoader().getResource(name).toURI());
		}
		catch (URISyntaxException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
