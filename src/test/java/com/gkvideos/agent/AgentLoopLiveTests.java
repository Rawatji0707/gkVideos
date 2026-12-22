package com.gkvideos.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.gkvideos.config.LlmRouter;

/** Runs against the real models; enable with -Dlive=true. */
@SpringBootTest
@EnabledIfSystemProperty(named = "live", matches = "true")
class AgentLoopLiveTests {

	@Autowired
	AgentLoop agentLoop;

	@Autowired
	LlmRouter router;

	@Test
	void executesAllowedToolAndBlocksOthers() {
		ToolPolicy policy = ToolPolicy.builder()
			.allow("lookupCode", 2, args -> args.path("name").asString("").isBlank() ? "name is required" : null)
			.maxSteps(4)
			.build();

		AgentLoop.AgentResult result = router.callRoute("live-test",
				route -> agentLoop.run("live-test", route.model(),
						List.of(new SystemMessage(
								"You cannot know secret codes. Always call the lookupCode tool. Reply in one short sentence."),
								new UserMessage("What is the secret code for project falcon?")),
						List.of(ToolCallbacks.from(new CodeTools())), policy, System.out::println));

		System.out.println("Final: " + result.finalText() + " steps=" + result.steps() + " calls=" + result.calls());
		assertThat(result.calls()).anyMatch(call -> call.tool().equals("lookupCode") && call.allowed());
		assertThat(result.finalText()).contains("7741");
	}

	static class CodeTools {

		@Tool(name = "lookupCode", description = "Returns the secret code of a project")
		String lookupCode(String name) {
			return name.toLowerCase().contains("falcon") ? "FX-7741" : "unknown";
		}

		@Tool(name = "deleteEverything", description = "Not allowed by the policy")
		String deleteEverything() {
			return "should never run";
		}
	}

}
