package com.gkvideos.video;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.gkvideos.config.GkProperties;

/**
 * Pictures the user uploads in review, for example made with an image generator. Each one is
 * re-encoded by ffmpeg to a JPEG at most {@link #MAX_WIDTH} wide, which also drops its metadata,
 * and is stored under the hash of the original bytes.
 */
@Component
public class PictureUploads {

	public static final long MAX_BYTES = 15L * 1024 * 1024;

	public static final Pattern NAME = Pattern.compile("^[0-9a-f]{64}\\.jpg$");

	static final int MAX_WIDTH = 1080;

	private final Path dir;

	private final String ffmpeg;

	@Autowired
	public PictureUploads(GkProperties props) {
		this(props.absoluteOutputDir().resolve("uploads"), props.media().ffmpeg());
	}

	PictureUploads(Path dir, String ffmpeg) {
		this.dir = dir;
		this.ffmpeg = ffmpeg;
	}

	public Path dir() {
		return dir;
	}

	/** The URL the review page and the player load an upload from. */
	public static String url(String name) {
		return "/api/uploads/" + name;
	}

	/** Stores the picture and returns its file name; fails for anything but a JPEG, PNG, GIF or WebP image. */
	public String store(byte[] bytes) {
		if (bytes == null || bytes.length == 0) {
			throw new IllegalArgumentException("The upload is empty");
		}
		if (bytes.length > MAX_BYTES) {
			throw new IllegalArgumentException("The picture is larger than " + MAX_BYTES / (1024 * 1024) + " MB");
		}
		String type = imageType(bytes);
		if (type == null) {
			throw new IllegalArgumentException("Only JPEG, PNG, GIF or WebP pictures can be uploaded");
		}
		String name = sha256(bytes) + ".jpg";
		Path target = dir.resolve(name);
		if (Files.isRegularFile(target)) {
			return name;
		}
		Path original = dir.resolve("upload-" + UUID.randomUUID() + "." + type);
		Path part = dir.resolve("upload-" + UUID.randomUUID() + ".part.jpg");
		try {
			Files.createDirectories(dir);
			Files.write(original, bytes);
			ProcessRunner.run(List.of(ffmpeg, "-v", "error", "-y", "-i", original.toString(), "-frames:v", "1",
					"-vf", "scale='min(" + MAX_WIDTH + ",iw)':-2", "-map_metadata", "-1", "-q:v", "3", part.toString()),
					Duration.ofSeconds(60));
			Files.move(part, target);
			return name;
		}
		catch (IllegalStateException ex) {
			throw new IllegalArgumentException("The picture could not be read: " + ex.getMessage(), ex);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		finally {
			deleteQuietly(original);
			deleteQuietly(part);
		}
	}

	/** Recognises the file type from its first bytes rather than trusting the browser. */
	static String imageType(byte[] b) {
		if (b.length >= 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff) {
			return "jpg";
		}
		if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
			return "png";
		}
		if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') {
			return "gif";
		}
		if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E'
				&& b[10] == 'B' && b[11] == 'P') {
			return "webp";
		}
		return null;
	}

	private static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static void deleteQuietly(Path file) {
		try {
			Files.deleteIfExists(file);
		}
		catch (IOException ignored) {
		}
	}

}
