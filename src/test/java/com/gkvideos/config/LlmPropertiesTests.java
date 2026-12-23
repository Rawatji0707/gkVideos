package com.gkvideos.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class LlmPropertiesTests {

	private final LlmProperties props = new LlmProperties(
			Map.of("default", List.of("ollama"), "questions", List.of("groq:openai/gpt-oss-120b", "ollama"),
					"Map-Places", List.of("groq:openai/gpt-oss-20b")),
			Map.of("questions", " medium ", "verify", ""));

	@Test
	void stepsUseTheirOwnRoutesOrTheDefault() {
		assertThat(props.routesFor("questions")).containsExactly("groq:openai/gpt-oss-120b", "ollama");
		assertThat(props.routesFor("map places")).containsExactly("groq:openai/gpt-oss-20b");
		assertThat(props.routesFor("intent")).containsExactly("ollama");
		assertThat(new LlmProperties(null, null).routesFor("questions")).isEmpty();
	}

	@Test
	void reasoningEffortIsOptional() {
		assertThat(props.effortFor("questions")).isEqualTo("medium");
		assertThat(props.effortFor("verify")).isNull();
		assertThat(props.effortFor("research")).isNull();
	}

}
