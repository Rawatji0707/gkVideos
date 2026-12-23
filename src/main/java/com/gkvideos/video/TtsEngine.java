package com.gkvideos.video;

import java.nio.file.Path;

/** One text-to-speech provider; TtsService tries the configured engines in order. */
interface TtsEngine {

	/** The name used in gk.tts.routes. */
	String name();

	/** False when the engine is not configured, for example a missing API key. */
	boolean available();

	/**
	 * Speaks the text into a file next to {@code basePath} (which has no extension) and returns that file. The
	 * engine picks the audio format; ffmpeg and ffprobe read any of them.
	 */
	Path synthesize(String text, boolean hindi, Path basePath);

}
