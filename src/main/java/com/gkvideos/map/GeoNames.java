package com.gkvideos.map;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

/** Place-name matching helpers shared by the map lookups. */
final class GeoNames {

	private static final Pattern LATIN_MARKS = Pattern.compile("[\\u0300-\\u036f]");

	private static final Pattern SEPARATORS = Pattern.compile("[\\s\\p{Punct}।’‘“”]+");

	private static final Pattern NOISE = Pattern.compile("^(the |river )|( river| nadi| state| city)$");

	private static final Map<String, String> ALIASES = loadAliases();

	private GeoNames() {
	}

	/**
	 * Lowercases, removes Latin accents (Devanagari vowel signs are kept), collapses punctuation and
	 * drops words like "the", "river" or "state" so "The Ganges River" and "ganges" match.
	 */
	static String normalize(String name) {
		if (name == null) {
			return "";
		}
		String text = Normalizer.normalize(name, Normalizer.Form.NFD);
		text = LATIN_MARKS.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
		text = SEPARATORS.matcher(text).replaceAll(" ").strip();
		String previous;
		do {
			previous = text;
			text = NOISE.matcher(text).replaceAll("").strip();
		}
		while (!text.equals(previous) && !text.isEmpty());
		return text.isEmpty() ? previous : text;
	}

	/** The name used by the map data for a well-known alternative name, or null. */
	static String alias(String name) {
		return ALIASES.get(normalize(name));
	}

	private static Map<String, String> loadAliases() {
		Properties properties = new Properties();
		try (InputStream in = GeoNames.class.getClassLoader().getResourceAsStream("map/aliases.properties")) {
			if (in != null) {
				properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		Map<String, String> aliases = new HashMap<>();
		properties.forEach((key, value) -> aliases.put(normalize(key.toString()), value.toString().strip()));
		return Map.copyOf(aliases);
	}

}
