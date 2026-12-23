package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.gkvideos.config.GkProperties;

class ReviewFlowTests {

	private static GkQuestion question(String text, String answer, String difficulty) {
		return new GkQuestion(text, List.of(answer, "B", "C", "D"), 0, "", null, difficulty);
	}

	private final GkQuestion hard = question("Hard one?", "H", "hard");

	private final GkQuestion easy = question("Easy one?", "E", "easy");

	private final GkQuestion medium = question("Medium one?", "M", "medium");

	@Test
	void choosesSelectedCandidatesEasiestFirst() {
		List<GkQuestion> candidates = List.of(hard, easy, medium);

		assertThat(VideoJobService.choose(candidates, List.of(0, 1, 1, 7, -1))).containsExactly(easy, hard);
		assertThat(VideoJobService.choose(candidates, null)).isEmpty();
	}

	@Test
	void unapprovedMapsAndOptionalPicturesAreDropped() {
		Visual image = new Visual("image", java.util.Map.of(), "cc0", "Wikimedia");
		AnswerMap map = new AnswerMap("city", "Jaipur", List.of(), "India");
		GkQuestion context = easy.withVisual(new QuestionVisual("commons", "Assam", "context", null, null, image))
			.withAnswerMap(map);
		GkQuestion identify = hard.withVisual(new QuestionVisual("map", "Kerala", "identify", "state", "India", image))
			.withAnswerMap(map);

		List<GkQuestion> none = VideoJobService.withExtras(List.of(context, identify), null, null);
		assertThat(none.get(0).visual()).isNull();
		assertThat(none.get(0).answerMap()).isNull();
		assertThat(none.get(1).visual()).isNotNull();
		assertThat(none.get(1).answerMap()).isNull();

		List<GkQuestion> approved = VideoJobService.withExtras(List.of(context, identify), List.of(0), List.of(0));
		assertThat(approved.get(0)).isEqualTo(context);
		assertThat(approved.get(1).answerMap()).isNull();
	}

	@Test
	void reviewCanBeLeftOnceAndApprovalIsFinal() {
		VideoJob job = new VideoJob("j1", new VideoRequest("Rivers", 2, "en", "easy", false, null));
		assertThat(job.leaveReview()).isFalse();

		job.review(List.of(hard, easy, medium), "Pick 2");
		assertThat(job.status()).isEqualTo(VideoJob.Status.AWAITING_REVIEW);
		assertThat(job.approve(List.of(easy))).isTrue();
		assertThat(job.approve(List.of(easy))).isFalse();
		assertThat(job.approved()).isTrue();
		assertThat(job.questions()).containsExactly(easy);
	}

	@Test
	void subscribingWithoutReplaySkipsEarlierEvents() {
		VideoJob job = new VideoJob("j1", new VideoRequest("Rivers", 2, "en", "easy", false, null));
		job.review(List.of(easy), "Pick 1");
		List<String> seen = new ArrayList<>();

		job.subscribe(event -> seen.add(event.type()), false);
		job.progress("later");

		assertThat(seen).containsExactly("progress");
	}

	@Test
	@SuppressWarnings("unchecked")
	void reviseKeepsTheRestAndAppendsNewQuestions() throws Exception {
		QuestionGenerator generator = mock(QuestionGenerator.class);
		GkQuestion fresh = question("Fresh one?", "F", "medium");
		when(generator.revise(any(), anyString(), anyInt(), any(), any(), any(), any())).thenReturn(List.of(fresh));
		ObjectProvider<TimelineEnricher> enrichers = mock(ObjectProvider.class);
		when(enrichers.orderedStream()).thenReturn(java.util.stream.Stream.empty());
		AnswerMap map = new AnswerMap("river", "Ganga", List.of(), "India");
		AnswerMapSuggester suggester = (request, questions) -> java.util.Map.of(0, map);
		ObjectProvider<AnswerMapSuggester> suggesters = mock(ObjectProvider.class);
		when(suggesters.orderedStream()).thenReturn(java.util.stream.Stream.of(suggester));
		VideoJobService service = new VideoJobService(new JobStore(), generator, null, null, null,
				mock(GkProperties.class), enrichers, suggesters);
		try {
			VideoJob job = new VideoJob("j1", new VideoRequest("Rivers", 2, "en", "easy", false, null));
			job.sources("[S1] facts");
			job.review(List.of(easy, medium, hard), "Pick 2");
			CompletableFuture<VideoJob.JobEvent> reviewed = new CompletableFuture<>();
			job.subscribe(event -> {
				if ("review".equals(event.type())) {
					reviewed.complete(event);
				}
			}, false);

			service.revise(job, List.of(1), 1, "harder");

			VideoJob.JobEvent event = reviewed.get(5, TimeUnit.SECONDS);
			assertThat(event.questions()).containsExactly(easy, hard, fresh.withAnswerMap(map));
			assertThat(job.status()).isEqualTo(VideoJob.Status.AWAITING_REVIEW);
			verify(generator).revise(any(), eq("[S1] facts"), eq(1), eq(List.of(easy, hard)), eq(List.of(medium)),
					eq("harder"), any());
		}
		finally {
			service.destroy();
		}
	}

}
