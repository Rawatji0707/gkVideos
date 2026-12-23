package com.gkvideos.video;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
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

	public VideoJobService(JobStore jobStore, QuestionGenerator questionGenerator, TtsService ttsService,
			RenderAgent renderAgent, FfmpegComposer composer, GkProperties props,
			ObjectProvider<TimelineEnricher> enrichers, ObjectProvider<AnswerMapSuggester> mapSuggesters) {
		this.mapSuggesters = mapSuggesters.orderedStream().toList();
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
			next.addAll(suggestMaps(job.request(), added, job::progress));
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
		List<GkQuestion> chosen = choose(withExtras(job.questions(), maps, pictures), selected);
		if (chosen.isEmpty()) {
			throw new IllegalArgumentException("Select at least one question");
		}
		if (!job.approve(chosen)) {
			throw new IllegalStateException("The questions are not waiting for review");
		}
		job.progress("Making the video with " + chosen.size() + " questions");
		worker.submit(() -> inJob(job, () -> produce(job, chosen)));
	}

	/** The candidates at the given positions, without duplicates, easiest first. */
	static List<GkQuestion> choose(List<GkQuestion> candidates, List<Integer> selected) {
		List<GkQuestion> chosen = new ArrayList<>(selected == null ? List.of()
				: selected.stream().distinct().filter(i -> i != null && i >= 0 && i < candidates.size())
					.map(candidates::get).toList());
		chosen.sort(Comparator.comparingInt(GkQuestion::difficultyRank));
		return chosen;
	}

	/** Drops every suggested map and optional picture the user did not approve. */
	static List<GkQuestion> withExtras(List<GkQuestion> candidates, List<Integer> maps, List<Integer> pictures) {
		List<GkQuestion> result = new ArrayList<>();
		for (int i = 0; i < candidates.size(); i++) {
			GkQuestion q = candidates.get(i);
			if (q.answerMap() != null && (maps == null || !maps.contains(i))) {
				q = q.withAnswerMap(null);
			}
			if (q.hasOptionalPicture() && (pictures == null || !pictures.contains(i))) {
				q = q.withVisual(null);
			}
			result.add(q);
		}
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
		List<GkQuestion> candidates = suggestMaps(request,
				questionGenerator.generate(request, notes, count, job::progress), job::progress);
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
		Timeline timeline = ttsService.narrate(job.id(), jobDir, request, questions, job::progress);
		timeline = enrich(enrichers, request, timeline, job::progress);
		job.timeline(timeline);
		job.progress("Voice ready, video length " + Math.round(timeline.totalMs() / 1000.0) + " s");

		job.progress("Recording the video in the browser");
		Path raw = renderAgent.render(job, timeline, jobDir);

		composer.compose(job, timeline, raw, jobDir);
		job.done("/videos/" + job.id() + ".mp4");
		log.info("Job {} finished in {} s", job.id(), (System.currentTimeMillis() - start) / 1000);
	}

	private interface ThrowingRunnable {

		void run() throws IOException;

	}

	@Override
	public void destroy() {
		worker.shutdownNow();
	}

}
