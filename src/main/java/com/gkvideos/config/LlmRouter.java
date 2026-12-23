package com.gkvideos.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sends each model call through the routes configured for its step ({@link LlmProperties}),
 * moving to the next route when one fails or is rate limited (HTTP 429). Groq routes are skipped
 * without a GROQ_API_KEY, and the local Ollama model is always the last resort.
 */
@Component
public class LlmRouter {

	private static final Logger log = LoggerFactory.getLogger(LlmRouter.class);

	private static final String GROQ_PREFIX = "groq:";

	private static final String OLLAMA = "ollama";

	private final LlmProperties props;

	private final OpenAiChatOptions groqOptions;

	private final Route ollama;

	private final Map<String, Route> groqRoutes = new ConcurrentHashMap<>();

	public LlmRouter(LlmProperties props, OpenAiChatModel groqModel,
			@Value("${spring.ai.openai.base-url}") String groqBaseUrl,
			@Value("${spring.ai.openai.api-key}") String groqApiKey,
			OllamaChatModel ollamaModel, @Qualifier("ollama") ChatClient ollamaClient,
			@Value("${spring.ai.ollama.chat.model}") String ollamaModelName) {
		this.props = props;
		boolean groqKey = groqApiKey != null && !groqApiKey.isBlank() && !"not-set".equals(groqApiKey);
		this.groqOptions = groqKey ? groqModel.getOptions().mutate().baseUrl(groqBaseUrl).apiKey(groqApiKey).build()
				: null;
		this.ollama = new Route(OLLAMA + ":" + ollamaModelName, ollamaModel, ollamaClient);
		if (!groqKey) {
			log.warn("GROQ_API_KEY is not set; every step uses the local Ollama model");
		}
		props.routes().keySet().stream().sorted()
			.forEach(step -> log.info("LLM routes for {}: {}", step, routes(step).stream().map(Route::name).toList()));
	}

	/** The models that answer a step, in the order they are tried. */
	public List<Route> routes(String step) {
		List<Route> list = new ArrayList<>();
		for (String spec : props.routesFor(step)) {
			Route route = route(spec, props.effortFor(step));
			if (route != null && !list.contains(route)) {
				list.add(route);
			}
		}
		if (!list.contains(ollama)) {
			list.add(ollama);
		}
		return list;
	}

	public <T> T call(String step, Function<ChatClient, T> call) {
		return callRoute(step, route -> call.apply(route.client()));
	}

	public <T> T callRoute(String step, Function<Route, T> call) {
		RuntimeException last = null;
		for (Route route : routes(step)) {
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

	private Route route(String spec, String effort) {
		String value = spec == null ? "" : spec.strip();
		String lower = value.toLowerCase(Locale.ROOT);
		if (lower.equals(OLLAMA)) {
			return ollama;
		}
		if (lower.startsWith(GROQ_PREFIX) && value.length() > GROQ_PREFIX.length()) {
			if (groqOptions == null) {
				return null;
			}
			String model = value.substring(GROQ_PREFIX.length()).strip();
			return groqRoutes.computeIfAbsent(model + "|" + effort, k -> groqRoute(model, effort));
		}
		log.warn("Ignoring unknown LLM route '{}'; use ollama or groq:<model>", spec);
		return null;
	}

	private static final int DEFAULT_GROQ_MAX_TOKENS = 4096;

	private Route groqRoute(String model, String effort) {
		OpenAiChatOptions.Builder options = groqOptions.mutate();
		options.model(model);
		if (groqOptions.getMaxCompletionTokens() == null && groqOptions.getMaxTokens() == null) {
			options.maxCompletionTokens(DEFAULT_GROQ_MAX_TOKENS);
		}
		if (effort != null) {
			options.reasoningEffort(effort);
		}
		OpenAiChatModel chatModel = OpenAiChatModel.builder().options(options.build()).build();
		String name = GROQ_PREFIX + model + (effort == null ? "" : " (" + effort + ")");
		return new Route(name, chatModel, ChatClient.builder(chatModel).build());
	}

	public record Route(String name, ChatModel model, ChatClient client) {
	}

}
