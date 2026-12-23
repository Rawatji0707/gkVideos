package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gkvideos.tools.TavilyTools;
import com.gkvideos.video.QuestionGenerator.AnglePlan;
import com.gkvideos.video.QuestionGenerator.DraftQuestion;
import com.gkvideos.video.QuestionGenerator.DraftSet;
import com.gkvideos.video.QuestionGenerator.Judgment;
import com.gkvideos.video.QuestionGenerator.JudgmentSet;
import com.gkvideos.video.QuestionGenerator.PlannedAngle;
import com.gkvideos.video.QuestionGenerator.ScoredQuestion;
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
		assertThat(valid.get(0).answer()).isEqualTo("New Delhi");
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
	void answersTheSourcesDoNotMentionGoToTheFactCheck() {
		GkQuestion right = new GkQuestion("Founding year of Anthropic?", List.of("2018", "2021", "2023", "2024"), 1, "");
		GkQuestion famous = new GkQuestion("Capital of France?", List.of("Paris", "Rome", "Oslo", "Lima"), 0, "");
		GkQuestion skipped = new GkQuestion("Capital of Peru?", List.of("Lima", "Quito", "Cusco", "Bogota"), 0, "");
		VerdictSet verdicts = new VerdictSet(List.of(new Verdict(1, true, "2021", "founded in 2021"),
				new Verdict(2, false, "", "")));
		List<String> problems = new ArrayList<>();
		List<GkQuestion> unstated = new ArrayList<>();

		List<GkQuestion> kept = QuestionGenerator.applyVerdicts(List.of(right, famous, skipped), verdicts, problems,
				new ArrayList<>(), unstated);

		assertThat(kept).containsExactly(right);
		assertThat(unstated).containsExactly(famous, skipped);
		assertThat(problems).isEmpty();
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
	void parsesAnglesAndResolvesPerAngleVerificationContexts() {
		AnglePlan plan = QuestionGenerator.parseAngles("""
				{"angles":[
				  {"angle":"Longest coastline state","query":"Coastline of India","difficulty":"easy"},
				  {"angle":"longest coastline state!","query":"other query","difficulty":"easy"},
				  {"angle":"Pink City nickname","query":"Jaipur Pink City","difficulty":"medium"}
				]}""");
		List<PlannedAngle> cleaned = QuestionGenerator.cleanAngles(plan, 5);
		assertThat(cleaned).extracting(PlannedAngle::angle)
			.containsExactly("Longest coastline state", "Pink City nickname");

		String sources = """
				[A1] Angle: Longest coastline state (difficulty: easy)
				Source: Coastline of India (https://en.wikipedia.org/wiki/Coastline_of_India)
				Gujarat has the longest coastline among Indian states.

				[A2] Angle: Pink City nickname (difficulty: medium)
				Source: Jaipur (https://en.wikipedia.org/wiki/Jaipur)
				Jaipur is famously known as the Pink City of India.""";
		Map<String, String> blocks = QuestionGenerator.parseAngleBlocks(sources);
		assertThat(blocks).containsOnlyKeys("A1", "A2");

		GkQuestion pinkCity = new GkQuestion("Which city is known as the Pink City?",
				List.of("Jaipur", "Udaipur", "Jodhpur", "Agra"), 0, "");
		assertThat(QuestionGenerator.resolveAngleContext("A2", pinkCity, blocks)).contains("Jaipur is famously known");
		// Even if the writer cited A1 by mistake, A2 is included because it names Jaipur.
		assertThat(QuestionGenerator.resolveAngleContext("A1", pinkCity, blocks)).contains("Jaipur is famously known");
		assertThat(QuestionGenerator.verifyAnglesPrompt(List.of(pinkCity), List.of(blocks.get("A2"))))
			.contains("SOURCE for Question 1:\n[A2] Angle: Pink City nickname");
	}

	@Test
	void judgeOverridesOptimisticScoresDropsObscureQuestionsAndBalancesSelection() {
		GkQuestion easy = new GkQuestion("Pink City?", List.of("Jaipur", "Agra", "Pune", "Goa"), 0, "", null, "medium", 4);
		GkQuestion obscure = new GkQuestion("Apex at Ratnapuri?", List.of("Satpura", "Vindhya", "Deccan", "Malwa"), 0,
				"", null, "hard", 4);
		GkQuestion badOpts = new GkQuestion("Largest state?", List.of("Rajasthan", "1947", "Tagore", "Blue"), 0, "",
				null, "easy", 5);
		GkQuestion hard1 = new GkQuestion("Second highest peak in India?",
				List.of("Nanda Devi", "Kamet", "Trisul", "K2"), 0, "", null, "hard", 4);
		GkQuestion hard2 = new GkQuestion("Deepest river gorge in India?",
				List.of("Brahmaputra", "Indus", "Sutlej", "Kosi"), 1, "", null, "hard", 4);
		GkQuestion med1 = new GkQuestion("Land of Five Rivers?", List.of("Punjab", "Haryana", "Bihar", "Assam"), 0, "",
				null, "medium", 4);
		GkQuestion med2 = new GkQuestion("Longest coastline?", List.of("Gujarat", "Kerala", "Goa", "Odisha"), 0, "",
				null, "easy", 5);

		JudgmentSet judgments = QuestionGenerator.parseJudgments("""
				{"judgments":[
				  {"number":1,"familiarity":5,"engagement":5,"distractors":4,"difficulty":"easy","reason":"iconic"},
				  {"number":2,"familiarity":1,"engagement":2,"distractors":3,"difficulty":"hard","reason":"obscure textbook line"},
				  {"number":3,"familiarity":5,"engagement":4,"distractors":1,"difficulty":"easy","reason":"mismatched options"},
				  {"number":4,"familiarity":3,"engagement":5,"distractors":5,"difficulty":"hard","reason":"great hard finisher"},
				  {"number":5,"familiarity":3,"engagement":5,"distractors":4,"difficulty":"hard","reason":"tricky"},
				  {"number":6,"familiarity":4,"engagement":4,"distractors":4,"difficulty":"medium","reason":"solid"},
				  {"number":7,"familiarity":5,"engagement":4,"distractors":4,"difficulty":"easy","reason":"well known"}
				]}""");
		List<String> problems = new ArrayList<>();
		List<String> lines = new ArrayList<>();
		List<ScoredQuestion> scored = QuestionGenerator.applyJudgments(
				List.of(easy, obscure, badOpts, hard1, hard2, med1, med2), judgments, problems, lines);

		assertThat(problems).hasSize(2);
		assertThat(problems.get(0)).contains("too obscure");
		assertThat(problems.get(1)).contains("weak wording or wrong options");
		assertThat(scored).hasSize(5);
		assertThat(scored.get(0).question().familiarity()).isEqualTo(5);
		assertThat(scored.get(0).question().difficulty()).isEqualTo("easy");

		// Selecting 4 medium questions (mix: 2 easy, 1 medium, 1 hard -> maxHard = 1) keeps 3 easy/medium + 1 hard.
		List<GkQuestion> best4 = QuestionGenerator.selectBest(scored, 4, "medium");
		assertThat(best4).hasSize(4);
		assertThat(best4.stream().filter(q -> "hard".equals(q.difficulty())).count()).isEqualTo(1);
		assertThat(best4).extracting(GkQuestion::question)
			.contains("Pink City?", "Second highest peak in India?", "Land of Five Rivers?", "Longest coastline?");
	}

	@Test
	void rejectsAlternateSpellingOptionsWithoutRejectingCloseYearsOrStates() {
		assertThat(QuestionGenerator
			.hasNearDuplicateOptions(List.of("Kanchenjunga", "Kangchenjunga", "Nanda Devi", "Mount Everest"))).isTrue();
		assertThat(QuestionGenerator
			.hasNearDuplicateOptions(List.of("Madhya Pradesh", "Andhra Pradesh", "Uttar Pradesh", "Rajasthan")))
			.isFalse();
		assertThat(QuestionGenerator.hasNearDuplicateOptions(List.of("1947", "1948", "1950", "1952"))).isFalse();
	}

	@Test
	void reportsMissingQuestions() {
		List<String> problems = new ArrayList<>();
		assertThat(QuestionGenerator.validate(null, problems)).isEmpty();
		assertThat(problems).containsExactly("no questions were returned");
	}

}
