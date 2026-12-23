package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Runs against the real models; enable with -Dlive=true. */
@SpringBootTest
@EnabledIfSystemProperty(named = "live", matches = "true")
class QuestionGeneratorLiveTests {

	@Autowired
	QuestionGenerator generator;

	@Test
	void generatesHindiQuestions() {
		VideoRequest request = new VideoRequest("Indian rivers", 3, "hi", "easy", false, null);
		List<GkQuestion> questions = generator.generate(request, "", System.out::println);
		questions.forEach(System.out::println);
		assertThat(questions).isNotEmpty();
		assertThat(questions.get(0).question()).containsPattern("[\\u0900-\\u097F]");
	}

	@Test
	void writesWellKnownCandidatesForAReview() {
		VideoRequest request = new VideoRequest("Indian geography", 5, "en", "medium", false, null);
		String sources = generator.research(request, System.out::println);
		List<GkQuestion> questions = generator.generate(request, sources, 8, System.out::println);
		questions.forEach(q -> System.out.println("[" + q.difficulty() + ", familiarity " + q.familiarity() + "] "
				+ q.question() + " -> " + q.answer() + "  " + q.options()));
		assertThat(questions).isNotEmpty();
	}

	@Test
	void writesSourcedQuestionsFromWebSearch() {
		VideoRequest request = new VideoRequest("anthropic company", 5, "en", "medium", false, null);
		String sources = generator.research(request, System.out::println);
		List<GkQuestion> questions = generator.generate(request, sources, System.out::println);
		questions.forEach(System.out::println);
		assertThat(questions).isNotEmpty();
	}

}
