package com.gkvideos.web;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.gkvideos.video.AnswerPicturePrompt;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.JobStore;
import com.gkvideos.video.PictureUploads;
import com.gkvideos.video.VideoJob;
import com.gkvideos.video.VideoJobService;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The user's own answer pictures in review: a prompt to make one with an image generator, the upload
 * (the raw image bytes as the request body) and the stored pictures for the review page and the player.
 */
@RestController
public class AnswerPictureController {

	private final JobStore jobStore;

	private final VideoJobService jobService;

	private final PictureUploads uploads;

	public AnswerPictureController(JobStore jobStore, VideoJobService jobService, PictureUploads uploads) {
		this.jobStore = jobStore;
		this.jobService = jobService;
		this.uploads = uploads;
	}

	@GetMapping("/api/jobs/{id}/answer-pictures/{index}/prompt")
	public Map<String, String> prompt(@PathVariable String id, @PathVariable int index) {
		return Map.of("prompt", AnswerPicturePrompt.of(candidate(job(id), index)));
	}

	/** Returns the new answer picture, or {@code {"error": "..."}} saying why the picture was refused. */
	@PostMapping("/api/jobs/{id}/answer-pictures/{index}")
	public ResponseEntity<?> upload(@PathVariable String id, @PathVariable int index, HttpServletRequest request)
			throws IOException {
		VideoJob job = job(id);
		try {
			candidate(job, index);
		}
		catch (ResponseStatusException ex) {
			return error(HttpStatus.valueOf(ex.getStatusCode().value()), ex.getReason());
		}
		if (request.getContentLengthLong() > PictureUploads.MAX_BYTES) {
			return error(HttpStatus.PAYLOAD_TOO_LARGE,
					"The picture is larger than " + PictureUploads.MAX_BYTES / (1024 * 1024) + " MB");
		}
		byte[] bytes;
		try (InputStream in = request.getInputStream()) {
			bytes = in.readNBytes((int) PictureUploads.MAX_BYTES + 1);
		}
		try {
			return ResponseEntity.ok(jobService.useUploadedPicture(job, index, uploads.store(bytes)));
		}
		catch (IllegalArgumentException ex) {
			return error(HttpStatus.BAD_REQUEST, ex.getMessage());
		}
		catch (IllegalStateException ex) {
			return error(HttpStatus.CONFLICT, ex.getMessage());
		}
	}

	private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
		return ResponseEntity.status(status).body(Map.of("error", message == null ? status.getReasonPhrase() : message));
	}

	@GetMapping("/api/uploads/{name}")
	public ResponseEntity<Resource> image(@PathVariable String name) {
		if (!PictureUploads.NAME.matcher(name).matches()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid picture name");
		}
		Path file = uploads.dir().resolve(name);
		if (!Files.isRegularFile(file)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown picture");
		}
		return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).body(new FileSystemResource(file));
	}

	private VideoJob job(String id) {
		return jobStore.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown job"));
	}

	private static GkQuestion candidate(VideoJob job, int index) {
		if (job.status() != VideoJob.Status.AWAITING_REVIEW) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "The questions are not waiting for review");
		}
		if (index < 0 || index >= job.questions().size()) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no question " + (index + 1));
		}
		return job.questions().get(index);
	}

}
