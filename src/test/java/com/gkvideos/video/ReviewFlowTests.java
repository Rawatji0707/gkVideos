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
	void choosesSelectedCandidatesInTheOrderTheyWereTicked() {
		List<GkQuestion> candidates = List.of(hard, easy, medium);

		assertThat(VideoJobService.choose(candidates, List.of(0, 1, 1, 7, -1))).containsExactly(hard, easy);
		assertThat(VideoJobService.choose(candidates, List.of(2, 0, 1))).containsExactly(medium, hard, easy);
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

	@SuppressWarnings("unchecked")
	private static ObjectProvider<AnswerPictureSuggester> pictures(AnswerPictureSuggester... suggesters) {
		ObjectProvider<AnswerPictureSuggester> provider = mock(ObjectProvider.class);
		when(provider.orderedStream()).thenAnswer(call -> java.util.Arrays.stream(suggesters));
		return provider;
	}

	@Test
	void answerPicturesAreOnlyKeptWhenTickedAndNotWhenAMapTakesTheirPlace() {
		AnswerPicture picture = new AnswerPicture("Lonar Lake", "/api/visual/images/a.jpg", "pd", "Wikimedia Commons");
		AnswerMap map = new AnswerMap("landmark", "Lonar Lake", List.of(), "India");
		GkQuestion plain = easy.withAnswerPicture(picture);
		GkQuestion mapped = medium.withAnswerPicture(picture).withAnswerMap(map);
		List<GkQuestion> candidates = List.of(plain, mapped, hard.withAnswerPicture(picture));

		assertThat(VideoJobService.withExtras(candidates, null, null).stream().map(GkQuestion::answerPicture))
			.containsOnlyNulls();
		List<GkQuestion> kept = VideoJobService.withExtras(candidates, List.of(1), null, List.of(0, 1));

		assertThat(kept.get(0).answerPicture()).isEqualTo(picture);
		assertThat(kept.get(1).answerPicture()).isNull();
		assertThat(kept.get(1).answerMap()).isEqualTo(map);
		assertThat(kept.get(2).answerPicture()).isNull();
	}

	@Test
	void answerPicturesAreFoundBeforeReviewAndShownInIt() throws Exception {
		AnswerPicture picture = new AnswerPicture("E", "/api/visual/images/e.jpg", "cc0", "Wikimedia Commons");
		AnswerPictureSuggester suggester = (request, questions) -> java.util.Map.of(0, picture, 9, picture);
		@SuppressWarnings("unchecked")
		ObjectProvider<TimelineEnricher> enrichers = mock(ObjectProvider.class);
		when(enrichers.orderedStream()).thenReturn(java.util.stream.Stream.empty());
		@SuppressWarnings("unchecked")
		ObjectProvider<AnswerMapSuggester> maps = mock(ObjectProvider.class);
		when(maps.orderedStream()).thenReturn(java.util.stream.Stream.empty());
		VideoJobService service = new VideoJobService(new JobStore(), mock(QuestionGenerator.class), null, null, null,
				mock(GkProperties.class), enrichers, maps, pictures(suggester));
		try {
			CompletableFuture<VideoJob.JobEvent> reviewed = new CompletableFuture<>();
			VideoJob job = service.submitImported(new VideoRequest("Rivers", 1, "en", "easy", false, null),
					List.of(easy, medium), "Imported.");
			job.subscribe(event -> {
				if ("review".equals(event.type())) {
					reviewed.complete(event);
				}
			});

			assertThat(reviewed.get(5, TimeUnit.SECONDS).questions())
				.containsExactly(easy.withAnswerPicture(picture), medium);
		}
		finally {
			service.destroy();
		}
	}

	@Test
	void uploadedPictureReplacesTheSuggestionOnlyWhileInReview() {
		@SuppressWarnings("unchecked")
		ObjectProvider<TimelineEnricher> enrichers = mock(ObjectProvider.class);
		when(enrichers.orderedStream()).thenReturn(java.util.stream.Stream.empty());
		@SuppressWarnings("unchecked")
		ObjectProvider<AnswerMapSuggester> maps = mock(ObjectProvider.class);
		when(maps.orderedStream()).thenReturn(java.util.stream.Stream.empty());
		VideoJobService service = new VideoJobService(new JobStore(), mock(QuestionGenerator.class), null, null, null,
				mock(GkProperties.class), enrichers, maps, pictures());
		AnswerPicture suggested = new AnswerPicture("E", "/api/visual/images/e.jpg", "cc0", "Wikimedia Commons");
		VideoJob job = new VideoJob("j1", new VideoRequest("Rivers", 2, "en", "easy", false, null));
		job.review(List.of(easy.withAnswerPicture(suggested), medium), "Pick 2");
		String name = "a".repeat(64) + ".jpg";
		try {
			AnswerPicture own = service.useUploadedPicture(job, 0, name);

			assertThat(own).isEqualTo(new AnswerPicture("E", "/api/uploads/" + name, AnswerPicture.OWN, "Uploaded by you"));
			assertThat(job.questions().get(0).answerPicture()).isEqualTo(own);
			assertThat(job.questions().get(1)).isEqualTo(medium);
			assertThat(VideoJobService.withExtras(job.questions(), null, null, List.of(0)).get(0).answerPicture())
				.isEqualTo(own);
			assertThat(VideoJobService.withExtras(job.questions(), null, null, List.of()).get(0).answerPicture())
				.isNull();
			org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.useUploadedPicture(job, 5, name))
				.isInstanceOf(IllegalArgumentException.class);

			job.approve(List.of(easy));
			org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.useUploadedPicture(job, 0, name))
				.isInstanceOf(IllegalStateException.class);
		}
		finally {
			service.destroy();
		}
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
	void importedQuestionsGoStraightToReviewWithoutWritingAny() throws Exception {
		QuestionGenerator generator = mock(QuestionGenerator.class);
		ObjectProvider<TimelineEnricher> enrichers = mock(ObjectProvider.class);
		when(enrichers.orderedStream()).thenReturn(java.util.stream.Stream.empty());
		AnswerMap map = new AnswerMap("river", "Ganga", List.of(), "India");
		ObjectProvider<AnswerMapSuggester> suggesters = mock(ObjectProvider.class);
		when(suggesters.orderedStream())
			.thenReturn(java.util.stream.Stream.of((request, questions) -> java.util.Map.of(1, map)));
		VideoJobService service = new VideoJobService(new JobStore(), generator, null, null, null,
				mock(GkProperties.class), enrichers, suggesters, pictures());
		try {
			CompletableFuture<VideoJob.JobEvent> reviewed = new CompletableFuture<>();
			VideoJob job = service.submitImported(new VideoRequest("Rivers", 2, "en", "easy", false, null),
					List.of(easy, medium, hard), "Imported from your paste.");
			job.subscribe(event -> {
				if ("review".equals(event.type())) {
					reviewed.complete(event);
				}
			});

			VideoJob.JobEvent event = reviewed.get(5, TimeUnit.SECONDS);
			assertThat(event.questions()).containsExactly(easy, medium.withAnswerMap(map), hard);
			assertThat(event.message()).startsWith("Imported from your paste. Pick 2 of these 3 questions");
			org.mockito.Mockito.verifyNoInteractions(generator);
		}
		finally {
			service.destroy();
		}
	}

	@Test
	@SuppressWarnings("unchecked")
	void importedDescriptionIsSavedNextToTheVideo(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
			throws Exception {
		ObjectProvider<TimelineEnricher> enrichers = mock(ObjectProvider.class);
		when(enrichers.orderedStream()).thenReturn(java.util.stream.Stream.empty());
		ObjectProvider<AnswerMapSuggester> suggesters = mock(ObjectProvider.class);
		when(suggesters.orderedStream()).thenReturn(java.util.stream.Stream.empty());
		GkProperties props = mock(GkProperties.class);
		when(props.absoluteOutputDir()).thenReturn(dir);
		VideoJobService service = new VideoJobService(new JobStore(), mock(QuestionGenerator.class), null, null, null,
				props, enrichers, suggesters, pictures());
		try {
			VideoJob job = service.submitImported(new VideoRequest("Rivers", 1, "en", "easy", false, null),
					List.of(question("Longest river?", "Ganga", "easy")), "", "  India is full of secrets!  ");

			service.saveDescription(job);

			assertThat(java.nio.file.Files.readString(dir.resolve("videos").resolve(job.id() + ".txt")))
				.isEqualTo("India is full of secrets!" + System.lineSeparator());
		}
		finally {
			service.destroy();
		}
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
				mock(GkProperties.class), enrichers, suggesters, pictures());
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
