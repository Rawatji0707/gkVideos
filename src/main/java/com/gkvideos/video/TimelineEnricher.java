package com.gkvideos.video;

import java.util.function.Consumer;

/**
 * Optional step that decorates a narrated timeline before it is recorded. Enrichers may add
 * overlays and plugins and lengthen segments, but must not reorder, add or remove segments.
 */
public interface TimelineEnricher {

	String name();

	Timeline enrich(VideoRequest request, Timeline timeline, Consumer<String> progress);

}
