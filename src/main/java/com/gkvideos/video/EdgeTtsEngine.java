package com.gkvideos.video;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.springframework.stereotype.Component;

import com.gkvideos.config.GkProperties;

/** Free Microsoft Edge voices through the edge-tts command line tool. */
@Component
class EdgeTtsEngine implements TtsEngine {

	private final GkProperties.Tts props;

	EdgeTtsEngine(GkProperties properties) {
		this.props = properties.tts();
	}

	@Override
	public String name() {
		return "edge";
	}

	@Override
	public boolean available() {
		return true;
	}

	@Override
	public Path synthesize(String text, boolean hindi, Path basePath) {
		String voice = hindi ? props.hindiVoice() : props.englishVoice();
		Path file = basePath.resolveSibling(basePath.getFileName() + ".mp3");
		try {
			Path textFile = file.resolveSibling(file.getFileName() + ".txt");
			Files.writeString(textFile, text, StandardCharsets.UTF_8);
			ProcessRunner.run(List.of(props.command(), "--voice", voice, "--rate=" + props.rate(), "--file",
					textFile.toString(), "--write-media", file.toString()), Duration.ofSeconds(90));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		if (!Files.exists(file)) {
			throw new IllegalStateException("edge-tts did not create " + file);
		}
		return file;
	}

}
