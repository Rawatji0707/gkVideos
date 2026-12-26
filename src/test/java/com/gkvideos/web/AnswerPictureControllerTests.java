package com.gkvideos.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import com.gkvideos.config.GkProperties;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.JobStore;
import com.gkvideos.video.PictureUploads;
import com.gkvideos.video.VideoJob;
import com.gkvideos.video.VideoJobService;
import com.gkvideos.video.VideoRequest;

class AnswerPictureControllerTests {

	@TempDir
	Path dir;

	@Test
	void givesAPromptAndRefusesUploadsThatAreNotPictures() throws Exception {
		JobStore store = new JobStore();
		VideoJob job = store.create(new VideoRequest("Lakes", 1, "en", "easy", false, null));
		job.review(List.of(new GkQuestion("Which lake was made by a meteorite?", List.of("Lonar Lake", "Dal", "Wular", "Loktak"),
				0, "")), "Pick 1");
		VideoJobService service = mock(VideoJobService.class);
		GkProperties props = mock(GkProperties.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
		org.mockito.Mockito.when(props.absoluteOutputDir()).thenReturn(dir);
		org.mockito.Mockito.when(props.media().ffmpeg()).thenReturn("ffmpeg");
		AnswerPictureController controller = new AnswerPictureController(store, service, new PictureUploads(props));

		assertThat(controller.prompt(job.id(), 0).get("prompt")).startsWith("Create one image of Lonar Lake");

		MockHttpServletRequest text = new MockHttpServletRequest("POST", "/");
		text.setContent("not a picture".getBytes());
		ResponseEntity<?> refused = controller.upload(job.id(), 0, text);
		assertThat(refused.getStatusCode().value()).isEqualTo(400);
		assertThat(((Map<?, ?>) refused.getBody()).get("error")).asString().contains("JPEG, PNG, GIF or WebP");

		ResponseEntity<?> missing = controller.upload(job.id(), 3, text);
		assertThat(missing.getStatusCode().value()).isEqualTo(404);
		verify(service, never()).useUploadedPicture(any(), anyInt(), anyString());
	}

}
