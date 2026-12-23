package com.gkvideos.video;

import java.util.List;

/**
 * {@code visuals} is {@code auto} (the model adds pictures where they help), {@code on} (a
 * picture for every question where possible) or {@code off} (questions only).
 */
public record VideoRequest(String topic, Integer questionCount, String language, String difficulty,
		Boolean currentAffairs, String theme, String visuals) {

	public static final List<String> THEMES = List.of("ocean", "sunset", "forest", "galaxy", "royal");

	public static final int MAX_QUESTIONS = 10;

	public static final String VISUALS_AUTO = "auto";

	public static final String VISUALS_ON = "on";

	public static final String VISUALS_OFF = "off";

	public VideoRequest {
		topic = topic == null ? "" : topic.strip();
		questionCount = Math.max(1,
				Math.min(questionCount == null || questionCount <= 0 ? 5 : questionCount, MAX_QUESTIONS));
		currentAffairs = Boolean.TRUE.equals(currentAffairs);
		language = "hi".equalsIgnoreCase(language) || "hindi".equalsIgnoreCase(language) ? "hi" : "en";
		difficulty = switch (difficulty == null ? "" : difficulty.toLowerCase()) {
			case "easy", "hard" -> difficulty.toLowerCase();
			default -> "medium";
		};
		theme = theme != null && THEMES.contains(theme.toLowerCase()) ? theme.toLowerCase()
				: THEMES.get(Math.floorMod(topic.hashCode(), THEMES.size()));
		visuals = switch (visuals == null ? "" : visuals.strip().toLowerCase()) {
			case "on", "yes", "true" -> VISUALS_ON;
			case "off", "no", "false", "none" -> VISUALS_OFF;
			default -> VISUALS_AUTO;
		};
	}

	public VideoRequest(String topic, Integer questionCount, String language, String difficulty,
			Boolean currentAffairs, String theme) {
		this(topic, questionCount, language, difficulty, currentAffairs, theme, null);
	}

	public boolean hindi() {
		return "hi".equals(language);
	}

}
