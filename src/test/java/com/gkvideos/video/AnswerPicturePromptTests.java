package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.gkvideos.video.AnswerPicturePrompt.Kind;

class AnswerPicturePromptTests {

	private static GkQuestion q(String question, String answer, String explanation) {
		return new GkQuestion(question, List.of(answer, "Other one", "Third", "Fourth"), 0, explanation);
	}

	@Test
	void picksAStyleThatSuitsTheAnswer() {
		assertThat(AnswerPicturePrompt.kindOf(q("Which Indian lake was formed by a meteorite impact?", "Lonar Lake", "")))
			.isEqualTo(Kind.PLACE);
		assertThat(AnswerPicturePrompt.kindOf(q("Who wrote the national anthem of India?", "Rabindranath Tagore", "")))
			.isEqualTo(Kind.PERSON);
		assertThat(AnswerPicturePrompt.kindOf(q("Which animal is the national animal of India?", "Bengal tiger", "")))
			.isEqualTo(Kind.LIVING);
		assertThat(AnswerPicturePrompt.kindOf(q("The Battle of Plassey was fought in which year?", "1757", "")))
			.isEqualTo(Kind.HISTORY);
		assertThat(AnswerPicturePrompt.kindOf(q("किस मंदिर में हवा में लटकता स्तंभ है?", "लेपाक्षी मंदिर", "")))
			.isEqualTo(Kind.PLACE);
		assertThat(AnswerPicturePrompt.kindOf(q("Which spacecraft landed near the Moon's south pole?", "Chandrayaan-3", "")))
			.isEqualTo(Kind.OTHER);
	}

	@Test
	void promptDescribesTheAnswerAndTheCardRules() {
		String prompt = AnswerPicturePrompt.of(q("Which Indian lake was formed by a meteorite impact?", "Lonar Lake",
				"Located in Maharashtra, Lonar Lake was created when a meteorite struck the Earth. It is very old."));

		assertThat(prompt).startsWith("Create one image of Lonar Lake")
			.contains("Correct answer: Lonar Lake")
			.contains("Fact to bring to life: Located in Maharashtra, Lonar Lake was created when a meteorite struck the Earth.")
			.doesNotContain("It is very old")
			.contains("travel-photography", "landscape 4:3", "true to the real place")
			.contains("Do not include: any text, letters, numbers");
	}

	@Test
	void realPeopleArePaintedNotPhotographed() {
		String prompt = AnswerPicturePrompt.of(q("Who is known as the Missile Man of India?", "A. P. J. Abdul Kalam", ""));

		assertThat(prompt).contains("painted illustration", "not a photograph", "photorealistic likeness")
			.doesNotContain("Fact to bring to life");
	}

	@Test
	void hindiAnswersUseTheEnglishMapNameAndSayTheQuizIsInHindi() {
		GkQuestion question = q("किस झील का निर्माण उल्कापिंड से हुआ?", "लोनार झील", "")
			.withAnswerMap(new AnswerMap("landmark", "Lonar Lake", List.of(), "India"));

		assertThat(AnswerPicturePrompt.of(question)).startsWith("Create one image of Lonar Lake")
			.contains("Correct answer: लोनार झील", "The quiz is in Hindi");
	}

}
