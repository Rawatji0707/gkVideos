package com.gkvideos.video;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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

	private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("video-job").factory());

	private final JobStore jobStore;

	private final QuestionGenerator questionGenerator;

	private final TtsService ttsService;

	private final RenderAgent renderAgent;

	private final FfmpegComposer composer;

	private final GkProperties props;

	private final List<TimelineEnricher> enrichers;

	public VideoJobService(JobStore jobStore, QuestionGenerator questionGenerator, TtsService ttsService,
			RenderAgent renderAgent, FfmpegComposer composer, GkProperties props,
			ObjectProvider<TimelineEnricher> enrichers) {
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

	public VideoJob submit(VideoRequest request) {
		VideoJob job = jobStore.create(request);
		job.progress("Queued: " + request.questionCount() + " " + request.difficulty() + " questions on "
				+ request.topic() + " (" + (request.hindi() ? "Hindi" : "English") + ")");
		worker.submit(() -> run(job));
		return job;
	}

	private void run(VideoJob job) {
		job.running();
		long start = System.currentTimeMillis();
		MDC.put("jobId", job.id());
		MDC.put("topic", job.request().topic());
		try {
			Path jobDir = props.absoluteOutputDir().resolve("jobs").resolve(job.id());
			Files.createDirectories(jobDir);
			VideoRequest request = job.request();

			String notes = questionGenerator.research(request, job::progress);
			List<GkQuestion> questions = questionGenerator.generate(request, notes, job::progress);
			job.questions(questions);
			job.progress("Questions ready: " + questions.size());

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
		catch (IOException | RuntimeException ex) {
			log.error("Job {} failed", job.id(), ex);
			job.failed("Video generation failed: " + ex.getMessage());
		}
		finally {
			MDC.clear();
		}
	}

	@Override
	public void destroy() {
		worker.shutdownNow();
	}

}
