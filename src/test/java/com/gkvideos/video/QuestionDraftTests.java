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
	void difficultyIsNormalisedAndUnknownValuesAreDropped() {
		String reply = """
				[{"question":"Capital of India?","options":["Delhi","Mumbai","Pune","Agra"],
				  "correctAnswer":"Delhi","explanation":"","difficulty":" Hard "},
				 {"question":"Capital of Peru?","options":["Lima","Quito","Cusco","Bogota"],
				  "correctAnswer":"Lima","explanation":"","difficulty":"tricky"},
				 {"question":"Capital of Chad?","options":["N'Djamena","Abuja","Niamey","Bamako"],
				  "correctAnswer":"N'Djamena","explanation":""}]""";
		List<String> problems = new ArrayList<>();
		List<GkQuestion> questions = QuestionGenerator.validate(QuestionGenerator.parse(reply), problems);

		assertThat(questions).extracting(GkQuestion::difficulty).containsExactly("hard", null, null);
		assertThat(questions).extracting(GkQuestion::difficultyRank).containsExactly(2, 1, 1);
	}

	@Test
	void revisionPromptCarriesTheRequestAndQuestionsToAvoid() {
		VideoRequest request = new VideoRequest("Rivers", 5, "en", "easy", false, null);
		String prompt = QuestionGenerator.userPrompt(request, 1, "",
				List.of(new GkQuestion("Longest river?", List.of("Ganga", "Yamuna", "Godavari", "Kaveri"), 0, "")),
				List.of(), "a harder question about dams");

		assertThat(prompt).contains("Number of questions: 1")
			.contains("The reviewer asked for: a harder question about dams")
			.contains("do not repeat:\n- Longest river?");
	}

	@Test
	void obscureQuestionsAreRejectedAndFamiliarityIsKept() {
		String reply = """
				[{"question":"Capital of India?","options":["Delhi","Mumbai","Pune","Agra"],
				  "correctAnswer":"Delhi","explanation":"","difficulty":"easy","familiarity":5},
				 {"question":"Year the Sarkaria Commission reported?","options":["1988","1983","1990","1979"],
				  "correctAnswer":"1988","explanation":"","difficulty":"medium","familiarity":2},
				 {"question":"Highest peak in India?","options":["Kangchenjunga","Nanda Devi","K2","Kamet"],
				  "correctAnswer":"Kangchenjunga","explanation":"","difficulty":"hard","familiarity":3},
				 {"question":"Smallest state of India by area?","options":["Goa","Sikkim","Tripura","Kerala"],
				  "correctAnswer":"Goa","explanation":"","difficulty":"medium","familiarity":9}]""";
		List<String> problems = new ArrayList<>();
		List<GkQuestion> questions = QuestionGenerator.validate(QuestionGenerator.parse(reply), problems);

		assertThat(questions).extracting(GkQuestion::question)
			.containsExactly("Capital of India?", "Highest peak in India?", "Smallest state of India by area?");
		assertThat(questions).extracting(GkQuestion::familiarity).containsExactly(5, 3, null);
		assertThat(questions.get(2).familiarityScore()).isEqualTo(3);
		assertThat(problems).singleElement().asString().contains("too obscure");
	}

	@Test
	void difficultyMixIsMostlyAnswerableWithAHardFinish() {
		assertThat(QuestionGenerator.difficultyMix("medium", 5)).containsExactly(2, 2, 1);
		assertThat(QuestionGenerator.difficultyMix("medium", 8)).containsExactly(3, 3, 2);
		assertThat(QuestionGenerator.difficultyMix("easy", 5)).containsExactly(3, 1, 1);
		assertThat(QuestionGenerator.difficultyMix("hard", 5)).containsExactly(1, 2, 2);
		assertThat(QuestionGenerator.difficultyMix("medium", 1)).containsExactly(0, 1, 0);
		assertThat(QuestionGenerator.difficultyMix("easy", 2)).containsExactly(1, 1, 0);
		VideoRequest request = new VideoRequest("Rivers", 5, "en", "medium", false, null);
		assertThat(QuestionGenerator.userPrompt(request, 5, "", List.of(), List.of(), null))
			.contains("Difficulty: medium (mix: 2 easy, 2 medium, 1 hard)");
	}

	@Test
	void correctAnswerIsNotAlwaysTheFirstOption() {
		String question = """
				{"question":"Capital of India number %d?","options":["Delhi","Mumbai","Pune","Agra"],
				 "correctAnswer":"Delhi","explanation":""}""";
		StringBuilder reply = new StringBuilder("[");
		for (int i = 0; i < 40; i++) {
			reply.append(i > 0 ? "," : "").append(question.formatted(i));
		}
		List<GkQuestion> questions = QuestionGenerator.validate(QuestionGenerator.parse(reply.append(']').toString()),
				new ArrayList<>());

		assertThat(questions).hasSize(40).allSatisfy(q -> {
			assertThat(q.options()).containsExactlyInAnyOrder("Delhi", "Mumbai", "Pune", "Agra");
			assertThat(q.answer()).isEqualTo("Delhi");
		});
		assertThat(questions).extracting(GkQuestion::answerIndex).containsAnyOf(1, 2, 3);
		for (int i = 1; i < questions.size(); i++) {
			assertThat(questions.get(i).answerIndex()).isNotEqualTo(questions.get(i - 1).answerIndex());
		}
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
