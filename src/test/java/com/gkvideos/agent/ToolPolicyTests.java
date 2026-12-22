package com.gkvideos.agent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ToolPolicyTests {

	@Test
	void refusesUnknownToolsAndBadArguments() {
		ToolPolicy policy = ToolPolicy.builder()
			.allow("search", 2, args -> args.path("query").asString("").isBlank() ? "query is required" : null)
			.build();

		assertThat(policy.check("delete", "{}").allowed()).isFalse();
		assertThat(policy.check("search", "not json").allowed()).isFalse();
		assertThat(policy.check("search", "{}").reason()).isEqualTo("query is required");
	}

	@Test
	void enforcesLimitsAndDuplicates() {
		ToolPolicy policy = ToolPolicy.builder()
			.allow("search", 2, ToolPolicy.ArgValidator.ANY)
			.allowRepeatable("wait", 3, ToolPolicy.ArgValidator.ANY)
			.build();

		assertThat(policy.check("search", "{\"query\":\"a\"}").allowed()).isTrue();
		assertThat(policy.check("search", "{\"query\":\"a\"}").allowed()).isFalse();
		assertThat(policy.check("search", "{\"query\":\"b\"}").allowed()).isTrue();
		assertThat(policy.check("search", "{\"query\":\"c\"}").allowed()).isFalse();
		assertThat(policy.check("wait", "{}").allowed()).isTrue();
		assertThat(policy.check("wait", "{}").allowed()).isTrue();
	}

	@Test
	void enforcesToolOrder() {
		ToolPolicy policy = ToolPolicy.builder()
			.allow("open", 1, ToolPolicy.ArgValidator.ANY)
			.allow("click", 1, ToolPolicy.ArgValidator.ANY)
			.after("click", "open")
			.build();

		assertThat(policy.check("click", "{}").reason()).isEqualTo("Call 'open' before 'click'");
		assertThat(policy.check("open", "{}").allowed()).isTrue();
		assertThat(policy.check("click", "{}").allowed()).isTrue();
	}

}
