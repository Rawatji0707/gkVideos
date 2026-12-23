package com.gkvideos.map;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.gkvideos.config.LlmRouter;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.VideoRequest;

/** Runs against the real "map places" model; enable with -Dlive=true. */
@SpringBootTest
@EnabledIfSystemProperty(named = "live", matches = "true")
class LlmPlacePickerLiveTests {

	@Autowired
	LlmRouter router;

	@Test
	void suggestsMapsForPlaceAnswersButNotForPeople() {
		List<GkQuestion> questions = List.of(
				q("What is the capital of Australia?", "Canberra", "Sydney", "Melbourne", "Perth"),
				q("Which river is the longest in the world by length?", "Nile", "Amazon", "Yangtze", "Mississippi"),
				q("Who was the first Prime Minister of India?", "Jawaharlal Nehru", "Sardar Patel", "Subhas Bose",
						"Mahatma Gandhi"),
				q("Which country has the longest coastline in the world?", "Canada", "Russia", "Australia",
						"Indonesia"),
				q("In which year did India become independent?", "1947", "1950", "1942", "1919"));

		Map<Integer, PlaceQuery> picks = new LlmPlacePicker(router)
			.places(new VideoRequest("World geography", 5, "en", "medium", false, null), questions);
		picks.forEach((n, p) -> System.out.println("Q" + n + " -> " + p));

		assertThat(picks).doesNotContainKeys(3, 5);
	}

	private static GkQuestion q(String question, String answer, String... others) {
		return new GkQuestion(question, List.of(answer, others[0], others[1], others[2]), 0, answer + " is correct.");
	}

}
