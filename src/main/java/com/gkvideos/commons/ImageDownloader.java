package com.gkvideos.commons;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Downloads pictures into a local cache so recording never waits on the network. Only HTTPS
 * URLs on the allowed hosts are fetched, and only real JPEG, PNG, GIF or WebP files are kept.
 */
public class ImageDownloader {

	public static final Pattern CACHED_NAME = Pattern.compile("^[0-9a-f]{64}\\.(jpg|png|gif|webp)$");

	private final Path dir;

	private final String userAgent;

	private final long maxBytes;

	private final Set<String> hosts;

	private final HttpClient client = HttpClient.newBuilder()
		.followRedirects(HttpClient.Redirect.NEVER)
		.connectTimeout(Duration.ofSeconds(10))
		.build();

	public ImageDownloader(Path dir, String userAgent, long maxBytes, Set<String> hosts) {
		this.dir = dir;
		this.userAgent = userAgent;
		this.maxBytes = maxBytes;
		this.hosts = Set.copyOf(hosts);
	}

	public Path dir() {
		return dir;
	}

	/** Returns the cached file name, downloading the image first if needed. */
	public String download(String url) throws IOException, InterruptedException {
		URI uri = URI.create(url);
		if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
				|| !hosts.contains(uri.getHost().toLowerCase(Locale.ROOT))) {
			throw new IOException("image host is not allowed: " + uri.getHost());
		}
		String key = sha256(url);
		for (String ext : new String[] { "jpg", "png", "gif", "webp" }) {
			if (Files.exists(dir.resolve(key + "." + ext))) {
				return key + "." + ext;
			}
		}
		HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30))
			.header("User-Agent", userAgent).GET().build();
		HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
		byte[] bytes;
		try (InputStream in = response.body()) {
			if (response.statusCode() != 200) {
				throw new IOException("HTTP " + response.statusCode() + " for " + url);
			}
			bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, maxBytes + 1));
		}
		if (bytes.length > maxBytes) {
			throw new IOException("image is larger than " + maxBytes + " bytes");
		}
		String ext = imageType(bytes);
		if (ext == null) {
			throw new IOException("downloaded file is not a JPEG, PNG, GIF or WebP image");
		}
		Files.createDirectories(dir);
		String name = key + "." + ext;
		Path part = dir.resolve(name + ".part");
		Files.write(part, bytes);
		Files.move(part, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
		return name;
	}

	/** Recognises the file type from its first bytes rather than trusting the server. */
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

	private static String sha256(String text) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
