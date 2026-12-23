package com.gkvideos;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import com.gkvideos.video.TimelineEnricher;
import com.gkvideos.visual.VisualProvider;
import com.gkvideos.visual.VisualResolver;

class GkVideosApplicationTests {

	@Nested
	@SpringBootTest(properties = { "gk.map.enabled=true", "gk.map.install-on-startup=false", "gk.visual.enabled=true",
			"gk.commons.enabled=true" })
	class EverythingEnabled {

		@Autowired
		ApplicationContext context;

		@Test
		void optionalModulesAreWiredIn() {
			assertThat(context.getBeansOfType(TimelineEnricher.class)).hasSize(2);
			assertThat(context.getBeansOfType(VisualProvider.class)).hasSize(2);
			assertThat(context.getBean(VisualResolver.class).providerIds()).containsExactlyInAnyOrder("map", "commons");
			assertThat(context.containsBean("mapDataController")).isTrue();
			assertThat(context.containsBean("commonsImageController")).isTrue();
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
		}

	}

}
