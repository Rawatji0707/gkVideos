package com.gkvideos.video;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

public class VideoJob {

	private final String id;

	private final VideoRequest request;

	private final Instant createdAt = Instant.now();

	private final List<JobEvent> events = new ArrayList<>();

	private final List<Consumer<JobEvent>> listeners = new ArrayList<>();

	private volatile Status status = Status.QUEUED;

	private volatile Timeline timeline;

	private volatile List<GkQuestion> questions = List.of();

	private volatile String sources = "";

	private volatile String description;

	private volatile boolean approved;

	/** The voice engine the user picked at approval; null means the configured route. */
	private volatile String voice;

	/** The accent and gender picked at approval; null keeps the engine default. */
	private volatile VoiceType voiceType;

	private volatile String videoUrl;

	private volatile String error;

	public VideoJob(String id, VideoRequest request) {
		this.id = id;
		this.request = request;
	}

	public void progress(String message) {
		emit(new JobEvent("progress", message, null, null, Instant.now()));
	}

	public void running() {
		status = Status.RUNNING;
	}

	/** Shows the candidate questions and waits for the user to pick, revise or approve them. */
	public void review(List<GkQuestion> candidates, String message) {
		this.questions = List.copyOf(candidates);
		this.status = Status.AWAITING_REVIEW;
		emit(new JobEvent("review", message, null, this.questions, Instant.now()));
	}

	/** Moves a job out of review; false when it is not waiting for review, for example after a double click. */
	public synchronized boolean leaveReview() {
		if (status != Status.AWAITING_REVIEW) {
			return false;
		}
		status = Status.RUNNING;
		return true;
	}

	/** Changes one candidate (0-based) while in review; false when not in review or no such candidate. */
	public synchronized boolean updateCandidate(int index, UnaryOperator<GkQuestion> change) {
		if (status != Status.AWAITING_REVIEW || index < 0 || index >= questions.size()) {
			return false;
		}
		List<GkQuestion> next = new ArrayList<>(questions);
		next.set(index, change.apply(next.get(index)));
		this.questions = List.copyOf(next);
		return true;
	}

	/** Leaves review for good: the questions are final and the video is being made. */
	public synchronized boolean approve(List<GkQuestion> chosen) {
		if (!leaveReview()) {
			return false;
		}
		this.questions = List.copyOf(chosen);
		this.approved = true;
		return true;
	}

	public String voice() {
		return voice;
	}

	public void voice(String voice) {
		this.voice = voice == null || voice.isBlank() ? null : voice.strip();
	}

	public VoiceType voiceType() {
		return voiceType;
	}

	public void voiceType(String accent, String gender) {
		this.voiceType = VoiceType.of(accent, gender);
	}

	/** True once the user approved the questions; the job no longer takes review changes. */
	public boolean approved() {
		return approved;
	}

	public void done(String videoUrl) {
		this.videoUrl = videoUrl;
		this.status = Status.DONE;
		emit(new JobEvent("done", "Your video is ready", videoUrl, null, Instant.now()));
	}

	public void failed(String error) {
		this.error = error;
		this.status = Status.FAILED;
		emit(new JobEvent("error", error, null, null, Instant.now()));
	}

	/** Replays earlier events to the listener, then delivers new ones as they happen. */
	public void subscribe(Consumer<JobEvent> listener) {
		subscribe(listener, true);
	}

	/** With {@code replay} false the listener only receives events from now on. */
	public synchronized void subscribe(Consumer<JobEvent> listener, boolean replay) {
		if (replay) {
			events.forEach(listener);
		}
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

	/** The candidates while the job is in review, then the questions chosen for the video. */
	public List<GkQuestion> questions() {
		return questions;
	}

	public void questions(List<GkQuestion> questions) {
		this.questions = List.copyOf(questions);
	}

	/** Web search results the questions were written from, reused when they are revised. */
	public String sources() {
		return sources;
	}

	public void sources(String sources) {
		this.sources = sources == null ? "" : sources;
	}

	/** The upload description that came with the quiz, or null; saved next to the finished video. */
	public String description() {
		return description;
	}

	public void description(String description) {
		this.description = description == null || description.isBlank() ? null : description.strip();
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

		QUEUED, RUNNING, AWAITING_REVIEW, DONE, FAILED

	}

	/** {@code questions} is set only on review events. */
	public record JobEvent(String type, String message, String videoUrl, List<GkQuestion> questions, Instant at) {
	}

}
