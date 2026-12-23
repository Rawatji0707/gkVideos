package com.gkvideos.map;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.gkvideos.video.AnswerMap;
import com.gkvideos.video.AnswerMapSuggester;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.VideoRequest;

/**
 * Suggests answer maps for draft questions: answers that are exactly a place in the map data,
 * plus places the model names. Only places that can actually be found are suggested, and
 * questions that already ask about a map get none. Nothing is shown unless the user approves it.
 */
public class MapSuggester implements AnswerMapSuggester {

	private static final Logger log = LoggerFactory.getLogger(MapSuggester.class);

	private final MapDataService data;

	private final PlaceSource places;

	private final GeoLocator locator;

	public MapSuggester(MapDataService data, PlaceSource places, GeoLocator locator) {
		this.data = data;
		this.places = places;
		this.locator = locator;
	}

	@Override
	public Map<Integer, AnswerMap> suggest(VideoRequest request, List<GkQuestion> questions) {
		Map<Integer, AnswerMap> result = new LinkedHashMap<>();
		if (!data.ready() || questions.isEmpty()) {
			return result;
		}
		List<Integer> positions = new ArrayList<>();
		List<GkQuestion> eligible = new ArrayList<>();
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			if (q.visual() == null || !"map".equalsIgnoreCase(q.visual().provider())) {
				positions.add(i);
				eligible.add(q);
			}
		}
		if (eligible.isEmpty()) {
			return result;
		}
		// An answer that is exactly the name of a country, state, city or river in the map data.
		if (!request.hindi()) {
			LocalGazetteer local = new LocalGazetteer(data);
			for (int n = 0; n < eligible.size(); n++) {
				String answer = eligible.get(n).answer().strip();
				Optional<GeoPlace> place = local.locate(new PlaceQuery(PlaceKind.ANY, answer, List.of(), null));
				if (place.isPresent()) {
					result.put(positions.get(n),
							new AnswerMap(place.get().kind().name().toLowerCase(Locale.ROOT), answer, List.of(), null));
				}
			}
		}
		Map<Integer, PlaceQuery> picks;
		try {
			picks = places.places(request, eligible);
		}
		catch (RuntimeException ex) {
			log.warn("Map suggestions from the model skipped: place picking failed ({})", ex.getMessage());
			return result;
		}
		picks.forEach((number, query) -> {
			int position = positions.get(number - 1);
			if (result.containsKey(position)) {
				return;
			}
			if (locator.locate(query).isPresent()) {
				result.put(position, toAnswerMap(query));
			}
			else {
				log.info("Map suggestion for '{}' dropped: the place could not be found", query.name());
			}
		});
		return result;
	}

	static AnswerMap toAnswerMap(PlaceQuery query) {
		return new AnswerMap(query.kind().name().toLowerCase(Locale.ROOT), query.name(), query.altNames(),
				query.country());
	}

	/** The place to look up for an approved map, or null when its kind is unknown. */
	static PlaceQuery toQuery(AnswerMap map) {
		PlaceKind kind = PlaceKind.parse(map.kind());
		return kind == null || map.name() == null || map.name().isBlank() ? null
				: new PlaceQuery(kind, map.name(), map.altNames(), map.country());
	}

}
