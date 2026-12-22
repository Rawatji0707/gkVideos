package com.gkvideos.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.gkvideos.web.ChatController.Details;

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
	void treatsNullStringsAsMissing() {
		Details details = ChatController.parse("{\"topic\":\"null\",\"language\":\"\"}");
		assertThat(details.topic()).isNull();
		assertThat(details.language()).isNull();
	}

}
