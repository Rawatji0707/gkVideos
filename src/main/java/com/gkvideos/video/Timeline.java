package com.gkvideos.video;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the player page shows, and for how long, in the same order as the audio track.
 * {@code plugins} names player overlay plugins to load and each segment's {@code overlays}
 * carries their data; the core pipeline passes both through without interpreting them.
 * {@code hook} is the opening line shown silently over the first seconds, or null.
 */
public record Timeline(String jobId, String title, String language, String theme, int width, int height,
		String endMarker, List<Segment> segments, long totalMs, List<String> plugins, String hook) {

	public static final String END_MARKER = "GKVIDEO-END";

	public Timeline {
		segments = List.copyOf(segments);
		plugins = plugins == null ? List.of() : List.copyOf(plugins);
		hook = hook == null || hook.isBlank() ? null : hook.strip();
	}

	public Timeline(String jobId, String title, String language, String theme, int width, int height,
			String endMarker, List<Segment> segments, long totalMs, List<String> plugins) {
		this(jobId, title, language, theme, width, height, endMarker, segments, totalMs, plugins, null);
	}

	/** Returns a copy with new segments, recomputing the total length. */
	public Timeline withSegments(List<Segment> newSegments) {
		long total = newSegments.stream().mapToLong(Segment::durationMs).sum();
		return new Timeline(jobId, title, language, theme, width, height, endMarker, newSegments, total, plugins,
				hook);
	}

	public Timeline withPlugin(String plugin) {
		Set<String> all = new LinkedHashSet<>(plugins);
		all.add(plugin);
		return new Timeline(jobId, title, language, theme, width, height, endMarker, segments, totalMs,
				new ArrayList<>(all), hook);
	}

	public Timeline withHook(String newHook) {
		return new Timeline(jobId, title, language, theme, width, height, endMarker, segments, totalMs, plugins,
				newHook);
	}

	public record Segment(Type type, int number, GkQuestion question, String text, long durationMs,
			String audioFile, Map<String, Object> overlays) {

		public Segment {
			overlays = overlays == null ? Map.of() : Map.copyOf(overlays);
		}

		public Segment(Type type, int number, GkQuestion question, String text, long durationMs, String audioFile) {
			this(type, number, question, text, durationMs, audioFile, Map.of());
		}

		/** Returns a copy with one more overlay and {@code extraMs} added to the duration. */
		public Segment withOverlay(String name, Object data, long extraMs) {
			Map<String, Object> all = new LinkedHashMap<>(overlays);
			all.put(name, data);
			return new Segment(type, number, question, text, durationMs + Math.max(0, extraMs), audioFile, all);
		}
	}

	public enum Type {

		INTRO, QUESTION, COUNTDOWN, ANSWER, OUTRO

	}

}
