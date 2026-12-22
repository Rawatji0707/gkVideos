package com.gkvideos.video;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

@Component
public class JobStore {

	private final Map<String, VideoJob> jobs = new ConcurrentHashMap<>();

	public VideoJob create(VideoRequest request) {
		String id = UUID.randomUUID().toString().substring(0, 8);
		VideoJob job = new VideoJob(id, request);
		jobs.put(id, job);
		return job;
	}

	public Optional<VideoJob> find(String id) {
		return Optional.ofNullable(jobs.get(id));
	}

}
