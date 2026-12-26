package com.gkvideos.web;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gkvideos.video.TtsService;

/** The voice engines the review page offers before a video is made. */
@RestController
@RequestMapping("/api/voices")
public class VoiceController {

	private final TtsService ttsService;

	public VoiceController(TtsService ttsService) {
		this.ttsService = ttsService;
	}

	/** Every engine, the preferred one first; engines that are not configured are listed as unavailable. */
	@GetMapping
	public List<TtsService.Voice> voices() {
		return ttsService.voices();
	}

}
