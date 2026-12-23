package com.gkvideos.map;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.converter.BeanOutputConverter;

import com.gkvideos.config.LlmRouter;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.VideoRequest;

/**
 * Asks the model which answers are places. The model only names them; code checks that each name
 * really comes from the question (English videos) and looks the coordinates up itself.
 */
public class LlmPlacePicker implements PlaceSource {

	private static final Logger log = LoggerFactory.getLogger(LlmPlacePicker.class);

	private static final BeanOutputConverter<Picks> FORMAT = new BeanOutputConverter<>(Picks.class);

	private final LlmRouter router;

	public LlmPlacePicker(LlmRouter router) {
		this.router = router;
	}

	@Override
	public Map<Integer, PlaceQuery> places(VideoRequest request, List<GkQuestion> questions) {
		String prompt = prompt(questions) + "\n" + FORMAT.getFormat();
		Picks picks = router.call("map places",
				client -> parse(client.prompt().system(SYSTEM).user(prompt).call().content()));
		return validate(picks, questions, request.hindi());
	}

	/** Small models sometimes return just the list; accept that as well as the full object. */
	static Picks parse(String content) {
		String text = content == null ? "" : content.strip();
		if (text.startsWith("```")) {
			text = text.replaceFirst("^```[a-zA-Z]*", "").replaceFirst("```$", "").strip();
		}
		return FORMAT.convert(text.startsWith("[") ? "{\"places\":" + text + "}" : text);
	}

	static Map<Integer, PlaceQuery> validate(Picks picks, List<GkQuestion> questions, boolean hindi) {
		Map<Integer, PlaceQuery> result = new LinkedHashMap<>();
		if (picks == null || picks.places() == null) {
			return result;
		}
		for (Pick pick : picks.places()) {
			if (pick == null || pick.number() == null || pick.number() < 1 || pick.number() > questions.size()
					|| pick.name() == null || pick.name().isBlank() || result.containsKey(pick.number())) {
				continue;
			}
			PlaceKind kind = PlaceKind.parse(pick.kind());
			if (kind == null) {
				continue;
			}
			PlaceQuery query = new PlaceQuery(kind, pick.name().strip(), pick.altNames(), pick.country());
			GkQuestion question = questions.get(pick.number() - 1);
			if (!hindi && !mentioned(query, question)) {
				log.info("Map place '{}' for Q{} dropped: it is not in the question, answer or explanation",
						pick.name(), pick.number());
				continue;
			}
			result.put(pick.number(), query);
		}
		return result;
	}

	static boolean mentioned(PlaceQuery query, GkQuestion question) {
		String text = " " + GeoNames.normalize(question.question() + " " + question.answer() + " "
				+ question.explanation()) + " ";
		for (String name : query.allNames()) {
			String key = GeoNames.normalize(name);
			if (!key.isEmpty() && text.contains(" " + key + " ")) {
				return true;
			}
		}
		return false;
	}

	private static String prompt(List<GkQuestion> questions) {
		StringBuilder text = new StringBuilder("Questions:\n");
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			text.append(i + 1).append(". ").append(q.question()).append("\n   Answer: ").append(q.answer())
				.append("\n   Explanation: ").append(q.explanation()).append('\n');
		}
		return text.toString();
	}

	private static final String SYSTEM = """
			You suggest maps for a quiz video; a person approves each suggestion. A map is shown with the
			answer. Suggest one when the answer is a country, state, city, river or landmark, or when the
			question asks where a place is. Examples:
			- "What is the capital of Australia?" answer Canberra: suggest city Canberra.
			- "Which is the longest river in the world?" answer Nile: suggest river Nile.
			- "Which country has the longest coastline?" answer Canada: suggest country Canada.
			- "Who was the first Prime Minister of India?" answer Nehru: no map, the answer is a person.
			Never suggest a map when the answer is a person, date, number, animal, food, book or
			organisation, even if the question names a place.
			For each question that should get a map, return one entry:
			- number: the question number
			- kind: one of country, state, city, river, landmark
			- name: the place's common English name exactly as written in the question, answer or explanation
			- altNames: other English spellings (for example Ganga and Ganges), may be empty
			- country: the English name of the country it is in (or the country itself)
			Skip anything without one clear place. It is fine, and common, to return no entries.
			Never invent places that are not in the text.
			""";

	public record Picks(List<Pick> places) {
	}

	public record Pick(Integer number, String kind, String name, List<String> altNames, String country) {
	}

}
