package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class QuestionGeneratorTests {

	@Test
	void keepsOnlyValidQuestions() {
		GkQuestion good = new GkQuestion("Capital of India?", List.of("Mumbai", "Delhi", "Pune", "Agra"), 1, "Delhi.");
		GkQuestion threeOptions = new GkQuestion("Largest ocean?", List.of("Pacific", "Indian", "Arctic"), 0, "");
		GkQuestion badIndex = new GkQuestion("Smallest planet?", List.of("Mercury", "Mars", "Venus", "Earth"), 4, "");
		GkQuestion duplicateOptions = new GkQuestion("Red planet?", List.of("Mars", "mars", "Venus", "Earth"), 0, "");
		GkQuestion repeated = new GkQuestion("capital of india?", List.of("Mumbai", "Delhi", "Pune", "Agra"), 1, "");

		List<String> problems = new ArrayList<>();
		List<GkQuestion> valid = QuestionGenerator.validate(
				new GkQuestion.QuestionSet(List.of(good, threeOptions, badIndex, duplicateOptions, repeated)),
				problems);

		assertThat(valid).containsExactly(good);
		assertThat(problems).hasSize(4);
	}

	@Test
	void parsesWrappedArrayAndSingleReplies() {
		String one = "{\"question\":\"Q?\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"answerIndex\":2,\"explanation\":\"e\"}";

		assertThat(QuestionGenerator.parse("```json\n{\"questions\":[" + one + "]}\n```").questions()).hasSize(1);
		assertThat(QuestionGenerator.parse("Here you go: [" + one + "," + one + "]").questions()).hasSize(2);
		assertThat(QuestionGenerator.parse(one).questions().get(0).answerIndex()).isEqualTo(2);
	}

	@Test
	void reportsMissingQuestions() {
		List<String> problems = new ArrayList<>();
		assertThat(QuestionGenerator.validate(null, problems)).isEmpty();
		assertThat(problems).containsExactly("no questions were returned");
	}

}
