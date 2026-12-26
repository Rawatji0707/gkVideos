package com.gkvideos.commons;

import java.util.Set;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.gkvideos.visual.LicencePolicy;

/** Wires the Wikimedia Commons picture tool; nothing here exists unless {@code gk.commons.enabled=true}. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "gk.commons", name = "enabled", havingValue = "true")
public class CommonsConfig {

	@Bean
	ImageDownloader commonsImageDownloader(CommonsProperties props) {
		return new ImageDownloader(props.absoluteCacheDir(), props.userAgent(), props.maxBytes(),
				Set.of("upload.wikimedia.org", "thumb.wikimedia.org"));
	}

	@Bean
	CommonsImageProvider commonsImageProvider(CommonsProperties props, ImageDownloader downloader,
			LicencePolicy licences) {
		return new CommonsImageProvider(new CommonsClient(props), downloader, licences, props.minWidth());
	}

	/** Free pictures of the answers for the review step; switch off with gk.commons.answer-pictures=false. */
	@Bean
	@ConditionalOnProperty(prefix = "gk.commons", name = "answer-pictures", havingValue = "true",
			matchIfMissing = true)
	CommonsAnswerPictureSuggester commonsAnswerPictureSuggester(CommonsImageProvider provider,
			LicencePolicy licences) {
		return new CommonsAnswerPictureSuggester(provider, licences);
	}

}
