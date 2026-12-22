package com.gkvideos.config;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sends each model call to Groq first and falls back to local Ollama when Groq is not
 * configured, rate limited (HTTP 429) or otherwise failing.
 */
@Component
public class LlmRouter {

	private static final Logger log = LoggerFactory.getLogger(LlmRouter.class);

	private final List<Route> routes;

	public LlmRouter(OpenAiChatModel groqModel, @Qualifier("groq") ChatClient groqClient,
			@Value("${spring.ai.openai.chat.model}") String groqModelName,
			@Value("${spring.ai.openai.api-key}") String groqApiKey,
			OllamaChatModel ollamaModel, @Qualifier("ollama") ChatClient ollamaClient,
			@Value("${spring.ai.ollama.chat.model}") String ollamaModelName) {
		List<Route> list = new ArrayList<>();
		if (groqApiKey != null && !groqApiKey.isBlank() && !"not-set".equals(groqApiKey)) {
			list.add(new Route("groq:" + groqModelName, groqModel, groqClient));
		}
		else {
			log.warn("GROQ_API_KEY is not set; using only the local Ollama model");
		}
		list.add(new Route("ollama:" + ollamaModelName, ollamaModel, ollamaClient));
		this.routes = List.copyOf(list);
	}

	public List<Route> routes() {
		return routes;
	}

	public <T> T call(String step, Function<ChatClient, T> call) {
		return callRoute(step, route -> call.apply(route.client()));
	}

	public <T> T callRoute(String step, Function<Route, T> call) {
		RuntimeException last = null;
		for (Route route : routes) {
			try {
				long start = System.currentTimeMillis();
				T result = call.apply(route);
				log.info("{} answered by {} in {} ms", step, route.name(), System.currentTimeMillis() - start);
				return result;
			}
			catch (RuntimeException ex) {
				last = ex;
				log.warn("{} failed on {}: {}", step, route.name(), ex.getMessage());
			}
		}
		throw new IllegalStateException(step + " failed on every model", last);
	}

	public record Route(String name, ChatModel model, ChatClient client) {
	}

}
