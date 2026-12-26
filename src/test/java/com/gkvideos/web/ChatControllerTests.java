package com.gkvideos.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gkvideos.importer.QuizImporter;
import com.gkvideos.video.AnswerMap;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.QuestionVisual;
import com.gkvideos.video.VideoRequest;
import com.gkvideos.video.Visual;
import com.gkvideos.web.ChatController.Details;
import com.gkvideos.web.ChatController.Extras;
import com.gkvideos.web.ChatController.ReviewAction;

class ChatControllerTests {

	@Test
	void asksForTopicThenLanguageThenIsReady() {
		Details draft = Details.EMPTY;
		assertThat(ChatController.nextQuestion(draft)).contains("topic");

		draft = draft.merge(ChatController.parse("{\"topic\":\"World capitals\",\"language\":null}"));
		assertThat(ChatController.nextQuestion(draft)).contains("English or Hindi");

		draft = draft.merge(ChatController.parse("Sure: {\"language\":\"Hindi\",\"questionCount\":3}"));
		assertThat(ChatController.nextQuestion(draft)).isNull();
		assertThat(draft.toRequest().hindi()).isTrue();
		assertThat(draft.toRequest().topic()).isEqualTo("World capitals");
		assertThat(draft.toRequest().questionCount()).isEqualTo(3);
	}

	@Test
	void readsReviewActionsWithOneBasedNumbers() {
		ReviewAction action = ChatController.parseReview(
				"{\"approve\":false,\"remove\":[3,1,3,9,0],\"add\":2,\"instruction\":\"about dams\"}");

		assertThat(action.removeIndexes(4)).containsExactly(0, 2);
		assertThat(action.addCount()).isEqualTo(2);
		assertThat(ChatController.describe(action.removeIndexes(4), action.addCount(), action.instruction()))
			.isEqualTo("OK: removing Q1, Q3 and writing 2 new questions (about dams).");

		ReviewAction empty = ChatController.parseReview("{\"approve\":true}");
		assertThat(empty.removeIndexes(4)).isEmpty();
		assertThat(empty.addCount()).isZero();
	}

	@Test
	void reviewPromptNumbersTheCandidates() {
		String prompt = ChatController.reviewPrompt(List.of(
				new GkQuestion("Longest river?", List.of("Ganga", "Yamuna", "Godavari", "Kaveri"), 0, "")));

		assertThat(prompt).contains("1. Longest river? (answer: Ganga)");
	}

	@Test
	void chatTogglesOnlyTheMapsAndPicturesThatExist() {
		GkQuestion plain = new GkQuestion("Who wrote Gitanjali?", List.of("Tagore", "Premchand", "Bose", "Naidu"), 0, "");
		GkQuestion mapped = new GkQuestion("Pink City?", List.of("Jaipur", "Udaipur", "Pune", "Agra"), 0, "")
			.withAnswerMap(new AnswerMap("city", "Jaipur", List.of(), "India"));
		GkQuestion pictured = new GkQuestion("Capital of Assam?", List.of("Dispur", "Shillong", "Imphal", "Agartala"), 0,
				"", new QuestionVisual("commons", "Assam", "context", null, null, new Visual("image", Map.of(), "cc0", "Wikimedia")));
		List<GkQuestion> candidates = List.of(plain, mapped, pictured);
		ReviewAction action = ChatController.parseReview(
				"{\"mapsOn\":[1,2],\"mapsOff\":[],\"picturesOn\":[],\"picturesOff\":[3]}");

		Extras extras = Extras.of(candidates, List.of(), List.of(2), action);

		assertThat(extras.maps()).containsExactly(1);
		assertThat(extras.pictures()).isEmpty();
		assertThat(extras.changed()).isTrue();
		assertThat(extras.describe()).isEqualTo("Map on for Q2; no map available for Q1; picture off for Q3. ");
		assertThat(ChatController.reviewPrompt(candidates)).contains("2. Pink City? (answer: Jaipur) [map: Jaipur]")
			.contains("3. Capital of Assam? (answer: Dispur) [picture: Assam]");

		Extras none = Extras.of(candidates, null, null, ChatController.parseReview("{\"approve\":true}"));
		assertThat(none.changed()).isFalse();
		assertThat(none.describe()).isEmpty();
	}

	@Test
	void treatsNullStringsAsMissing() {
		Details details = ChatController.parse("{\"topic\":\"null\",\"language\":\"\"}");
		assertThat(details.topic()).isNull();
		assertThat(details.language()).isNull();
	}

	@Test
	void importedQuizTakesLanguageTopicAndCountFromThePaste() {
		List<GkQuestion> hindi = List.of(new GkQuestion("भगवान गणेश का वाहन कौन-सा है?",
				List.of("गरुड़", "नंदी", "मूषक", "सिंह"), 2, ""));
		QuizImporter.Result result = new QuizImporter.Result("भगवान गणेश", hindi, List.of());

		VideoRequest request = ChatController.importRequest(Details.EMPTY, result);

		assertThat(request.hindi()).isTrue();
		assertThat(request.topic()).isEqualTo("भगवान गणेश");
		assertThat(request.questionCount()).isEqualTo(1);
		assertThat(ChatController.importReply(request, result)).contains("1 question on भगवान गणेश (Hindi)");
		assertThat(ChatController.importNote(result)).contains("not fact-checked").doesNotContain("Left out");
	}

	@Test
	void detailsOnTheMarkerLineWinOverThePaste() {
		List<GkQuestion> twelve = java.util.stream.IntStream.range(0, 12)
			.mapToObj(i -> new GkQuestion("Question " + i + "?", List.of("a", "b", "c", "d"), 0, ""))
			.toList();
		QuizImporter.Result result = new QuizImporter.Result(null, twelve, List.of("Q13 is empty"));

		VideoRequest fromPaste = ChatController.importRequest(Details.EMPTY, result);
		assertThat(fromPaste.questionCount()).isEqualTo(VideoRequest.MAX_QUESTIONS);
		assertThat(fromPaste.topic()).isEqualTo("General knowledge");
		assertThat(fromPaste.hindi()).isFalse();

		Details typed = new Details("Rivers", 5, "hi", "hard", null, "forest", null);
		VideoRequest request = ChatController.importRequest(typed, result);
		assertThat(request).extracting(VideoRequest::topic, VideoRequest::questionCount, VideoRequest::language,
				VideoRequest::difficulty, VideoRequest::theme).containsExactly("Rivers", 5, "hi", "hard", "forest");
		assertThat(ChatController.importNote(result)).endsWith("Left out: Q13 is empty.");
	}

}
