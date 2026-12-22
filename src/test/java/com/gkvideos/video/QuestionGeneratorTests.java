package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gkvideos.tools.TavilyTools;
import com.gkvideos.video.QuestionGenerator.DraftQuestion;
import com.gkvideos.video.QuestionGenerator.DraftSet;
import com.gkvideos.video.QuestionGenerator.Verdict;
import com.gkvideos.video.QuestionGenerator.VerdictSet;

class QuestionGeneratorTests {

	private static DraftQuestion draft(String question, List<String> options, String answer, String explanation) {
		return new DraftQuestion(question, options, answer, explanation, "S1");
	}

	@Test
	void keepsOnlyValidQuestions() {
		DraftQuestion good = draft("Capital of India?", List.of("Mumbai", "New Delhi", "Pune", "Agra"), "New Delhi",
				"New Delhi is the capital.");
		DraftQuestion threeOptions = draft("Largest ocean?", List.of("Pacific", "Indian", "Arctic"), "Pacific", "");
		DraftQuestion unknownAnswer = draft("Smallest planet?", List.of("Mercury", "Mars", "Venus", "Earth"), "Pluto",
				"");
		DraftQuestion duplicateOptions = draft("Red planet?", List.of("Mars", "mars", "Venus", "Earth"), "Mars", "");
		DraftQuestion repeated = draft("capital of india?", List.of("Mumbai", "New Delhi", "Pune", "Agra"),
				"New Delhi", "");

		List<String> problems = new ArrayList<>();
		List<GkQuestion> valid = QuestionGenerator.validate(
				new DraftSet(List.of(good, threeOptions, unknownAnswer, duplicateOptions, repeated)), problems);

		assertThat(valid).extracting(GkQuestion::question).containsExactly("Capital of India?");
		assertThat(valid.get(0).answerIndex()).isEqualTo(1);
		assertThat(problems).hasSize(4);
	}

	@Test
	void findsTheAnswerPositionFromItsText() {
		List<String> options = List.of("New York City", "London, UK", "San Francisco, California", "Toronto, Canada");

		assertThat(QuestionGenerator.resolveAnswer(options, "San Francisco, California")).isEqualTo(2);
		assertThat(QuestionGenerator.resolveAnswer(options, "C) San Francisco, California")).isEqualTo(2);
		assertThat(QuestionGenerator.resolveAnswer(options, "san francisco california.")).isEqualTo(2);
		assertThat(QuestionGenerator.resolveAnswer(options, "B")).isEqualTo(1);
		assertThat(QuestionGenerator.resolveAnswer(options, "Paris")).isEqualTo(-1);
	}

	@Test
	void rejectsAnExplanationThatSupportsAnotherOption() {
		DraftQuestion wrongMark = draft("When did Anthropic launch its first major model, Claude?",
				List.of("January 2022", "February 2023", "March 2024", "June 2021"), "March 2024",
				"Anthropic launched its first major model, Claude, in February 2023.");
		List<String> problems = new ArrayList<>();

		assertThat(QuestionGenerator.validate(new DraftSet(List.of(wrongMark)), problems)).isEmpty();
		assertThat(problems).singleElement().asString().contains("February 2023");
	}

	@Test
	void keepsOnlyQuestionsTheSourcesConfirm() {
		GkQuestion right = new GkQuestion("Founding year of Anthropic?", List.of("2018", "2021", "2023", "2024"), 1, "");
		GkQuestion wrong = new GkQuestion("Dario Amodei's role before Anthropic?",
				List.of("CEO of DeepMind", "VP of Research at OpenAI", "Founder of Google Brain", "Director at Amazon"),
				0, "");
		GkQuestion unsupported = new GkQuestion("Anthropic's first office city?",
				List.of("Paris", "Rome", "Oslo", "Lima"), 0, "");
		VerdictSet verdicts = new VerdictSet(List.of(new Verdict(1, true, "2021", "founded in 2021"),
				new Verdict(2, true, "VP of Research at OpenAI", "OpenAI's vice president of research"),
				new Verdict(3, false, "", "")));
		List<String> problems = new ArrayList<>();
		List<String> lines = new ArrayList<>();

		List<GkQuestion> kept = QuestionGenerator.applyVerdicts(List.of(right, wrong, unsupported), verdicts, problems,
				lines);

		assertThat(kept).containsExactly(right);
		assertThat(problems).hasSize(2);
		assertThat(problems.get(0)).contains("VP of Research at OpenAI");
		assertThat(lines.get(1)).startsWith("REJECTED");
	}

	@Test
	void numbersSourcesAndRespectsTheSizeLimit() {
		List<TavilyTools.SearchHit> hits = List.of(new TavilyTools.SearchHit("A", "https://a", "x".repeat(100)),
				new TavilyTools.SearchHit("B", "https://b", "y".repeat(100)),
				new TavilyTools.SearchHit("C", "https://c", "z".repeat(100)));

		String sources = QuestionGenerator.formatSources(hits, 260);

		assertThat(sources).contains("[S1] A", "[S2] B").doesNotContain("[S3]");
		assertThat(QuestionGenerator.countSources(sources)).isEqualTo(2);
	}

	@Test
	void parsesWrappedArrayAndSingleReplies() {
		String one = "{\"question\":\"Q?\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correctAnswer\":\"c\","
				+ "\"explanation\":\"e\",\"source\":\"S1\"}";

		assertThat(QuestionGenerator.parse("```json\n{\"questions\":[" + one + "]}\n```").questions()).hasSize(1);
		assertThat(QuestionGenerator.parse("Here you go: [" + one + "," + one + "]").questions()).hasSize(2);
		assertThat(QuestionGenerator.parse(one).questions().get(0).correctAnswer()).isEqualTo("c");
		assertThat(QuestionGenerator.parseVerdicts("{\"verdicts\":[{\"number\":1,\"supported\":true,"
				+ "\"answer\":\"c\",\"evidence\":\"q\"}]}").verdicts()).hasSize(1);
	}

	@Test
	void reportsMissingQuestions() {
		List<String> problems = new ArrayList<>();
		assertThat(QuestionGenerator.validate(null, problems)).isEmpty();
		assertThat(problems).containsExactly("no questions were returned");
	}

}
