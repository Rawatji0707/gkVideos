package com.gkvideos.visual;

import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

/**
 * Decides which image licences may be used. Licences are reduced to a few codes:
 * {@code pd} (public domain), {@code cc0}, {@code cc-by}, {@code cc-by-sa}, {@code restricted}
 * (non-commercial or no-derivatives) and {@code unknown}. Only codes in
 * {@code gk.visual.allowed-licences} pass; {@code restricted} and {@code unknown} never do.
 */
@Component
public class LicencePolicy {

	public static final String PUBLIC_DOMAIN = "pd";

	public static final String CC0 = "cc0";

	public static final String CC_BY = "cc-by";

	public static final String CC_BY_SA = "cc-by-sa";

	public static final String RESTRICTED = "restricted";

	public static final String UNKNOWN = "unknown";

	private final List<String> allowed;

	public LicencePolicy(VisualProperties props) {
		this.allowed = props.allowedLicences().stream().map(s -> s.strip().toLowerCase(Locale.ROOT)).toList();
	}

	public boolean allowed(String licence) {
		return licence != null && !RESTRICTED.equals(licence) && !UNKNOWN.equals(licence) && allowed.contains(licence);
	}

	public List<String> allowedLicences() {
		return allowed;
	}

	/** Maps a licence id and its display name (as Wikimedia reports them) to one of the codes. */
	public static String normalize(String licence, String shortName) {
		String id = licence == null ? "" : licence.strip().toLowerCase(Locale.ROOT);
		String name = shortName == null ? "" : shortName.strip().toLowerCase(Locale.ROOT);
		String all = id + " " + name;
		if (all.isBlank()) {
			return UNKNOWN;
		}
		if (all.matches(".*\\b(nc|nd|non-?commercial|no-?deriv\\w*)\\b.*") || all.contains("fair use")) {
			return RESTRICTED;
		}
		if (all.contains("cc0") || all.contains("cc-zero")) {
			return CC0;
		}
		if (id.startsWith("pd") || name.startsWith("pd") || all.contains("public domain")) {
			return PUBLIC_DOMAIN;
		}
		if (all.matches(".*cc[- ]by[- ]sa.*")) {
			return CC_BY_SA;
		}
		if (all.matches(".*cc[- ]by\\b.*")) {
			return CC_BY;
		}
		return UNKNOWN;
	}

}
