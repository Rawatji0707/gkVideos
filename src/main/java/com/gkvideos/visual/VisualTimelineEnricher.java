package com.gkvideos.visual;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.Timeline;
import com.gkvideos.video.TimelineEnricher;
import com.gkvideos.video.VideoRequest;
import com.gkvideos.video.Visual;

/**
 * Puts each question's picture into the player's media slot for the question, the countdown and
 * the answer, and gives the viewer a little longer to look at it.
 */
@Component
@Order(10)
@ConditionalOnProperty(prefix = "gk.visual", name = "enabled", havingValue = "true", matchIfMissing = true)
public class VisualTimelineEnricher implements TimelineEnricher {

	/** Overlay key of the media slot; the plugin that draws it is named in the overlay data. */
	public static final String MEDIA = "media";

	private final VisualProperties props;

	public VisualTimelineEnricher(VisualProperties props) {
		this.props = props;
	}

	@Override
	public String name() {
		return "pictures";
	}

	@Override
	public Timeline enrich(VideoRequest request, Timeline timeline, Consumer<String> progress) {
		List<Timeline.Segment> segments = new ArrayList<>();
		Timeline result = timeline;
		boolean changed = false;
		for (Timeline.Segment segment : timeline.segments()) {
			GkQuestion question = segment.question();
			if (question == null || !question.hasPicture() || segment.type() == Timeline.Type.INTRO
					|| segment.type() == Timeline.Type.OUTRO) {
				segments.add(segment);
				continue;
			}
			Visual visual = question.visual().resolved();
			long extra = segment.type() == Timeline.Type.QUESTION ? props.extraMs() : 0;
			segments.add(segment.withOverlay(MEDIA, media(visual), extra));
			result = result.withPlugin(visual.plugin());
			changed = true;
		}
		return changed ? result.withSegments(segments) : timeline;
	}

	static Map<String, Object> media(Visual visual) {
		Map<String, Object> media = new LinkedHashMap<>();
		media.put("plugin", visual.plugin());
		media.put("scene", visual.data());
		media.put("attribution", visual.attribution());
		return media;
	}

}
