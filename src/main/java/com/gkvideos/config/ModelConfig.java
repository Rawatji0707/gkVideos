package com.gkvideos.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Groq clients are built per model by {@link LlmRouter}; the local model has one shared client. */
@Configuration
public class ModelConfig {

	@Bean
	@Qualifier("ollama")
	ChatClient ollamaChatClient(OllamaChatModel ollamaModel) {
		return ChatClient.builder(ollamaModel).build();
	}

}
