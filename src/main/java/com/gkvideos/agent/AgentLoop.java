package com.gkvideos.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

/**
 * Runs a tool-using conversation where this class, not the framework, executes every tool
 * call. Spring AI 2.x chat models only return the requested tool calls, so each call is
 * checked against a {@link ToolPolicy} before it runs.
 */
@Component
public class AgentLoop {

	private static final Logger log = LoggerFactory.getLogger(AgentLoop.class);

	public AgentResult run(String agentName, ChatModel model, List<Message> messages, List<ToolCallback> tools,
			ToolPolicy policy, Consumer<String> progress) {
		Map<String, ToolCallback> byName = tools.stream()
			.filter(tool -> policy.allowedTools().contains(tool.getToolDefinition().name()))
			.collect(Collectors.toMap(tool -> tool.getToolDefinition().name(), Function.identity()));
		ToolCallingChatOptions options = ((ToolCallingChatOptions) model.getDefaultOptions()).mutate()
			.toolCallbacks(List.copyOf(byName.values()))
			.build();

		List<Message> history = new ArrayList<>(messages);
		List<ToolCallRecord> calls = new ArrayList<>();
		for (int step = 1; step <= policy.maxSteps(); step++) {
			ChatResponse response = model.call(new Prompt(history, options));
			AssistantMessage output = response.getResult().getOutput();
			history.add(forHistory(output));
			if (!output.hasToolCalls()) {
				return new AgentResult(output.getText(), step, calls, false);
			}

			List<ToolResponseMessage.ToolResponse> responses = new ArrayList<>();
			for (AssistantMessage.ToolCall call : output.getToolCalls()) {
				ToolCallRecord record = execute(agentName, call, byName, policy);
				calls.add(record);
				progress.accept(record.summary());
				responses.add(new ToolResponseMessage.ToolResponse(call.id(), call.name(), record.result()));
			}
			history.add(ToolResponseMessage.builder().responses(responses).build());
		}
		log.warn("[{}] stopped after reaching the limit of {} steps", agentName, policy.maxSteps());
		return new AgentResult(null, policy.maxSteps(), calls, true);
	}

	/**
	 * Keeps only the text and tool calls of a reply. Groq rejects requests whose assistant
	 * messages carry the model's reasoning (reasoning_content), which Spring AI would send back.
	 */
	static AssistantMessage forHistory(AssistantMessage output) {
		return AssistantMessage.builder()
			.content(output.getText())
			.toolCalls(output.getToolCalls())
			.build();
	}

	private ToolCallRecord execute(String agentName, AssistantMessage.ToolCall call, Map<String, ToolCallback> byName,
			ToolPolicy policy) {
		ToolPolicy.Decision decision = policy.check(call.name(), call.arguments());
		if (!decision.allowed()) {
			log.info("[{}] denied {} {}: {}", agentName, call.name(), call.arguments(), decision.reason());
			return new ToolCallRecord(call.name(), call.arguments(), false, "DENIED: " + decision.reason(), 0);
		}
		long start = System.currentTimeMillis();
		String result;
		try {
			result = byName.get(call.name()).call(call.arguments());
		}
		catch (RuntimeException ex) {
			result = "ERROR: " + ex.getMessage();
		}
		long elapsed = System.currentTimeMillis() - start;
		if (result != null && result.length() > policy.maxResultChars()) {
			result = result.substring(0, policy.maxResultChars()) + " ...[truncated]";
		}
		log.info("[{}] ran {} {} in {} ms, {} chars", agentName, call.name(), call.arguments(), elapsed,
				result == null ? 0 : result.length());
		return new ToolCallRecord(call.name(), call.arguments(), true, result, elapsed);
	}

	public record AgentResult(String finalText, int steps, List<ToolCallRecord> calls, boolean limitReached) {
	}

	public record ToolCallRecord(String tool, String arguments, boolean allowed, String result, long elapsedMs) {

		public String summary() {
			return (allowed ? "Tool " : "Blocked tool ") + tool + " " + arguments;
		}
	}

}
