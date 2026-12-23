package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class QuestionDraftTests {

	@Test
	void pictureSuggestionsAreCarriedIntoQuestions() {
		String reply = """
				{"questions":[
				 {"question":"Which country is highlighted on the map?","options":["Brazil","Peru","Chile","Bolivia"],
				  "correctAnswer":"Brazil","explanation":"Brazil is the largest country in South America.",
				  "visual":{"provider":"map","subject":"Brazil","role":"identify","kind":"country","country":"Brazil"}},
				 {"question":"In which year did India become independent?","options":["1947","1950","1942","1919"],
				  "correctAnswer":"1947","explanation":"India became independent in 1947.","visual":null},
				 {"question":"What is the capital of Assam?","options":["Dispur","Shillong","Imphal","Agartala"],
				  "correctAnswer":"Dispur","explanation":"Dispur is the capital of Assam.",
				  "visual":{"provider":"null","subject":"Assam"}}
				]}""";
		List<String> problems = new ArrayList<>();
		List<GkQuestion> questions = QuestionGenerator.validate(QuestionGenerator.parse(reply), problems);

		assertThat(problems).isEmpty();
		assertThat(questions).hasSize(3);
		QuestionVisual visual = questions.get(0).visual();
		assertThat(visual.provider()).isEqualTo("map");
		assertThat(visual.identify()).isTrue();
		assertThat(visual.kind()).isEqualTo("country");
		assertThat(visual.resolved()).isNull();
		assertThat(questions.get(1).visual()).isNull();
		assertThat(questions.get(2).visual()).isNull();
	}

	@Test
	void questionsAboutTheSourcesAreRejected() {
		String reply = """
				[{"question":"Which country is an exotic country in Level 2 of the Maps of All Countries Geo-Quiz App?",
				  "options":["Netherlands","Maldives","New Zealand","Spain"],"correctAnswer":"Maldives","explanation":""},
				 {"question":"According to the article, which map is best for beginners?",
				  "options":["Political","Physical","Blank","Relief"],"correctAnswer":"Political","explanation":""},
				 {"question":"What is the source of the river Ganga?",
				  "options":["Gangotri Glacier","Yamunotri","Kailash","Amarkantak"],"correctAnswer":"Gangotri Glacier",
				  "explanation":"The Ganga rises at the Gangotri Glacier."}]""";
		List<String> problems = new ArrayList<>();
		List<GkQuestion> questions = QuestionGenerator.validate(QuestionGenerator.parse(reply), problems);

		assertThat(questions).extracting(GkQuestion::question).containsExactly("What is the source of the river Ganga?");
		assertThat(problems).hasSize(2).allMatch(p -> p.contains("about the sources"));
	}

}
