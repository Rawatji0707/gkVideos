package com.gkvideos.video;

import java.util.Locale;

/**
 * The voice the user picked on the review page: a gender and, for engines that offer it, an accent. Either part
 * may be null, which keeps the engine's own default for it.
 */
public record VoiceType(String accent, String gender) {

	public static final String FEMALE = "female";

	public static final String MALE = "male";

	public static final String BRITISH = "british";

	public static final String INDIAN = "indian";

	/** Normalises the two words; null when neither is a known value. */
	public static VoiceType of(String accent, String gender) {
		String a = accent == null ? "" : accent.strip().toLowerCase(Locale.ROOT);
		String g = gender == null ? "" : gender.strip().toLowerCase(Locale.ROOT);
		String cleanAccent = a.equals(BRITISH) || a.equals(INDIAN) ? a : null;
		String cleanGender = g.equals(FEMALE) || g.equals(MALE) ? g : null;
		return cleanAccent == null && cleanGender == null ? null : new VoiceType(cleanAccent, cleanGender);
	}

	public boolean male() {
		return MALE.equals(gender);
	}

	public boolean female() {
		return FEMALE.equals(gender);
	}

	public boolean british() {
		return BRITISH.equals(accent);
	}

}
