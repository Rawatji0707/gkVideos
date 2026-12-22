package com.gkvideos.agent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Decides, per tool call, whether the model may run it. One policy instance is used for
 * one agent run because it keeps call counts and the set of calls already made.
 */
public final class ToolPolicy {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final Map<String, Rule> rules;

	private final Map<String, Set<String>> prerequisites;

	private final int maxSteps;

	private final int maxResultChars;

	private final Map<String, Integer> callCounts = new HashMap<>();

	private final Set<String> seenCalls = new HashSet<>();

	private ToolPolicy(Builder builder) {
		this.rules = Map.copyOf(builder.rules);
		this.prerequisites = Map.copyOf(builder.prerequisites);
		this.maxSteps = builder.maxSteps;
		this.maxResultChars = builder.maxResultChars;
	}

	public static Builder builder() {
		return new Builder();
	}

	public int maxSteps() {
		return maxSteps;
	}

	public int maxResultChars() {
		return maxResultChars;
	}

	public Set<String> allowedTools() {
		return rules.keySet();
	}

	public Decision check(String toolName, String argumentsJson) {
		Rule rule = rules.get(toolName);
		if (rule == null) {
			return Decision.deny("Tool '" + toolName + "' is not allowed in this step. Allowed: " + rules.keySet());
		}
		JsonNode args;
		try {
			args = (argumentsJson == null || argumentsJson.isBlank()) ? JSON.createObjectNode()
					: JSON.readTree(argumentsJson);
		}
		catch (RuntimeException ex) {
			return Decision.deny("Arguments are not valid JSON");
		}
		for (String prerequisite : prerequisites.getOrDefault(toolName, Set.of())) {
			if (callCount(prerequisite) == 0) {
				return Decision.deny("Call '" + prerequisite + "' before '" + toolName + "'");
			}
		}
		int count = callCounts.getOrDefault(toolName, 0);
		if (count >= rule.maxCalls()) {
			return Decision.deny("Tool '" + toolName + "' already used " + count + " times, the limit for this step");
		}
		String key = toolName + args;
		if (!rule.repeatable() && seenCalls.contains(key)) {
			return Decision.deny("Same call was already made; use the earlier result");
		}
		String problem = rule.validator().apply(args);
		if (problem != null) {
			return Decision.deny(problem);
		}
		callCounts.put(toolName, count + 1);
		seenCalls.add(key);
		return Decision.allow();
	}

	public int callCount(String toolName) {
		return callCounts.getOrDefault(toolName, 0);
	}

	/** Returns null when the arguments are acceptable, otherwise the reason for refusing. */
	public interface ArgValidator extends Function<JsonNode, String> {

		ArgValidator ANY = args -> null;

	}

	public record Decision(boolean allowed, String reason) {

		static Decision allow() {
			return new Decision(true, null);
		}

		static Decision deny(String reason) {
			return new Decision(false, reason);
		}
	}

	private record Rule(int maxCalls, boolean repeatable, ArgValidator validator) {
	}

	public static final class Builder {

		private final Map<String, Rule> rules = new LinkedHashMap<>();

		private final Map<String, Set<String>> prerequisites = new HashMap<>();

		private int maxSteps = 4;

		private int maxResultChars = 4000;

		public Builder allow(String toolName, int maxCalls, ArgValidator validator) {
			rules.put(toolName, new Rule(maxCalls, false, validator));
			return this;
		}

		/** Allows the same call to be repeated, for polling tools such as waits. */
		public Builder allowRepeatable(String toolName, int maxCalls, ArgValidator validator) {
			rules.put(toolName, new Rule(maxCalls, true, validator));
			return this;
		}

		/** Refuses {@code toolName} until each prerequisite tool has been allowed at least once. */
		public Builder after(String toolName, String... prerequisiteTools) {
			prerequisites.put(toolName, Set.of(prerequisiteTools));
			return this;
		}

		public Builder maxSteps(int maxSteps) {
			this.maxSteps = maxSteps;
			return this;
		}

		public Builder maxResultChars(int maxResultChars) {
			this.maxResultChars = maxResultChars;
			return this;
		}

		public ToolPolicy build() {
			return new ToolPolicy(this);
		}
	}

}
