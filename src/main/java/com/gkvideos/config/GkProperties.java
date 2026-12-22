package com.gkvideos.config;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("gk")
public record GkProperties(
		@DefaultValue("gk-output") Path outputDir,
		@DefaultValue("http://localhost:8080") String publicBaseUrl,
		@DefaultValue Tavily tavily,
		@DefaultValue Tts tts,
		@DefaultValue Media media,
		@DefaultValue Render render) {

	public Path absoluteOutputDir() {
		return outputDir.toAbsolutePath().normalize();
	}

	public record Tavily(
			@DefaultValue("") String apiKey,
			@DefaultValue("https://api.tavily.com") String baseUrl,
			@DefaultValue("5") int maxResults,
			@DefaultValue("1000") int maxSnippetChars,
			@DefaultValue("6000") int maxSourceChars) {

		public boolean enabled() {
			return apiKey != null && !apiKey.isBlank();
		}
	}

	public record Tts(
			@DefaultValue("edge-tts") String command,
			@DefaultValue("en-IN-NeerjaNeural") String englishVoice,
			@DefaultValue("hi-IN-SwaraNeural") String hindiVoice,
			@DefaultValue("+0%") String rate) {
	}

	public record Media(
			@DefaultValue("ffmpeg") String ffmpeg,
			@DefaultValue("ffprobe") String ffprobe) {
	}

	public record Render(
			@DefaultValue("playwright") String mcpConnection,
			@DefaultValue("720") int width,
			@DefaultValue("1280") int height,
			@DefaultValue("5") int countdownSeconds,
			@DefaultValue("true") boolean useAgent) {
	}

}
