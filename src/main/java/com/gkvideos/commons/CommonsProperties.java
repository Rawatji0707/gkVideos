package com.gkvideos.commons;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings for pictures from Wikimedia Commons. Wikimedia asks API clients to send a User-Agent
 * that identifies the app and how to reach its owner.
 */
@ConfigurationProperties("gk.commons")
public record CommonsProperties(
		@DefaultValue("false") boolean enabled,
		@DefaultValue("https://commons.wikimedia.org/w/api.php") String apiUrl,
		@DefaultValue("https://en.wikipedia.org/w/api.php") String wikipediaApiUrl,
		@DefaultValue("gkVideos/1.0 (local GK quiz video generator; https://github.com/Rawatji0707/gkVideos)") String userAgent,
		@DefaultValue("gk-data/images") Path cacheDir,
		@DefaultValue("800") int thumbWidth,
		@DefaultValue("300") int minWidth,
		@DefaultValue("5000000") long maxBytes,
		@DefaultValue("10") int searchLimit,
		@DefaultValue("true") boolean answerPictures) {

	public Path absoluteCacheDir() {
		return cacheDir.toAbsolutePath().normalize();
	}

}
