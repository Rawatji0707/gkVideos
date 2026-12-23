package com.gkvideos.visual;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Pictures in questions. {@code allowedLicences} uses the codes of {@link LicencePolicy}; the
 * default accepts only images with no copyright at all (public domain and CC0).
 */
@ConfigurationProperties("gk.visual")
public record VisualProperties(
		@DefaultValue("true") boolean enabled,
		@DefaultValue({ "pd", "cc0" }) List<String> allowedLicences,
		@DefaultValue("2000") long extraMs) {
}
