package com.gkvideos.video;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import com.gkvideos.config.GkProperties;

/** Sarvam AI Bulbul voices, good for Hindi, Indian English and Indian names. Needs SARVAM_API_KEY. */
@Component
class SarvamTtsEngine implements TtsEngine {

	private static final Logger log = LoggerFactory.getLogger(SarvamTtsEngine.class);

	/** The API accepts 1 to 2500 characters per request. */
	static final int MAX_CHARS = 2500;

	private static final int ATTEMPTS = 3;

	private final GkProperties.Tts.Sarvam props;

	private final RestClient client;

	SarvamTtsEngine(GkProperties properties) {
		this.props = properties.tts().sarvam();
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(Duration.ofSeconds(10));
		factory.setReadTimeout(Duration.ofSeconds(60));
		this.client = RestClient.builder().requestFactory(factory).baseUrl(props.baseUrl()).build();
	}

	@Override
	public String name() {
		return "sarvam";
	}

	@Override
	public String label() {
		return "Sarvam AI (Bulbul, best for Hindi and Indian names)";
	}

	@Override
	public String unavailableReason() {
		return "set SARVAM_API_KEY";
	}

	@Override
	public boolean available() {
		return props.enabled();
	}

	@Override
	public Path synthesize(String text, boolean hindi, Path basePath) {
		return synthesize(text, hindi, null, basePath);
	}

	/** Without a pick the configured speakers (male by default) are used, as before. */
	@Override
	public Path synthesize(String text, boolean hindi, VoiceType type, Path basePath) {
		String clean = text.strip();
		if (clean.isEmpty() || clean.length() > MAX_CHARS) {
			throw new IllegalArgumentException("Sarvam needs 1 to " + MAX_CHARS + " characters, got " + clean.length());
		}
		Path file = basePath.resolveSibling(basePath.getFileName() + ".wav");
		byte[] wav = Base64.getDecoder().decode(requestAudio(clean, hindi, speaker(hindi, type)));
		try {
			Files.write(file, wav);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return file;
	}

	/** The picked voice type's speaker; no pick means the configured default speakers. */
	private String speaker(boolean hindi, VoiceType type) {
		if (type != null && type.female()) {
			return hindi ? props.hindiFemaleSpeaker() : props.englishFemaleSpeaker();
		}
		return hindi ? props.hindiSpeaker() : props.englishSpeaker();
	}

	private String requestAudio(String text, boolean hindi, String speaker) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("text", text);
		body.put("target_language_code", hindi ? "hi-IN" : "en-IN");
		body.put("speaker", speaker);
		body.put("model", props.model());
		body.put("pace", props.pace());
		body.put("temperature", props.temperature());
		body.put("speech_sample_rate", props.sampleRate());
		body.put("enable_preprocessing", true);
		RuntimeException last = null;
		for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
			try {
				SarvamResponse response = client.post()
					.uri("/text-to-speech")
					.header("api-subscription-key", props.apiKey())
					.contentType(MediaType.APPLICATION_JSON)
					.body(body)
					.retrieve()
					.body(SarvamResponse.class);
				if (response == null || response.audios() == null || response.audios().isEmpty()) {
					throw new IllegalStateException("Sarvam returned no audio");
				}
				return response.audios().get(0);
			}
			catch (HttpStatusCodeException ex) {
				last = new IllegalStateException("Sarvam " + ex.getStatusCode() + ": " + ex.getResponseBodyAsString(), ex);
				// 429 and 5xx are worth another try; 400, 402 and 403 are not.
				if (!ex.getStatusCode().is5xxServerError() && ex.getStatusCode().value() != 429) {
					throw (RuntimeException) last;
				}
			}
			catch (RuntimeException ex) {
				last = ex;
			}
			log.warn("Sarvam attempt {}/{} failed: {}", attempt, ATTEMPTS, last.getMessage());
			if (attempt < ATTEMPTS) {
				try {
					Thread.sleep(1000L * attempt);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException("Interrupted while waiting to retry Sarvam", ex);
				}
			}
		}
		throw last;
	}

	record SarvamResponse(List<String> audios) {
	}

}
