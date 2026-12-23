package com.gkvideos.map;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

import com.gkvideos.config.LlmRouter;

/**
 * Wires the map module. With {@code gk.map.enabled=false} (the default) none of these beans exist
 * and videos are made exactly as before.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "gk.map", name = "enabled", havingValue = "true")
public class MapConfig {

	@Bean
	MapDataService mapDataService(MapProperties props) {
		MapDataInstaller installer = new MapDataInstaller(props.absoluteDataDir(), MapDataInstaller.manifest(),
				props.installOnStartup());
		return new MapDataService(installer::ensure);
	}

	@Bean
	GeoLocator mapGeoLocator(MapProperties props, MapDataService data) {
		List<GeoLocator> chain = new ArrayList<>();
		chain.add(new LocalGazetteer(data));
		if (props.nominatim().enabled()) {
			GeoCache cache = new GeoCache(props.absoluteDataDir().resolve("cache").resolve("geocode-cache.json"));
			chain.add(ChainedLocator.cached(new NominatimLocator(props.nominatim()), cache));
		}
		return new ChainedLocator(chain);
	}

	@Bean
	PlaceSource mapPlaceSource(LlmRouter router) {
		return new LlmPlacePicker(router);
	}

	@Bean
	MapSuggester mapSuggester(MapDataService data, PlaceSource places, GeoLocator locator) {
		return new MapSuggester(data, places, locator);
	}

	@Bean
	MapTimelineEnricher mapTimelineEnricher(MapDataService data, GeoLocator locator, MapProperties props) {
		return new MapTimelineEnricher(data, locator, props);
	}

	@Bean
	MapVisualProvider mapVisualProvider(MapDataService data, GeoLocator locator) {
		return new MapVisualProvider(data, locator);
	}

	@Bean
	MapDataLoader mapDataLoader(MapDataService data) {
		return new MapDataLoader(data);
	}

	public static class MapDataLoader {

		private final MapDataService data;

		MapDataLoader(MapDataService data) {
			this.data = data;
		}

		@EventListener(ApplicationReadyEvent.class)
		public void load() {
			data.loadInBackground();
		}

	}

}
