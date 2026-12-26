package com.gkvideos.video;

import java.nio.file.Path;
import java.util.List;

/** One text-to-speech provider; TtsService tries the configured engines in order. */
interface TtsEngine {

	/** The name used in gk.tts.routes. */
	String name();

	/** The name shown in the voice choice on the review page. */
	default String label() {
		return name();
	}

	/** Why the engine cannot be chosen, shown beside it when {@link #available()} is false. */
	default String unavailableReason() {
		return "not configured";
	}

	/** False when the engine is not configured, for example a missing API key. */
	boolean available();

	/** The radio buttons shown under the engine on the review page, the first being the default. */
	default List<VoiceOption> voiceOptions() {
		return List.of(new VoiceOption(null, VoiceType.FEMALE, "Female"), new VoiceOption(null, VoiceType.MALE, "Male"));
	}

	/**
	 * Speaks the text into a file next to {@code basePath} (which has no extension) and returns that file. The
	 * engine picks the audio format; ffmpeg and ffprobe read any of them.
	 */
	Path synthesize(String text, boolean hindi, Path basePath);

	/**
	 * As above in the voice the user picked; null keeps the engine's own default voice. Parts of the type an
	 * engine has no voices for are ignored.
	 */
	default Path synthesize(String text, boolean hindi, VoiceType type, Path basePath) {
		return synthesize(text, hindi, basePath);
	}

}
