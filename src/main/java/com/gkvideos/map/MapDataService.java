package com.gkvideos.map;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Holds the Natural Earth layers in memory: a name index for lookups and the geometries
 * (as compact JSON text) for drawing. Loads in the background so startup is not delayed.
 */
public class MapDataService {

	private static final Logger log = LoggerFactory.getLogger(MapDataService.class);

	public static final String COUNTRIES = "countries";

	public static final String STATES = "states";

	public static final String RIVERS = "rivers";

	public static final String PLACES = "places";

	/** A city's rank starts here when it is a national capital. */
	static final double NATIONAL_CAPITAL_RANK = 1e9;

	private static final JsonMapper JSON = JsonMapper.builder()
		.disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	private final Supplier<Map<String, Path>> files;

	private final Map<String, List<GeoFeature>> layers = new HashMap<>();

	private final Map<String, List<GeoFeature>> nameIndex = new HashMap<>();

	private final Map<String, String> geometries = new HashMap<>();

	private volatile State state = State.NOT_STARTED;

	private volatile String problem = "";

	public MapDataService(Supplier<Map<String, Path>> files) {
		this.files = files;
	}

	public enum State {

		NOT_STARTED, LOADING, READY, UNAVAILABLE

	}

	public State state() {
		return state;
	}

	public boolean ready() {
		return state == State.READY;
	}

	public String problem() {
		return problem;
	}

	public void loadInBackground() {
		Thread thread = new Thread(this::load, "map-data");
		thread.setDaemon(true);
		thread.start();
	}

	public synchronized void load() {
		if (state == State.READY || state == State.LOADING) {
			return;
		}
		state = State.LOADING;
		long start = System.currentTimeMillis();
		try {
			Map<String, Path> available = files.get();
			if (!available.containsKey(COUNTRIES)) {
				throw new IllegalStateException("the countries dataset is not available");
			}
			readFeatures(available.get(COUNTRIES), this::addCountry);
			if (available.containsKey(STATES)) {
				readFeatures(available.get(STATES), this::addState);
			}
			if (available.containsKey(RIVERS)) {
				Map<String, RiverParts> rivers = new LinkedHashMap<>();
				readFeatures(available.get(RIVERS), feature -> collectRiver(feature, rivers));
				rivers.values().forEach(this::addRiver);
			}
			if (available.containsKey(PLACES)) {
				readFeatures(available.get(PLACES), this::addPlace);
			}
			state = State.READY;
			log.info("Map data ready in {} ms: {}", System.currentTimeMillis() - start, summary());
		}
		catch (RuntimeException ex) {
			problem = ex.getMessage();
			state = State.UNAVAILABLE;
			log.warn("Map data is unavailable, videos are made without maps: {}", ex.getMessage());
		}
	}

	public String summary() {
		StringBuilder text = new StringBuilder();
		layers.forEach((layer, features) -> text.append(layer).append('=').append(features.size()).append(' '));
		return text.toString().strip();
	}

	/** Finds the best feature in a layer for any of the names, preferring the hinted country. */
	public Optional<GeoFeature> find(String layer, List<String> names, String countryHint) {
		Set<GeoFeature> candidates = new LinkedHashSet<>();
		for (String name : names) {
			String key = GeoNames.normalize(name);
			if (!key.isEmpty()) {
				candidates.addAll(nameIndex.getOrDefault(layer + "|" + key, List.of()));
			}
		}
		if (candidates.isEmpty()) {
			return Optional.empty();
		}
		Optional<GeoFeature> country = blank(countryHint) ? Optional.empty() : country(countryHint);
		Comparator<GeoFeature> order = Comparator.comparing((GeoFeature f) -> !inCountry(f, country))
			.thenComparing(Comparator.comparingDouble(GeoFeature::rank).reversed());
		return candidates.stream().sorted(order).findFirst();
	}

	public Optional<GeoFeature> country(String name) {
		Optional<GeoFeature> byName = find0(COUNTRIES, name);
		if (byName.isPresent()) {
			return byName;
		}
		return layers.getOrDefault(COUNTRIES, List.of()).stream()
			.filter(f -> f.id().equalsIgnoreCase(name.strip()))
			.findFirst();
	}

	private Optional<GeoFeature> find0(String layer, String name) {
		return nameIndex.getOrDefault(layer + "|" + GeoNames.normalize(name), List.of()).stream()
			.max(Comparator.comparingDouble(GeoFeature::rank));
	}

	private static boolean inCountry(GeoFeature feature, Optional<GeoFeature> country) {
		if (country.isEmpty()) {
			return false;
		}
		if (feature.countryA3() != null) {
			return feature.countryA3().equalsIgnoreCase(country.get().id());
		}
		return feature.intersects(country.get().bbox());
	}

	/** The country whose outline contains the point. */
	public Optional<GeoFeature> countryAt(double lon, double lat) {
		double[] point = { lon, lat, lon, lat };
		return layers.getOrDefault(COUNTRIES, List.of()).stream()
			.filter(f -> f.intersects(point))
			.sorted(Comparator.comparingDouble(GeoFeature::area))
			.filter(f -> geometry(COUNTRIES, f.id()).map(g -> contains(JSON.readTree(g), lon, lat)).orElse(false))
			.findFirst();
	}

	/** Even-odd test over every ring, so holes and islands are handled. */
	static boolean contains(JsonNode geometry, double lon, double lat) {
		JsonNode coordinates = geometry.path("coordinates");
		return switch (geometry.path("type").asString("")) {
			case "Polygon" -> polygonContains(coordinates, lon, lat);
			case "MultiPolygon" -> {
				for (JsonNode polygon : coordinates) {
					if (polygonContains(polygon, lon, lat)) {
						yield true;
					}
				}
				yield false;
			}
			default -> false;
		};
	}

	private static boolean polygonContains(JsonNode rings, double lon, double lat) {
		boolean inside = false;
		for (JsonNode ring : rings) {
			for (int i = 0, j = ring.size() - 1; i < ring.size(); j = i++) {
				double xi = ring.get(i).get(0).asDouble();
				double yi = ring.get(i).get(1).asDouble();
				double xj = ring.get(j).get(0).asDouble();
				double yj = ring.get(j).get(1).asDouble();
				if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) {
					inside = !inside;
				}
			}
		}
		return inside;
	}

	public List<GeoFeature> countriesIn(double[] bbox) {
		return layers.getOrDefault(COUNTRIES, List.of()).stream().filter(f -> f.intersects(bbox)).toList();
	}

	public Optional<String> geometry(String layer, String id) {
		return Optional.ofNullable(geometries.get(layer + "/" + id));
	}

	private void addCountry(JsonNode feature) {
		JsonNode p = feature.path("properties");
		String id = text(p, "ADM0_A3");
		if (blank(id)) {
			return;
		}
		List<String> names = names(p, "NAME", "NAME_EN", "NAME_LONG", "ADMIN", "FORMAL_EN", "NAME_SORT", "NAME_ALT",
				"NAME_HI");
		double[] bbox = bbox(feature);
		add(new GeoFeature(COUNTRIES, id, firstNonBlank(text(p, "NAME_EN"), text(p, "NAME")), text(p, "NAME_HI"), names,
				id, bbox, label(p, "LABEL_X", (bbox[0] + bbox[2]) / 2), label(p, "LABEL_Y", (bbox[1] + bbox[3]) / 2),
				p.path("POP_EST").asDouble(0)), feature.path("geometry"));
	}

	private void addState(JsonNode feature) {
		JsonNode p = feature.path("properties");
		String id = text(p, "adm1_code");
		if (blank(id)) {
			return;
		}
		List<String> names = names(p, "name", "name_en", "woe_name", "gns_name", "name_hi");
		for (String alt : text(p, "name_alt").split("\\|")) {
			if (!alt.isBlank()) {
				names.add(alt);
			}
		}
		double[] bbox = bbox(feature);
		add(new GeoFeature(STATES, id, firstNonBlank(text(p, "name_en"), text(p, "name")), text(p, "name_hi"), names,
				text(p, "adm0_a3"), bbox, label(p, "longitude", (bbox[0] + bbox[2]) / 2),
				label(p, "latitude", (bbox[1] + bbox[3]) / 2), (bbox[2] - bbox[0]) * (bbox[3] - bbox[1])),
				feature.path("geometry"));
	}

	private void collectRiver(JsonNode feature, Map<String, RiverParts> rivers) {
		JsonNode p = feature.path("properties");
		String name = firstNonBlank(text(p, "name_en"), text(p, "name"));
		if (blank(name) || !"River".equalsIgnoreCase(text(p, "featurecla"))) {
			return;
		}
		String key = GeoNames.normalize(name) + "#" + p.path("rivernum").asInt(-1);
		RiverParts parts = rivers.computeIfAbsent(key, k -> new RiverParts(key, name, new LinkedHashSet<>(),
				JSON.createArrayNode(), new double[] { 180, 90, -180, -90 }));
		parts.names().addAll(names(p, "name", "name_en", "name_alt"));
		JsonNode geometry = feature.path("geometry");
		JsonNode coordinates = geometry.path("coordinates");
		if ("LineString".equals(geometry.path("type").asString(""))) {
			parts.lines().add(coordinates);
		}
		else if ("MultiLineString".equals(geometry.path("type").asString(""))) {
			coordinates.forEach(parts.lines()::add);
		}
		double[] b = bbox(feature);
		parts.bbox()[0] = Math.min(parts.bbox()[0], b[0]);
		parts.bbox()[1] = Math.min(parts.bbox()[1], b[1]);
		parts.bbox()[2] = Math.max(parts.bbox()[2], b[2]);
		parts.bbox()[3] = Math.max(parts.bbox()[3], b[3]);
	}

	private void addRiver(RiverParts parts) {
		ObjectNode geometry = JSON.createObjectNode();
		geometry.put("type", "MultiLineString");
		geometry.set("coordinates", parts.lines());
		double[] b = parts.bbox();
		String id = parts.key().replace(' ', '-').replace('#', '_');
		add(new GeoFeature(RIVERS, id, parts.name(), "", new ArrayList<>(parts.names()), null, b, (b[0] + b[2]) / 2,
				(b[1] + b[3]) / 2, (b[2] - b[0]) * (b[3] - b[1])), geometry);
	}

	private void addPlace(JsonNode feature) {
		JsonNode p = feature.path("properties");
		String id = p.path("ne_id").asString("");
		if (blank(id)) {
			return;
		}
		double lon = p.path("longitude").asDouble();
		double lat = p.path("latitude").asDouble();
		String type = text(p, "featurecla");
		double capitalBonus = type.startsWith("Admin-0 capital") ? NATIONAL_CAPITAL_RANK
				: type.startsWith("Admin-1 capital") ? 1e7 : 0;
		add(new GeoFeature(PLACES, id, text(p, "name"), "", names(p, "name", "nameascii", "namealt", "namepar"),
				text(p, "adm0_a3"), new double[] { lon, lat, lon, lat }, lon, lat,
				p.path("pop_max").asDouble(0) + capitalBonus), null);
	}

	private void add(GeoFeature feature, JsonNode geometry) {
		layers.computeIfAbsent(feature.layer(), k -> new ArrayList<>()).add(feature);
		for (String name : feature.names()) {
			String key = GeoNames.normalize(name);
			if (!key.isEmpty()) {
				List<GeoFeature> list = nameIndex.computeIfAbsent(feature.layer() + "|" + key, k -> new ArrayList<>());
				if (!list.contains(feature)) {
					list.add(feature);
				}
			}
		}
		if (geometry != null && !geometry.isMissingNode() && !geometry.isNull()) {
			geometries.put(feature.layer() + "/" + feature.id(), JSON.writeValueAsString(geometry));
		}
	}

	/** Streams the "features" array so large files are never held as one tree. */
	static void readFeatures(Path file, Consumer<JsonNode> consumer) {
		try (InputStream in = Files.newInputStream(file); JsonParser parser = JSON.createParser(in)) {
			JsonToken token;
			while ((token = parser.nextToken()) != null) {
				if (token == JsonToken.PROPERTY_NAME && "features".equals(parser.currentName())) {
					if (parser.nextToken() != JsonToken.START_ARRAY) {
						throw new IllegalStateException("features is not an array in " + file);
					}
					while (parser.nextToken() == JsonToken.START_OBJECT) {
						consumer.accept(JSON.readTree(parser));
					}
					return;
				}
			}
			throw new IllegalStateException("no features found in " + file);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static double[] bbox(JsonNode feature) {
		JsonNode b = feature.path("bbox");
		if (b.isArray() && b.size() == 4) {
			return new double[] { b.get(0).asDouble(), b.get(1).asDouble(), b.get(2).asDouble(), b.get(3).asDouble() };
		}
		double[] box = { 180, 90, -180, -90 };
		extend(box, feature.path("geometry").path("coordinates"));
		return box;
	}

	private static void extend(double[] box, JsonNode node) {
		if (node.isArray() && node.size() >= 2 && node.get(0).isNumber()) {
			double x = node.get(0).asDouble();
			double y = node.get(1).asDouble();
			box[0] = Math.min(box[0], x);
			box[1] = Math.min(box[1], y);
			box[2] = Math.max(box[2], x);
			box[3] = Math.max(box[3], y);
		}
		else if (node.isArray()) {
			node.forEach(child -> extend(box, child));
		}
	}

	private static List<String> names(JsonNode properties, String... fields) {
		List<String> names = new ArrayList<>();
		for (String field : fields) {
			String value = text(properties, field);
			if (!blank(value)) {
				names.add(value);
			}
		}
		return names;
	}

	private static double label(JsonNode properties, String field, double fallback) {
		JsonNode value = properties.path(field);
		return value.isNumber() ? value.asDouble() : fallback;
	}

	private static String text(JsonNode properties, String field) {
		JsonNode value = properties.path(field);
		return value.isNull() || value.isMissingNode() ? "" : value.asString("");
	}

	private static String firstNonBlank(String first, String second) {
		return blank(first) ? second : first;
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank();
	}

	private record RiverParts(String key, String name, Set<String> names, ArrayNode lines, double[] bbox) {
	}

}
