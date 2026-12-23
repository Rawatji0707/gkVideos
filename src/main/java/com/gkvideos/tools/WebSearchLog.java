package com.gkvideos.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import com.gkvideos.config.GkProperties;
import com.gkvideos.video.GkQuestion;

/**
 * Appends every web search (query plus results) and the research notes built from them to
 * one text file, so wrong quiz answers can be traced back to what the model actually read.
 * Entries are tagged with the {@code jobId} and {@code topic} MDC values of the running job.
 */
@Component
public class WebSearchLog {

	private static final Logger log = LoggerFactory.getLogger(WebSearchLog.class);

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	private static final String RULE = "=".repeat(100);

	private final Path file;

	public WebSearchLog(GkProperties props) {
		this.file = props.absoluteOutputDir().resolve("websearch.log");
		log.info("Web search results will be appended to {}", file);
	}

	public Path file() {
		return file;
	}

	public void search(String source, String query, int maxResults, List<TavilyTools.SearchHit> hits,
			List<String> fullContents, int snippetChars) {
		StringBuilder entry = header("WEB SEARCH (" + source + ")");
		entry.append("Query       : ").append(query).append('\n');
		entry.append("Max results : ").append(maxResults).append('\n');
		entry.append("Results     : ").append(hits.size())
			.append(" (the model sees each snippet cut to ").append(snippetChars).append(" chars)\n");
		for (int i = 0; i < hits.size(); i++) {
			TavilyTools.SearchHit hit = hits.get(i);
			entry.append("\n[").append(i + 1).append("] ").append(hit.title()).append('\n');
			entry.append("    URL         : ").append(hit.url()).append('\n');
			entry.append("    Model saw   : ").append(hit.snippet()).append('\n');
			String full = i < fullContents.size() ? fullContents.get(i) : "";
			if (full != null && !full.isBlank() && !full.strip().equals(hit.snippet())) {
				entry.append("    Full content: ").append(full.replaceAll("\\s+", " ").strip()).append('\n');
			}
		}
		append(entry);
	}

	public void searchFailed(String source, String query, Exception error) {
		StringBuilder entry = header("WEB SEARCH FAILED (" + source + ")");
		entry.append("Query : ").append(query).append('\n');
		entry.append("Error : ").append(error.getMessage()).append('\n');
		append(entry);
	}

	public void plan(List<String> angles) {
		StringBuilder entry = header("PLANNED ANGLES (famous topics chosen before searching)");
		angles.forEach(line -> entry.append(line).append('\n'));
		append(entry);
	}

	public void sources(String sources) {
		StringBuilder entry = header("SOURCES passed to question writing (raw search results, not summarised)");
		entry.append(sources == null || sources.isBlank() ? "(none)" : sources.strip()).append('\n');
		append(entry);
	}

	public void verification(int attempt, List<String> verdicts) {
		StringBuilder entry = header("VERIFICATION against sources (attempt " + attempt + ")");
		verdicts.forEach(line -> entry.append(line).append('\n'));
		append(entry);
	}

	public void judgments(int attempt, List<String> lines) {
		StringBuilder entry = header("EDITOR JUDGMENT (attempt " + attempt + ")");
		lines.forEach(line -> entry.append(line).append('\n'));
		append(entry);
	}

	public void questions(List<GkQuestion> questions) {
		StringBuilder entry = header("GENERATED QUESTIONS (check these answers against the results above)");
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion q = questions.get(i);
			entry.append("\nQ").append(i + 1).append(": ").append(q.question()).append('\n');
			for (int o = 0; o < q.options().size(); o++) {
				entry.append("    ").append((char) ('A' + o)).append(") ").append(q.options().get(o))
					.append(o == q.answerIndex() ? "   <-- model's answer" : "").append('\n');
			}
			entry.append("    Explanation: ").append(q.explanation()).append('\n');
			if (q.hasPicture()) {
				entry.append("    Picture    : ").append(q.visual().provider()).append(" \"")
					.append(q.visual().subject()).append("\" (").append(q.visual().role()).append(", licence ")
					.append(q.visual().resolved().licence()).append(") ")
					.append(q.visual().resolved().attribution()).append('\n');
			}
		}
		append(entry);
	}

	private static StringBuilder header(String title) {
		StringBuilder entry = new StringBuilder("\n").append(RULE).append('\n');
		entry.append(LocalDateTime.now().format(TIME)).append("  ").append(title).append('\n');
		String jobId = MDC.get("jobId");
		if (jobId != null) {
			entry.append("Job         : ").append(jobId).append("  topic: ").append(MDC.get("topic")).append('\n');
		}
		return entry.append(RULE).append('\n');
	}

	private synchronized void append(StringBuilder entry) {
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, entry, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
					StandardOpenOption.APPEND);
			log.info("Web search details appended to {}", file);
		}
		catch (IOException ex) {
			log.warn("Could not write web search log {}: {}", file, ex.getMessage());
		}
	}

}
