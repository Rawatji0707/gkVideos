package com.gkvideos;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.gkvideos.config.LlmRouter;

import com.gkvideos.video.TimelineEnricher;
import com.gkvideos.visual.VisualProvider;
import com.gkvideos.visual.VisualResolver;

class GkVideosApplicationTests {

	@Nested
	@SpringBootTest(properties = { "gk.map.enabled=true", "gk.map.install-on-startup=false", "gk.visual.enabled=true",
			"gk.commons.enabled=true", "spring.ai.openai.api-key=test-key" })
	class EverythingEnabled {

		@Autowired
		ApplicationContext context;

		@Test
		void eachStepUsesItsConfiguredModels() {
			LlmRouter router = context.getBean(LlmRouter.class);
			List<LlmRouter.Route> questions = router.routes("questions");
			assertThat(questions).extracting(LlmRouter.Route::name).hasSize(3)
				.startsWith("groq:openai/gpt-oss-120b (low)", "groq:openai/gpt-oss-20b (low)");
			assertThat(questions.get(2).name()).startsWith("ollama:");
			OpenAiChatOptions options = (OpenAiChatOptions) questions.get(0).model().getDefaultOptions();
			assertThat(options.getModel()).isEqualTo("openai/gpt-oss-120b");
			assertThat(options.getReasoningEffort()).isEqualTo("low");
			assertThat(options.getBaseUrl()).contains("api.groq.com");
			assertThat(router.routes("plan")).extracting(LlmRouter.Route::name).first()
				.isEqualTo("groq:openai/gpt-oss-20b");
			assertThat(router.routes("verify")).extracting(LlmRouter.Route::name).first()
				.isEqualTo("groq:openai/gpt-oss-20b");
			assertThat(router.routes("judge")).extracting(LlmRouter.Route::name).first()
				.isEqualTo("groq:openai/gpt-oss-120b");
			assertThat(router.routes("intent")).singleElement().extracting(LlmRouter.Route::name)
				.asString().startsWith("ollama:");
			assertThat(router.routes("render")).hasSize(1);
		}

		@Test
		void optionalModulesAreWiredIn() {
			assertThat(context.getBeansOfType(TimelineEnricher.class)).hasSize(2);
			assertThat(context.getBeansOfType(VisualProvider.class)).hasSize(2);
			assertThat(context.getBean(VisualResolver.class).providerIds()).containsExactlyInAnyOrder("map", "commons");
			assertThat(context.containsBean("mapDataController")).isTrue();
			assertThat(context.containsBean("commonsImageController")).isTrue();
			assertThat(context.getBeansOfType(com.gkvideos.video.AnswerPictureSuggester.class)).hasSize(1);
		}

		@Test
		void staticPlayerAssetsAlwaysRevalidateCache() throws Exception {
			MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
				.build()
				.perform(get("/player/player.js"))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache"));
		}

	}

	@Nested
	@SpringBootTest(properties = { "gk.map.enabled=false", "gk.visual.enabled=false", "gk.commons.enabled=false" })
	class EverythingDisabled {

		@Autowired
		ApplicationContext context;

		@Test
		void noOptionalBeansExist() {
			assertThat(context.getBeansOfType(TimelineEnricher.class)).isEmpty();
			assertThat(context.getBeansOfType(VisualProvider.class)).isEmpty();
			assertThat(context.containsBean("mapDataController")).isFalse();
			assertThat(context.containsBean("commonsImageController")).isFalse();
			assertThat(context.getBeansOfType(com.gkvideos.video.AnswerPictureSuggester.class)).isEmpty();
		}

	}

}
