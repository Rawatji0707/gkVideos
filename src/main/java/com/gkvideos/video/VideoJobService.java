package com.gkvideos.video;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.gkvideos.config.GkProperties;

/** Runs video jobs one at a time: research, questions, voice, recording, then the MP4. */
@Service
public class VideoJobService implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(VideoJobService.class);

	/** Candidates written beyond the requested count, so the user can pick the best ones. */
	static final int EXTRA_CANDIDATES = 3;

	static final int MAX_CANDIDATES = VideoRequest.MAX_QUESTIONS + EXTRA_CANDIDATES;

	private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("video-job").factory());

	private final JobStore jobStore;

	private final QuestionGenerator questionGenerator;

	private final TtsService ttsService;

	private final RenderAgent renderAgent;

	private final FfmpegComposer composer;

	private final GkProperties props;

	private final List<TimelineEnricher> enrichers;

	private final List<AnswerMapSuggester> mapSuggesters;

	private final List<AnswerPictureSuggester> pictureSuggesters;

	public VideoJobService(JobStore jobStore, QuestionGenerator questionGenerator, TtsService ttsService,
			RenderAgent renderAgent, FfmpegComposer composer, GkProperties props,
			ObjectProvider<TimelineEnricher> enrichers, ObjectProvider<AnswerMapSuggester> mapSuggesters,
			ObjectProvider<AnswerPictureSuggester> pictureSuggesters) {
		this.mapSuggesters = mapSuggesters.orderedStream().toList();
		this.pictureSuggesters = pictureSuggesters.orderedStream().toList();
		this.jobStore = jobStore;
		this.questionGenerator = questionGenerator;
		this.ttsService = ttsService;
		this.renderAgent = renderAgent;
		this.composer = composer;
		this.props = props;
		this.enrichers = enrichers.orderedStream().toList();
		this.enrichers.forEach(enricher -> log.info("Timeline enricher active: {}", enricher.name()));
	}

	/** Applies each enricher in turn; one that fails or breaks the segment order is skipped. */
	static Timeline enrich(List<TimelineEnricher> enrichers, VideoRequest request, Timeline timeline,
			Consumer<String> progress) {
		Timeline current = timeline;
		for (TimelineEnricher enricher : enrichers) {
			try {
				Timeline enriched = enricher.enrich(request, current, progress);
				if (sameStructure(current, enriched)) {
					current = enriched;
				}
				else {
					log.warn("Enricher {} changed the segment order; its result was ignored", enricher.name());
					progress.accept(enricher.name() + " skipped: it changed the segment order");
				}
			}
			catch (RuntimeException ex) {
				log.warn("Enricher {} failed", enricher.name(), ex);
				progress.accept(enricher.name() + " skipped: " + ex.getMessage());
			}
		}
		return current;
	}

	private static boolean sameStructure(Timeline before, Timeline after) {
		if (after == null || after.segments().size() != before.segments().size()) {
			return false;
		}
		for (int i = 0; i < before.segments().size(); i++) {
			Timeline.Segment a = before.segments().get(i);
			Timeline.Segment b = after.segments().get(i);
			if (a.type() != b.type() || a.number() != b.number() || b.durationMs() < a.durationMs()
					|| !Objects.equals(a.audioFile(), b.audioFile())) {
				return false;
			}
		}
		return true;
	}

	/** Researches and writes candidate questions, then waits for the user to review them. */
	public VideoJob submit(VideoRequest request) {
		VideoJob job = jobStore.create(request);
		job.progress("Queued: " + request.questionCount() + " " + request.difficulty() + " questions on "
				+ request.topic() + " (" + (request.hindi() ? "Hindi" : "English") + ")");
		worker.submit(() -> inJob(job, () -> draft(job)));
		return job;
	}

	/**
	 * Starts a job from questions the user already has (for example pasted from another chatbot):
	 * research and question writing are skipped and the questions go straight to review.
	 */
	public VideoJob submitImported(VideoRequest request, List<GkQuestion> questions, String note) {
		return submitImported(request, questions, note, null);
	}

	/** As above; a non-blank {@code description} is saved next to the video for the upload. */
	public VideoJob submitImported(VideoRequest request, List<GkQuestion> questions, String note,
			String description) {
		if (questions == null || questions.isEmpty()) {
			throw new IllegalArgumentException("No questions to import");
		}
		VideoJob job = jobStore.create(request);
		job.description(description);
		job.progress("Imported " + questions.size() + " questions on " + request.topic() + " ("
				+ (request.hindi() ? "Hindi" : "English") + "), skipping research and question writing");
		worker.submit(() -> inJob(job, () -> {
			List<GkQuestion> candidates = suggestPictures(request,
					suggestMaps(request, questions, job::progress), job::progress);
			String hint = reviewHint(request, candidates.size());
			job.review(candidates, note == null || note.isBlank() ? hint : note.strip() + " " + hint);
		}));
		return job;
	}

	/**
	 * Drops the candidates at the given positions (0-based) and writes {@code add} new ones,
	 * following {@code instruction} when it is not blank.
	 */
	public void revise(VideoJob job, List<Integer> remove, int add, String instruction) {
		if (!job.leaveReview()) {
			throw new IllegalStateException("The questions are not waiting for review");
		}
		worker.submit(() -> inJob(job, () -> {
			List<GkQuestion> candidates = job.questions();
			List<GkQuestion> dropped = remove.stream().filter(i -> i >= 0 && i < candidates.size())
				.map(candidates::get).toList();
			List<GkQuestion> kept = candidates.stream().filter(q -> !dropped.contains(q)).toList();
			List<GkQuestion> added;
			try {
				added = add <= 0 ? List.of()
						: questionGenerator.revise(job.request(), job.sources(),
								Math.min(add, MAX_CANDIDATES - kept.size()), kept, dropped, instruction, job::progress);
			}
			catch (RuntimeException ex) {
				log.warn("Revising job {} failed", job.id(), ex);
				job.review(candidates, "Sorry, I could not write new questions (" + ex.getMessage()
						+ "). Nothing was changed. " + reviewHint(job.request(), candidates.size()));
				return;
			}
			List<GkQuestion> next = new ArrayList<>(kept);
			next.addAll(suggestPictures(job.request(), suggestMaps(job.request(), added, job::progress),
					job::progress));
			String message = (dropped.isEmpty() ? "" : "Removed " + dropped.size() + ". ")
					+ (add > 0 ? "Added " + added.size() + " new. " : "") + reviewHint(job.request(), next.size());
			job.review(next, message);
		}));
	}

	/**
	 * Makes the video from the chosen candidates (0-based positions). A suggested answer map or an
	 * optional picture is only kept when its candidate is in {@code maps} or {@code pictures}.
	 */
	public void approve(VideoJob job, List<Integer> selected, List<Integer> maps, List<Integer> pictures) {
		approve(job, selected, maps, pictures, null);
	}

	/** As above; an answer picture is only kept when its candidate is in {@code answerPictures}. */
	public void approve(VideoJob job, List<Integer> selected, List<Integer> maps, List<Integer> pictures,
			List<Integer> answerPictures) {
		approve(job, selected, maps, pictures, answerPictures, null);
	}

	/** As above, voiced by the engine named in {@code voice} (null or blank for the configured default). */
	public void approve(VideoJob job, List<Integer> selected, List<Integer> maps, List<Integer> pictures,
			List<Integer> answerPictures, String voice) {
		approve(job, selected, maps, pictures, answerPictures, voice, null, null);
	}

	/** As above, in the given accent ("british" or "indian") and gender ("female" or "male"); null for the default. */
	public void approve(VideoJob job, List<Integer> selected, List<Integer> maps, List<Integer> pictures,
			List<Integer> answerPictures, String voice, String accent, String gender) {
		List<GkQuestion> chosen = choose(withExtras(job.questions(), maps, pictures, answerPictures), selected);
		if (chosen.isEmpty()) {
			throw new IllegalArgumentException("Select at least one question");
		}
		if (!job.approve(chosen)) {
			throw new IllegalStateException("The questions are not waiting for review");
		}
		job.voice(voice);
		job.voiceType(accent, gender);
		job.progress("Making the video with " + chosen.size() + " questions");
		worker.submit(() -> inJob(job, () -> produce(job, chosen)));
	}

	/**
	 * Sets the user's own picture (already stored by {@link PictureUploads}) as the answer picture of the
	 * candidate at {@code index}, replacing any suggested one. Like a suggestion, it is only used when ticked.
	 */
	public AnswerPicture useUploadedPicture(VideoJob job, int index, String uploadName) {
		List<GkQuestion> candidates = job.questions();
		if (index < 0 || index >= candidates.size()) {
			throw new IllegalArgumentException("There is no question " + (index + 1));
		}
		AnswerPicture picture = new AnswerPicture(candidates.get(index).answer(), PictureUploads.url(uploadName),
				AnswerPicture.OWN, "Uploaded by you");
		if (!job.updateCandidate(index, q -> q.withAnswerPicture(picture))) {
			throw new IllegalStateException("The questions are not waiting for review");
		}
		log.info("Job {}: question {} uses the uploaded picture {}", job.id(), index + 1, uploadName);
		return picture;
	}

	/** The candidates at the given positions, without duplicates, in the order the user chose them. */
	static List<GkQuestion> choose(List<GkQuestion> candidates, List<Integer> selected) {
		return selected == null ? List.of()
				: selected.stream().distinct().filter(i -> i != null && i >= 0 && i < candidates.size())
					.map(candidates::get).toList();
	}

	/** Drops every suggested map and optional picture the user did not approve. */
	static List<GkQuestion> withExtras(List<GkQuestion> candidates, List<Integer> maps, List<Integer> pictures) {
		return withExtras(candidates, maps, pictures, null);
	}

	/** As above, also dropping answer pictures that were not kept; an approved map takes the place of a picture. */
	static List<GkQuestion> withExtras(List<GkQuestion> candidates, List<Integer> maps, List<Integer> pictures,
			List<Integer> answerPictures) {
		List<GkQuestion> result = new ArrayList<>();
		for (int i = 0; i < candidates.size(); i++) {
			GkQuestion q = candidates.get(i);
			if (q.answerMap() != null && (maps == null || !maps.contains(i))) {
				q = q.withAnswerMap(null);
			}
			if (q.answerPicture() != null
					&& (q.answerMap() != null || answerPictures == null || !answerPictures.contains(i))) {
				q = q.withAnswerPicture(null);
			}
			if (q.hasOptionalPicture() && (pictures == null || !pictures.contains(i))) {
				q = q.withVisual(null);
			}
			result.add(q);
		}
		return result;
	}

	/** Attaches free pictures of the answers; the user keeps or removes each one in review. */
	private List<GkQuestion> suggestPictures(VideoRequest request, List<GkQuestion> questions,
			Consumer<String> progress) {
		if (pictureSuggesters.isEmpty() || questions.isEmpty()) {
			return questions;
		}
		progress.accept("Looking for free pictures of the answers");
		List<GkQuestion> result = new ArrayList<>(questions);
		for (AnswerPictureSuggester suggester : pictureSuggesters) {
			try {
				suggester.suggest(request, result).forEach((i, picture) -> {
					if (i >= 0 && i < result.size() && result.get(i).answerPicture() == null) {
						result.set(i, result.get(i).withAnswerPicture(picture));
					}
				});
			}
			catch (RuntimeException ex) {
				log.warn("Answer picture suggestions failed", ex);
			}
		}
		long found = result.stream().filter(q -> q.answerPicture() != null).count();
		progress.accept(found == 0 ? "No free answer pictures found" : "Found free pictures for " + found + " answers");
		return result;
	}

	/** Attaches suggested answer maps; the user approves each one in review. */
	private List<GkQuestion> suggestMaps(VideoRequest request, List<GkQuestion> questions,
			Consumer<String> progress) {
		if (mapSuggesters.isEmpty() || questions.isEmpty()) {
			return questions;
		}
		progress.accept("Looking for questions that could show a map");
		List<GkQuestion> result = new ArrayList<>(questions);
		for (AnswerMapSuggester suggester : mapSuggesters) {
			try {
				suggester.suggest(request, result).forEach((i, map) -> {
					if (i >= 0 && i < result.size() && result.get(i).answerMap() == null) {
						result.set(i, result.get(i).withAnswerMap(map));
					}
				});
			}
			catch (RuntimeException ex) {
				log.warn("Map suggestions failed", ex);
			}
		}
		return result;
	}

	static String reviewHint(VideoRequest request, int candidates) {
		int target = Math.min(request.questionCount(), candidates);
		return "Pick " + target + " of these " + candidates + " questions, or tell me what to change.";
	}

	private void draft(VideoJob job) {
		VideoRequest request = job.request();
		String notes = questionGenerator.research(request, job::progress);
		job.sources(notes);
		int count = Math.min(request.questionCount() + EXTRA_CANDIDATES, MAX_CANDIDATES);
		List<GkQuestion> candidates = suggestPictures(request, suggestMaps(request,
				questionGenerator.generate(request, notes, count, job::progress), job::progress), job::progress);
		job.review(candidates, reviewHint(request, candidates.size()));
	}

	private void inJob(VideoJob job, ThrowingRunnable step) {
		job.running();
		MDC.put("jobId", job.id());
		MDC.put("topic", job.request().topic());
		try {
			step.run();
		}
		catch (IOException | RuntimeException ex) {
			log.error("Job {} failed", job.id(), ex);
			job.failed("Video generation failed: " + ex.getMessage());
		}
		finally {
			MDC.clear();
		}
	}

	private void produce(VideoJob job, List<GkQuestion> questions) throws IOException {
		long start = System.currentTimeMillis();
		Path jobDir = props.absoluteOutputDir().resolve("jobs").resolve(job.id());
		Files.createDirectories(jobDir);
		VideoRequest request = job.request();
		Timeline timeline = ttsService.narrate(job.id(), jobDir, request, questions, job.voice(), job.voiceType(),
				job::progress)
			.withHook(job.description());
		timeline = enrich(enrichers, request, timeline, job::progress);
		job.timeline(timeline);
		job.progress("Voice ready, video length " + Math.round(timeline.totalMs() / 1000.0) + " s");

		job.progress("Recording the video in the browser");
		Path raw = renderAgent.render(job, timeline, jobDir);

		composer.compose(job, timeline, raw, jobDir);
		saveDescription(job);
		job.done("/videos/" + job.id() + ".mp4");
		log.info("Job {} finished in {} s", job.id(), (System.currentTimeMillis() - start) / 1000);
	}

	/** Writes the upload description as videos/&lt;id&gt;.txt beside the MP4. */
	void saveDescription(VideoJob job) throws IOException {
		if (job.description() == null) {
			return;
		}
		Path file = props.absoluteOutputDir().resolve("videos").resolve(job.id() + ".txt");
		Files.createDirectories(file.getParent());
		Files.writeString(file, job.description() + System.lineSeparator(), StandardCharsets.UTF_8);
		job.progress("Upload description saved to " + file);
	}

	private interface ThrowingRunnable {

		void run() throws IOException;

	}

	@Override
	public void destroy() {
		worker.shutdownNow();
	}

}
