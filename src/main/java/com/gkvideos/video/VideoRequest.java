package com.gkvideos.video;

import java.util.List;

public record VideoRequest(String topic, Integer questionCount, String language, String difficulty,
		Boolean currentAffairs, String theme) {

	public static final List<String> THEMES = List.of("ocean", "sunset", "forest", "galaxy", "royal");

	public static final int MAX_QUESTIONS = 10;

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
	}

	public boolean hindi() {
		return "hi".equals(language);
	}

}
