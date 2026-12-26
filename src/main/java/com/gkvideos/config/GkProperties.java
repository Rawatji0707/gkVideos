package com.gkvideos.config;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("gk")
public record GkProperties(
		@DefaultValue("gk-output") Path outputDir,
		@DefaultValue("http://localhost:8080") String publicBaseUrl,
		@DefaultValue Tavily tavily,
		@DefaultValue Wikipedia wikipedia,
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
			@DefaultValue("10000") int maxSourceChars,
			@DefaultValue("advanced") String searchDepth) {

		public boolean enabled() {
			return apiKey != null && !apiKey.isBlank();
		}
	}

	public record Wikipedia(
			@DefaultValue("true") boolean enabled,
			@DefaultValue("https://en.wikipedia.org/w/api.php") String apiUrl,
			@DefaultValue(DEFAULT_USER_AGENT) String userAgent,
			@DefaultValue("3") int concurrency,
			@DefaultValue("600") int maxExcerptChars) {

		public static final String DEFAULT_USER_AGENT = "gkVideos/1.0 (local GK quiz video generator; https://github.com/Rawatji0707/gkVideos)";
	}

	public record Tts(
			@DefaultValue("edge-tts") String command,
			@DefaultValue("en-IN-NeerjaNeural") String englishVoice,
			@DefaultValue("hi-IN-SwaraNeural") String hindiVoice,
			@DefaultValue("en-IN-PrabhatNeural") String englishMaleVoice,
			@DefaultValue("hi-IN-MadhurNeural") String hindiMaleVoice,
			@DefaultValue("en-GB-SoniaNeural") String britishVoice,
			@DefaultValue("en-GB-RyanNeural") String britishMaleVoice,
			@DefaultValue("+0%") String rate,
			@DefaultValue("sarvam,edge") String routes,
			@DefaultValue Sarvam sarvam) {

		/** Edge-only settings, for tests that must not call a paid or keyed API. */
		public static Tts edgeOnly() {
			return new Tts("edge-tts", "en-IN-NeerjaNeural", "hi-IN-SwaraNeural", "en-IN-PrabhatNeural",
					"hi-IN-MadhurNeural", "en-GB-SoniaNeural", "en-GB-RyanNeural", "+0%", "edge",
					new Sarvam("", "https://api.sarvam.ai", "bulbul:v3", "aditya", "shubh", "priya", "ritu", 1.0, 0.6,
							24000));
		}

		/** Engine names in the order they are tried, for example "sarvam,edge". */
		public java.util.List<String> routeList() {
			return java.util.Arrays.stream(routes.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
		}

		public record Sarvam(
				@DefaultValue("") String apiKey,
				@DefaultValue("https://api.sarvam.ai") String baseUrl,
				@DefaultValue("bulbul:v3") String model,
				@DefaultValue("aditya") String englishSpeaker,
				@DefaultValue("shubh") String hindiSpeaker,
				@DefaultValue("priya") String englishFemaleSpeaker,
				@DefaultValue("ritu") String hindiFemaleSpeaker,
				@DefaultValue("1.0") double pace,
				@DefaultValue("0.6") double temperature,
				@DefaultValue("24000") int sampleRate) {

			public boolean enabled() {
				return apiKey != null && !apiKey.isBlank();
			}
		}
	}

	public record Media(
			@DefaultValue("ffmpeg") String ffmpeg,
			@DefaultValue("ffprobe") String ffprobe) {
	}

	public record Render(
			@DefaultValue("playwright") String mcpConnection,
			@DefaultValue("720") int width,
			@DefaultValue("1280") int height,
			@DefaultValue("3") int countdownSeconds,
			@DefaultValue("true") boolean useAgent) {
	}

}
