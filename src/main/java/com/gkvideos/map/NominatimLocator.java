package com.gkvideos.map;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Online fallback through OpenStreetMap's Nominatim. Follows its usage policy: one request per
 * second at most, an identifying User-Agent, and every answer cached by {@link GeoCache}.
 */
public class NominatimLocator implements GeoLocator {

	private static final Logger log = LoggerFactory.getLogger(NominatimLocator.class);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final MapProperties.Nominatim props;

	private final RestClient client;

	private long lastCall;

	public NominatimLocator(MapProperties.Nominatim props) {
		this.props = props;
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(Duration.ofSeconds(10));
		factory.setReadTimeout(Duration.ofSeconds(15));
		this.client = RestClient.builder()
			.baseUrl(props.baseUrl())
			.requestFactory(factory)
			.defaultHeader("User-Agent", props.userAgent())
			.defaultHeader("Accept-Language", "en")
			.build();
	}

	@Override
	public Optional<GeoPlace> locate(PlaceQuery query) {
		String q = query.country() == null || query.country().isBlank() ? query.name()
				: query.name() + ", " + query.country();
		String uri = "/search?format=jsonv2&limit=1&q=" + URLEncoder.encode(q, StandardCharsets.UTF_8);
		throttle();
		log.info("Nominatim lookup: {}", q);
		String body = client.get().uri(uri).retrieve().body(String.class);
		JsonNode results = JSON.readTree(body == null ? "[]" : body);
		if (!results.isArray() || results.isEmpty()) {
			return Optional.empty();
		}
		JsonNode hit = results.get(0);
		double lat = hit.path("lat").asDouble();
		double lon = hit.path("lon").asDouble();
		JsonNode box = hit.path("boundingbox");
		double[] bbox = box.isArray() && box.size() == 4
				? new double[] { box.get(2).asDouble(), box.get(0).asDouble(), box.get(3).asDouble(), box.get(1).asDouble() }
				: new double[] { lon, lat, lon, lat };
		String name = hit.path("name").asString(query.name());
		return Optional.of(new GeoPlace(query.kind(), name.isBlank() ? query.name() : name, "", lon, lat, bbox, null,
				null, GeoPlace.OPENSTREETMAP));
	}

	private synchronized void throttle() {
		long wait = lastCall + props.minIntervalMs() - System.currentTimeMillis();
		if (wait > 0) {
			try {
				Thread.sleep(wait);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}
		lastCall = System.currentTimeMillis();
	}

}
