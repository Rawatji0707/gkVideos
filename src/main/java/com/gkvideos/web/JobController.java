package com.gkvideos.web;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.JobStore;
import com.gkvideos.video.Timeline;
import com.gkvideos.video.VideoJob;
import com.gkvideos.video.VideoJobService;
import com.gkvideos.video.VideoRequest;

@RestController
@RequestMapping("/api/jobs")
public class JobController {

	private final JobStore jobStore;

	private final VideoJobService jobService;

	public JobController(JobStore jobStore, VideoJobService jobService) {
		this.jobStore = jobStore;
		this.jobService = jobService;
	}

	/** Starts a job directly, without the chat step. */
	@PostMapping
	public ResponseEntity<JobView> create(@RequestBody VideoRequest request) {
		if (request.topic().isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "topic is required");
		}
		return ResponseEntity.status(HttpStatus.ACCEPTED).body(JobView.of(jobService.submit(request)));
	}

	@GetMapping("/{id}")
	public JobView get(@PathVariable String id) {
		return JobView.of(job(id));
	}

	@GetMapping("/{id}/timeline")
	public Timeline timeline(@PathVariable String id) {
		Timeline timeline = job(id).timeline();
		if (timeline == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Timeline is not ready yet");
		}
		return timeline;
	}

	@GetMapping("/{id}/events")
	public SseEmitter events(@PathVariable String id) {
		VideoJob job = job(id);
		SseEmitter emitter = new SseEmitter(0L);
		Consumer<VideoJob.JobEvent> listener = new Consumer<>() {
			@Override
			public void accept(VideoJob.JobEvent event) {
				try {
					emitter.send(SseEmitter.event().name(event.type()).data(event));
					if (!"progress".equals(event.type())) {
						emitter.complete();
					}
				}
				catch (IOException | IllegalStateException ex) {
					throw new IllegalStateException("client disconnected", ex);
				}
			}
		};
		emitter.onCompletion(() -> job.unsubscribe(listener));
		emitter.onTimeout(() -> job.unsubscribe(listener));
		job.subscribe(listener);
		return emitter;
	}

	private VideoJob job(String id) {
		return jobStore.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown job"));
	}

	public record JobView(String id, VideoJob.Status status, VideoRequest request, List<GkQuestion> questions,
			String videoUrl, String error, List<VideoJob.JobEvent> events) {

		static JobView of(VideoJob job) {
			return new JobView(job.id(), job.status(), job.request(), job.questions(), job.videoUrl(), job.error(),
					job.events());
		}
	}

}
