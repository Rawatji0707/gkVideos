package com.gkvideos.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.part.ReasoningPart;

class AgentLoopTests {

	@Test
	void historyKeepsToolCallsButDropsReasoning() {
		AssistantMessage.ToolCall call = new AssistantMessage.ToolCall("call-1", "function", "webSearch",
				"{\"query\":\"capitals\"}");
		AssistantMessage reply = AssistantMessage.builder()
			.content("Searching.")
			.reasoning(ReasoningPart.of("I should search for capitals."))
			.properties(Map.of("reasoningContent", "I should search for capitals."))
			.toolCalls(List.of(call))
			.build();

		AssistantMessage kept = AgentLoop.forHistory(reply);

		assertThat(reply.getReasoning()).isNotEmpty();
		assertThat(kept.getReasoning()).isEmpty();
		assertThat(kept.getMetadata()).doesNotContainKey("reasoningContent");
		assertThat(kept.getText()).isEqualTo("Searching.");
		assertThat(kept.getToolCalls()).containsExactly(call);
	}

}
