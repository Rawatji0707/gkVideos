package com.gkvideos.web;

import java.io.IOException;
import java.util.Map;
import java.util.function.Consumer;

import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.gkvideos.video.VideoJob;

/** Streams a job's events over SSE until it waits for review, finishes or fails. */
final class JobStreams {

	private JobStreams() {
	}

	/** With {@code replay} false only events from now on are sent. */
	static void forward(VideoJob job, SseEmitter emitter, boolean replay) {
		Consumer<VideoJob.JobEvent> listener = new Consumer<>() {
			@Override
			public void accept(VideoJob.JobEvent event) {
				send(emitter, event.type(), event);
				if (!"progress".equals(event.type())) {
					emitter.complete();
				}
			}
		};
		emitter.onCompletion(() -> job.unsubscribe(listener));
		emitter.onTimeout(() -> job.unsubscribe(listener));
		emitter.onError(ex -> job.unsubscribe(listener));
		job.subscribe(listener, replay);
	}

	/** Starts forwarding new events, then runs {@code action}; if it throws, the stream ends with an error. */
	static SseEmitter run(VideoJob job, Runnable action) {
		SseEmitter emitter = new SseEmitter(0L);
		forward(job, emitter, false);
		try {
			action.run();
		}
		catch (RuntimeException ex) {
			send(emitter, "error", Map.of("text", ex.getMessage()));
			emitter.complete();
		}
		return emitter;
	}

	static void send(SseEmitter emitter, String name, Object data) {
		try {
			emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
		}
		catch (IOException | IllegalStateException ex) {
			throw new IllegalStateException("client disconnected", ex);
		}
	}

}
