package com.gkvideos.map;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes sure the datasets listed in {@code map/map-data.json} are present in the data
 * directory with the expected SHA-256, downloading missing or changed ones when allowed.
 */
public class MapDataInstaller {

	private static final Logger log = LoggerFactory.getLogger(MapDataInstaller.class);

	public static final String MANIFEST = "map/map-data.json";

	private static final JsonMapper JSON = JsonMapper.builder()
		.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
		.build();

	private final Path dataDir;

	private final List<Dataset> datasets;

	private final boolean download;

	public MapDataInstaller(Path dataDir, List<Dataset> datasets, boolean download) {
		this.dataDir = dataDir;
		this.datasets = List.copyOf(datasets);
		this.download = download;
	}

	public static List<Dataset> manifest() {
		try (InputStream in = MapDataInstaller.class.getClassLoader().getResourceAsStream(MANIFEST)) {
			if (in == null) {
				throw new IllegalStateException(MANIFEST + " is missing from the classpath");
			}
			return JSON.readValue(in, Manifest.class).datasets();
		}
		catch (IOException ex) {
			throw new IllegalStateException("Could not read " + MANIFEST, ex);
		}
	}

	/** Returns the verified file for each dataset id; datasets that could not be installed are left out. */
	public Map<String, Path> ensure() {
		Map<String, Path> ready = new LinkedHashMap<>();
		for (Dataset dataset : datasets) {
			Path file = dataDir.resolve(dataset.file()).normalize();
			try {
				if (Files.exists(file) && dataset.sha256().equalsIgnoreCase(sha256(file))) {
					ready.put(dataset.id(), file);
					continue;
				}
				if (!download) {
					log.warn("Map dataset {} is missing or changed at {} and downloads are disabled", dataset.id(), file);
					continue;
				}
				fetch(dataset, file);
				ready.put(dataset.id(), file);
			}
			catch (IOException | RuntimeException ex) {
				log.warn("Map dataset {} is not available: {}", dataset.id(), ex.getMessage());
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return ready;
			}
		}
		return ready;
	}

	private void fetch(Dataset dataset, Path file) throws IOException, InterruptedException {
		log.info("Downloading map dataset {} ({} MB, {}) from {}", dataset.id(), dataset.bytes() / 1_000_000,
				dataset.license(), dataset.url());
		Files.createDirectories(file.getParent());
		Path part = file.resolveSibling(file.getFileName() + ".part");
		HttpClient client = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NORMAL)
			.connectTimeout(Duration.ofSeconds(20))
			.build();
		HttpRequest request = HttpRequest.newBuilder(URI.create(dataset.url())).timeout(Duration.ofMinutes(10)).GET()
			.build();
		HttpResponse<Path> response = client.send(request, HttpResponse.BodyHandlers.ofFile(part));
		if (response.statusCode() != 200) {
			Files.deleteIfExists(part);
			throw new IOException("HTTP " + response.statusCode() + " for " + dataset.url());
		}
		String actual = sha256(part);
		if (!dataset.sha256().equalsIgnoreCase(actual)) {
			Files.deleteIfExists(part);
			throw new IOException("checksum mismatch for " + dataset.id() + ": expected " + dataset.sha256()
					+ " but got " + actual);
		}
		Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		log.info("Map dataset {} saved to {}", dataset.id(), file);
	}

	static String sha256(Path file) throws IOException {
		try (InputStream in = Files.newInputStream(file)) {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] buffer = new byte[1 << 16];
			for (int read; (read = in.read(buffer)) > 0;) {
				digest.update(buffer, 0, read);
			}
			return HexFormat.of().formatHex(digest.digest());
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	public record Dataset(String id, String file, String url, String sha256, long bytes, String license,
			String note) {
	}

	record Manifest(List<Dataset> datasets) {
	}

}
