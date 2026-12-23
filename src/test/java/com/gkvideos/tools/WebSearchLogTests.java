package com.gkvideos.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.MDC;

import com.gkvideos.config.GkProperties;
import com.gkvideos.video.GkQuestion;

class WebSearchLogTests {

	@Test
	void appendsSearchesNotesAndQuestions(@TempDir Path dir) throws Exception {
		GkProperties props = new GkProperties(dir, "http://localhost:8080",
				new GkProperties.Tavily("", "https://api.tavily.com", 5, 1000, 6000, "basic"),
				new GkProperties.Wikipedia(false, "https://en.wikipedia.org/w/api.php", "test", 2, 1200),
				GkProperties.Tts.edgeOnly(),
				new GkProperties.Media("ffmpeg", "ffprobe"), new GkProperties.Render("playwright", 720, 1280, 5, true));
		WebSearchLog searchLog = new WebSearchLog(props);
		MDC.put("jobId", "abc12345");
		MDC.put("topic", "Indian rivers");
		try {
			searchLog.search("model webSearch tool", "longest river in India", 5,
					List.of(new TavilyTools.SearchHit("Ganga", "https://example.org/ganga", "The Ganga is...")),
					List.of("The Ganga is the longest river in India at 2,525 km."), 300);
			searchLog.sources("[S1] Ganga\nURL: https://example.org/ganga\nThe Ganga is the longest river in India.");
			searchLog.questions(List.of(new GkQuestion("Which is the longest river in India?",
					List.of("Yamuna", "Ganga", "Godavari", "Krishna"), 1, "The Ganga is 2,525 km long.")));
		}
		finally {
			MDC.clear();
		}

		String text = Files.readString(dir.resolve("websearch.log"), StandardCharsets.UTF_8);
		assertThat(text).contains("Job         : abc12345  topic: Indian rivers")
			.contains("Query       : longest river in India")
			.contains("Full content: The Ganga is the longest river in India at 2,525 km.")
			.contains("SOURCES passed to question writing")
			.contains("B) Ganga   <-- model's answer");
	}

}
