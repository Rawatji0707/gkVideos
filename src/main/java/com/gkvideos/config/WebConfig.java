package com.gkvideos.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

	private final GkProperties props;

	public WebConfig(GkProperties props) {
		this.props = props;
	}

	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		String location = props.absoluteOutputDir().resolve("videos").toUri().toString();
		registry.addResourceHandler("/videos/**").addResourceLocations(location.endsWith("/") ? location : location + "/");
	}

}
