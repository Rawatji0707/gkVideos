package com.gkvideos.video;

import java.util.List;

/** What the player page shows, and for how long, in the same order as the audio track. */
public record Timeline(String jobId, String title, String language, String theme, int width, int height,
		String endMarker, List<Segment> segments, long totalMs) {

	public static final String END_MARKER = "GKVIDEO-END";

	public record Segment(Type type, int number, GkQuestion question, String text, long durationMs,
			String audioFile) {
	}

	public enum Type {

		INTRO, QUESTION, COUNTDOWN, ANSWER, OUTRO

	}

}
