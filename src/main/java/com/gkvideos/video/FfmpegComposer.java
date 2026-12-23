package com.gkvideos.video;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.gkvideos.config.GkProperties;

/** Builds the narration track and joins it with the browser recording into an MP4. */
@Service
public class FfmpegComposer {

	private static final Logger log = LoggerFactory.getLogger(FfmpegComposer.class);

	private static final Pattern BLACK = Pattern.compile("black_start:([0-9.]+) black_end:([0-9.]+)");

	private final GkProperties props;

	public FfmpegComposer(GkProperties props) {
		this.props = props;
	}

	public Path compose(VideoJob job, Timeline timeline, Path rawVideo, Path jobDir) {
		Path audio = buildAudioTrack(timeline, jobDir);
		double offset = leadingBlackSeconds(rawVideo);
		job.progress(String.format(Locale.ROOT, "Trimming %.2f s of black pre-roll and adding the voice track", offset));

		Path videosDir = props.absoluteOutputDir().resolve("videos");
		Path output = videosDir.resolve(job.id() + ".mp4");
		try {
			Files.createDirectories(videosDir);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		int width = timeline.width();
		int height = timeline.height();
		ffmpeg(List.of("-ss", seconds(offset), "-i", rawVideo.toString(), "-i", audio.toString(), "-map", "0:v:0",
				"-map", "1:a:0", "-vf",
				"scale=" + width + ":" + height + ":force_original_aspect_ratio=decrease,pad=" + width + ":" + height
						+ ":(ow-iw)/2:(oh-ih)/2,fps=30,format=yuv420p",
				"-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-c:a", "aac", "-b:a", "160k", "-t",
				seconds(timeline.totalMs() / 1000.0), "-movflags", "+faststart", output.toString()),
				Duration.ofMinutes(10));
		return output;
	}

	Path buildAudioTrack(Timeline timeline, Path jobDir) {
		Path parts = jobDir.resolve("audio-parts");
		List<String> concatLines = new ArrayList<>();
		try {
			Files.createDirectories(parts);
			Path tick = copySound("tick.wav", parts);
			Path chime = copySound("ding.wav", parts);
			int index = 0;
			for (Timeline.Segment segment : timeline.segments()) {
				Path part = parts.resolve(String.format(Locale.ROOT, "%03d.wav", index++));
				String duration = seconds(segment.durationMs() / 1000.0);
				if (segment.audioFile() != null && segment.type() == Timeline.Type.ANSWER) {
					ffmpeg(List.of("-i", chime.toString(), "-i", segment.audioFile(), "-filter_complex",
							"[1:a]adelay=" + TtsService.ANSWER_CHIME_MS + ":all=1[voice];"
									+ "[0:a][voice]amix=inputs=2:duration=longest:normalize=0,apad[out]",
							"-map", "[out]", "-t", duration, "-ar", "44100", "-ac", "2", part.toString()),
							Duration.ofMinutes(1));
				}
				else if (segment.audioFile() != null) {
					ffmpeg(List.of("-i", segment.audioFile(), "-af", "apad", "-t", duration, "-ar", "44100", "-ac", "2",
							part.toString()), Duration.ofMinutes(1));
				}
				else if (segment.type() == Timeline.Type.COUNTDOWN) {
					// The ticking grows louder as time runs out.
					ffmpeg(List.of("-stream_loop", "-1", "-i", tick.toString(), "-af",
							"volume='0.45+0.55*t/" + duration + "':eval=frame", "-t", duration, "-ar", "44100", "-ac",
							"2", part.toString()), Duration.ofMinutes(1));
				}
				else {
					ffmpeg(List.of("-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo", "-t", duration, part.toString()),
							Duration.ofMinutes(1));
				}
				concatLines.add("file '" + part.toString().replace("\\", "/") + "'");
			}
			Path list = parts.resolve("parts.txt");
			Files.write(list, concatLines, StandardCharsets.UTF_8);
			Path audio = jobDir.resolve("narration.wav");
			ffmpeg(List.of("-f", "concat", "-safe", "0", "-i", list.toString(), "-c", "copy", audio.toString()),
					Duration.ofMinutes(2));
			return audio;
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static Path copySound(String name, Path dir) throws IOException {
		Path target = dir.resolve(name);
		try (InputStream in = FfmpegComposer.class.getResourceAsStream("/sounds/" + name)) {
			if (in == null) {
				throw new IllegalStateException("Missing sound resource " + name);
			}
			Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
		}
		return target;
	}

	/** Length of the black frames at the start of the recording, before #start was clicked. */
	double leadingBlackSeconds(Path video) {
		String output = ProcessRunner.run(List.of(props.media().ffmpeg(), "-hide_banner", "-i", video.toString(), "-vf",
				"blackdetect=d=0.05:pix_th=0.10", "-an", "-f", "null", "-"), Duration.ofMinutes(5));
		Matcher matcher = BLACK.matcher(output);
		if (matcher.find() && Double.parseDouble(matcher.group(1)) < 0.5) {
			return Double.parseDouble(matcher.group(2));
		}
		log.warn("No black pre-roll found in {}; using the recording from the start", video);
		return 0;
	}

	private void ffmpeg(List<String> args, Duration timeout) {
		List<String> command = new ArrayList<>(List.of(props.media().ffmpeg(), "-hide_banner", "-loglevel", "error", "-y"));
		command.addAll(args);
		ProcessRunner.run(command, timeout);
	}

	private static String seconds(double value) {
		return String.format(Locale.ROOT, "%.3f", value);
	}

}
