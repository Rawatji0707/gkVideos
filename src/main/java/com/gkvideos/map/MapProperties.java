package com.gkvideos.map;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Settings for the optional map module; nothing in it runs unless {@code gk.map.enabled=true}. */
@ConfigurationProperties("gk.map")
public record MapProperties(
		@DefaultValue("false") boolean enabled,
		@DefaultValue("gk-data") Path dataDir,
		@DefaultValue("true") boolean installOnStartup,
		@DefaultValue("3500") long holdMs,
		@DefaultValue("1500") long revealDelayMs,
		@DefaultValue Nominatim nominatim) {

	public Path absoluteDataDir() {
		return dataDir.toAbsolutePath().normalize();
	}

	/**
	 * OpenStreetMap's free geocoder, used only for places missing from the local data. Its usage
	 * policy requires at most one request per second and a User-Agent that identifies the app.
	 */
	public record Nominatim(
			@DefaultValue("true") boolean enabled,
			@DefaultValue("https://nominatim.openstreetmap.org") String baseUrl,
			@DefaultValue("gkVideos/1.0 (local GK quiz video generator)") String userAgent,
			@DefaultValue("1100") long minIntervalMs) {
	}

}
