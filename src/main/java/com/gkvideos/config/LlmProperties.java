package com.gkvideos.config;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Which models answer each step, in the order they are tried. A route is {@code ollama} (the
 * local model) or {@code groq:<model>}. Step names are lower case with dashes: intent, research,
 * questions, verify, map-places, render. Steps without an entry use {@code default}.
 */
@ConfigurationProperties("gk.llm")
public record LlmProperties(Map<String, List<String>> routes, Map<String, String> reasoningEffort) {

	public static final String DEFAULT_STEP = "default";

	public LlmProperties {
		routes = routes == null ? Map.of() : routes.entrySet().stream()
			.collect(Collectors.toUnmodifiableMap(e -> key(e.getKey()), e -> List.copyOf(e.getValue())));
		reasoningEffort = reasoningEffort == null ? Map.of() : reasoningEffort.entrySet().stream()
			.collect(Collectors.toUnmodifiableMap(e -> key(e.getKey()), Map.Entry::getValue));
	}

	/** The configured routes for a step, the default routes, or empty when neither is set. */
	public List<String> routesFor(String step) {
		return routes.getOrDefault(key(step), routes.getOrDefault(DEFAULT_STEP, List.of()));
	}

	/** The Groq reasoning effort for a step, or null to keep the model's default. */
	public String effortFor(String step) {
		String effort = reasoningEffort.get(key(step));
		return effort == null || effort.isBlank() ? null : effort.strip();
	}

	static String key(String step) {
		return step == null ? "" : step.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", "-");
	}

}
