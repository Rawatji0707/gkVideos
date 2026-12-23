package com.gkvideos.video;

/**
 * A picture produced by a picture tool: the player plugin that draws it, the plugin's data,
 * the normalized licence ({@code pd}, {@code cc0}, ...) and the credit line shown under it.
 */
public record Visual(String plugin, Object data, String licence, String attribution) {
}
