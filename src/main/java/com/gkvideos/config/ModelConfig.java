package com.gkvideos.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ModelConfig {

	@Bean
	@Qualifier("groq")
	ChatClient groqChatClient(OpenAiChatModel groqModel) {
		return ChatClient.builder(groqModel).build();
	}

	@Bean
	@Qualifier("ollama")
	ChatClient ollamaChatClient(OllamaChatModel ollamaModel) {
		return ChatClient.builder(ollamaModel).build();
	}

}
