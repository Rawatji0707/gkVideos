package com.gkvideos.commons;

/**
 * One Commons file as the API describes it. {@code licence} is the normalized code from
 * {@link com.gkvideos.visual.LicencePolicy}; {@code licenceName} is Wikimedia's display name.
 */
public record CommonsFile(String title, String thumbUrl, int width, int height, String mime, String licence,
		String licenceName, String artist, boolean nonFree, String pageUrl) {
}
