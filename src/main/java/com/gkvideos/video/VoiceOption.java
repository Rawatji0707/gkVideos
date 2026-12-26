package com.gkvideos.video;

/** One radio button under a voice engine on the review page; {@code accent} is null for engines without accents. */
public record VoiceOption(String accent, String gender, String label) {
}
