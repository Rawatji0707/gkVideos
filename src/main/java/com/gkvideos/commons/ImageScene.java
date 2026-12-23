package com.gkvideos.commons;

/** What the player's image overlay shows: a locally served image and its size. */
public record ImageScene(String url, int width, int height) {
}
