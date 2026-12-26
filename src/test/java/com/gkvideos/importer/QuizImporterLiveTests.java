package com.gkvideos.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Converts the Ganesh paste with the configured import models; enable with -Dlive=true. */
@SpringBootTest
@EnabledIfSystemProperty(named = "live", matches = "true")
class QuizImporterLiveTests {

	@Autowired
	QuizImporter importer;

	@Test
	void convertsTheHindiGaneshQuizWithoutChangingIt() throws IOException {
		String paste;
		try (InputStream in = getClass().getResourceAsStream("/import/ganesh-quiz.txt")) {
			paste = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}

		QuizImporter.Result result = importer.convert(paste);

		result.questions().forEach(q -> System.out.println(q.question() + " -> " + q.answer()));
		System.out.println("topic: " + result.topic() + ", problems: " + result.problems());
		assertThat(result.questions()).hasSize(10);
		assertThat(result.problems()).isEmpty();
	}

}
