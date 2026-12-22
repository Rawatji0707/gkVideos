package com.gkvideos.video;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public class VideoJob {

	private final String id;

	private final VideoRequest request;

	private final Instant createdAt = Instant.now();

	private final List<JobEvent> events = new ArrayList<>();

	private final List<Consumer<JobEvent>> listeners = new ArrayList<>();

	private volatile Status status = Status.QUEUED;

	private volatile Timeline timeline;

	private volatile List<GkQuestion> questions = List.of();

	private volatile String videoUrl;

	private volatile String error;

	public VideoJob(String id, VideoRequest request) {
		this.id = id;
		this.request = request;
	}

	public void progress(String message) {
		emit(new JobEvent("progress", message, null, Instant.now()));
	}

	public void running() {
		status = Status.RUNNING;
	}

	public void done(String videoUrl) {
		this.videoUrl = videoUrl;
		this.status = Status.DONE;
		emit(new JobEvent("done", "Your video is ready", videoUrl, Instant.now()));
	}

	public void failed(String error) {
		this.error = error;
		this.status = Status.FAILED;
		emit(new JobEvent("error", error, null, Instant.now()));
	}

	/** Replays earlier events to the listener, then delivers new ones as they happen. */
	public synchronized void subscribe(Consumer<JobEvent> listener) {
		events.forEach(listener);
		listeners.add(listener);
	}

	public synchronized void unsubscribe(Consumer<JobEvent> listener) {
		listeners.remove(listener);
	}

	private synchronized void emit(JobEvent event) {
		events.add(event);
		for (Consumer<JobEvent> listener : List.copyOf(listeners)) {
			try {
				listener.accept(event);
			}
			catch (RuntimeException ex) {
				listeners.remove(listener);
			}
		}
	}

	public String id() {
		return id;
	}

	public VideoRequest request() {
		return request;
	}

	public Instant createdAt() {
		return createdAt;
	}

	public Status status() {
		return status;
	}

	public Timeline timeline() {
		return timeline;
	}

	public void timeline(Timeline timeline) {
		this.timeline = timeline;
	}

	public List<GkQuestion> questions() {
		return questions;
	}

	public void questions(List<GkQuestion> questions) {
		this.questions = List.copyOf(questions);
	}

	public String videoUrl() {
		return videoUrl;
	}

	public String error() {
		return error;
	}

	public synchronized List<JobEvent> events() {
		return List.copyOf(events);
	}

	public enum Status {

		QUEUED, RUNNING, DONE, FAILED

	}

	public record JobEvent(String type, String message, String videoUrl, Instant at) {
	}

}
