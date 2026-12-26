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
	public String label() {
		return "TTS (Edge voices, free)";
	}

	@Override
	public boolean available() {
		return true;
	}

	@Override
	public Path synthesize(String text, boolean hindi, Path basePath) {
		return synthesize(text, hindi, null, basePath);
	}

	/** British and Indian, each female and male; the first one is the default. */
	@Override
	public List<VoiceOption> voiceOptions() {
		return List.of(new VoiceOption(VoiceType.BRITISH, VoiceType.FEMALE, "British female"),
				new VoiceOption(VoiceType.BRITISH, VoiceType.MALE, "British male"),
				new VoiceOption(VoiceType.INDIAN, VoiceType.FEMALE, "Indian female"),
				new VoiceOption(VoiceType.INDIAN, VoiceType.MALE, "Indian male"));
	}

	/** The Edge voice name for a language and the picked type. */
	String voiceFor(boolean hindi, VoiceType type) {
		boolean male = type != null && type.male();
		boolean british = type != null && type.british();
		return hindi ? (male ? props.hindiMaleVoice() : props.hindiVoice())
				: british ? (male ? props.britishMaleVoice() : props.britishVoice())
				: (male ? props.englishMaleVoice() : props.englishVoice());
	}

	/**
	 * Without a pick the configured Indian female voice is used, as before. The accent only matters for English;
	 * Hindi has one voice per gender.
	 */
	@Override
	public Path synthesize(String text, boolean hindi, VoiceType type, Path basePath) {
		String voice = voiceFor(hindi, type);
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
