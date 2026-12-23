package com.gkvideos.map;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Remembers online lookups (found or not found) in a JSON file so a place is never asked twice. */
public class GeoCache {

	private static final Logger log = LoggerFactory.getLogger(GeoCache.class);

	private static final JsonMapper JSON = JsonMapper.builder()
		.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
		.build();

	private final Path file;

	private final Map<String, Entry> entries;

	public GeoCache(Path file) {
		this.file = file;
		this.entries = read(file);
	}

	public synchronized Optional<GeoPlace> get(PlaceQuery query, Supplier<Optional<GeoPlace>> lookup) {
		String key = key(query);
		Entry cached = entries.get(key);
		if (cached != null) {
			return Optional.ofNullable(cached.place());
		}
		Optional<GeoPlace> place = lookup.get();
		entries.put(key, new Entry(place.orElse(null)));
		write();
		return place;
	}

	static String key(PlaceQuery query) {
		return query.kind() + "|" + GeoNames.normalize(query.name()) + "|" + GeoNames.normalize(query.country());
	}

	private void write() {
		try {
			Files.createDirectories(file.getParent());
			Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temp, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(entries));
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException ex) {
			log.warn("Could not save geocode cache {}: {}", file, ex.getMessage());
		}
	}

	private static Map<String, Entry> read(Path file) {
		if (!Files.exists(file)) {
			return new LinkedHashMap<>();
		}
		try {
			return new LinkedHashMap<>(JSON.readValue(Files.readString(file), new TypeReference<Map<String, Entry>>() {
			}));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		catch (RuntimeException ex) {
			log.warn("Ignoring unreadable geocode cache {}: {}", file, ex.getMessage());
			return new LinkedHashMap<>();
		}
	}

	public record Entry(GeoPlace place) {
	}

}
