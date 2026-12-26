package com.gkvideos.map;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.Timeline;
import com.gkvideos.video.TimelineEnricher;
import com.gkvideos.video.VideoRequest;

/**
 * Adds a map reveal to the answers whose map the user approved in review, holding the answer a
 * little longer. Questions without an approved {@link GkQuestion#answerMap()} get no map.
 */
public class MapTimelineEnricher implements TimelineEnricher {

	private static final Logger log = LoggerFactory.getLogger(MapTimelineEnricher.class);

	public static final String PLUGIN = "map";

	private final MapDataService data;

	private final GeoLocator locator;

	private final MapProperties props;

	public MapTimelineEnricher(MapDataService data, GeoLocator locator, MapProperties props) {
		this.data = data;
		this.locator = locator;
		this.props = props;
	}

	@Override
	public String name() {
		return "map";
	}

	@Override
	public Timeline enrich(VideoRequest request, Timeline timeline, Consumer<String> progress) {
		Map<Integer, PlaceQuery> queries = new LinkedHashMap<>();
		for (Timeline.Segment segment : timeline.segments()) {
			GkQuestion q = segment.question();
			if (segment.type() == Timeline.Type.QUESTION && q != null && q.answerMap() != null) {
				PlaceQuery query = MapSuggester.toQuery(q.answerMap());
				if (query != null) {
					queries.put(segment.number(), query);
				}
			}
		}
		if (queries.isEmpty()) {
			return timeline;
		}
		if (!data.ready()) {
			log.info("Map data is {} — skipping maps for this video", data.state());
			return timeline;
		}
		progress.accept("Adding " + queries.size() + (queries.size() == 1 ? " approved map" : " approved maps"));
		Map<Integer, MapScene> scenes = new LinkedHashMap<>();
		queries.forEach((number, query) -> locate(query, request.hindi()).ifPresentOrElse(scene -> {
			scenes.put(number, scene);
			log.info("Map for Q{}: {} '{}' ({}, {})", number, scene.type(), query.name(), scene.lon(), scene.lat());
		}, () -> log.info("Map for Q{} skipped: could not locate '{}'", number, query.name())));
		if (scenes.isEmpty()) {
			return timeline;
		}
		List<Timeline.Segment> segments = new ArrayList<>();
		for (Timeline.Segment segment : timeline.segments()) {
			MapScene scene = segment.type() == Timeline.Type.ANSWER ? scenes.get(segment.number()) : null;
			segments.add(scene == null ? segment : segment.withOverlay(PLUGIN, scene, extraMs(segment)));
		}
		return timeline.withSegments(segments).withPlugin(PLUGIN);
	}

	/**
	 * Keeps the map card up for hold-ms. An answer with a caption already stays long enough to read it,
	 * and the card shows the caption too, so it only grows when the map would otherwise be cut short.
	 */
	private long extraMs(Timeline.Segment answer) {
		if (answer.text() == null || answer.text().isBlank()) {
			return props.holdMs();
		}
		return Math.max(0, props.revealDelayMs() + props.holdMs() - answer.durationMs());
	}

	private Optional<MapScene> locate(PlaceQuery query, boolean hindi) {
		Optional<GeoPlace> place = PlaceKind.ANY == query.kind() ? new LocalGazetteer(data).locate(query)
				: locator.locate(query);
		return place.map(p -> {
			GeoFeature country = countryFor(data, p, query.country());
			return MapScene.of(p, label(p, query.name(), hindi), country, props.revealDelayMs());
		});
	}

	/**
	 * The name to print on the map: the Hindi name for Hindi videos, otherwise the name the quiz
	 * used, so the map says "Astana" where the data still says "Nur-Sultan".
	 */
	static String label(GeoPlace place, String askedName, boolean hindi) {
		if (hindi) {
			return place.nameHi() != null && !place.nameHi().isBlank() ? place.nameHi() : place.name();
		}
		String asked = askedName == null ? "" : askedName.split(",")[0].strip();
		return asked.isEmpty() ? place.name() : asked;
	}

	/** The country that frames a place: the hinted one, or for a point the one it lies in. */
	static GeoFeature countryFor(MapDataService data, GeoPlace place, String countryHint) {
		if (PlaceKind.COUNTRY == place.kind()) {
			return null;
		}
		return Optional.ofNullable(countryHint)
			.filter(c -> !c.isBlank())
			.flatMap(data::country)
			.or(() -> place.layer() == null ? data.countryAt(place.lon(), place.lat()) : Optional.empty())
			.orElse(null);
	}

}
