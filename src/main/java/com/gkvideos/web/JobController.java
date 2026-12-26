package com.gkvideos.web;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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

	/** Starts a job directly, without the chat step; it stops for review once the questions are written. */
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
		SseEmitter emitter = new SseEmitter(0L);
		JobStreams.forward(job(id), emitter, true);
		return emitter;
	}

	/**
	 * Makes the video from the chosen candidates (0-based) and streams its progress. Suggested
	 * maps and optional pictures are only kept for the candidates listed in {@code maps} and
	 * {@code pictures}.
	 */
	@PostMapping(value = "/{id}/approve", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public SseEmitter approve(@PathVariable String id, @RequestBody ApproveRequest request) {
		VideoJob job = job(id);
		return JobStreams.run(job, () -> jobService.approve(job, request.selected(), request.maps(),
				request.pictures(), request.answerPictures(), request.voice(), request.accent(), request.gender()));
	}

	/** Drops candidates (0-based) and writes {@code add} new ones; streams until they are ready for review. */
	@PostMapping(value = "/{id}/revise", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public SseEmitter revise(@PathVariable String id, @RequestBody ReviseRequest request) {
		VideoJob job = job(id);
		return JobStreams.run(job, () -> jobService.revise(job,
				request.remove() == null ? List.of() : request.remove(),
				request.add() == null ? 0 : request.add(), request.instruction()));
	}

	public record ApproveRequest(List<Integer> selected, List<Integer> maps, List<Integer> pictures,
			List<Integer> answerPictures, String voice, String accent, String gender) {

		public ApproveRequest(List<Integer> selected, List<Integer> maps, List<Integer> pictures) {
			this(selected, maps, pictures, null, null, null, null);
		}
	}

	public record ReviseRequest(List<Integer> remove, Integer add, String instruction) {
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
