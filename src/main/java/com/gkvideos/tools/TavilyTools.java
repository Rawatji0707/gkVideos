package com.gkvideos.tools;

import java.util.List;
import java.util.Map;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.gkvideos.config.GkProperties;

@Component
public class TavilyTools {

	private final GkProperties.Tavily props;

	private final RestClient restClient;

	public TavilyTools(GkProperties properties) {
		this.props = properties.tavily();
		this.restClient = RestClient.builder().baseUrl(props.baseUrl()).build();
	}

	public boolean enabled() {
		return props.enabled();
	}

	@Tool(name = "webSearch",
			description = "Search the web for recent, factual information. Returns short results with title, url and snippet.")
	public String webSearch(@ToolParam(description = "Search query, at most 200 characters") String query,
			@ToolParam(description = "Number of results, 1 to 5", required = false) Integer maxResults) {
		List<SearchHit> hits = search(query, maxResults == null ? props.maxResults() : maxResults, false);
		if (hits.isEmpty()) {
			return "No results.";
		}
		StringBuilder text = new StringBuilder();
		for (SearchHit hit : hits) {
			text.append("- ").append(hit.title()).append(" (").append(hit.url()).append("): ").append(hit.snippet())
				.append('\n');
		}
		return text.toString();
	}

	public List<SearchHit> search(String query, int maxResults, boolean news) {
		if (!enabled()) {
			throw new IllegalStateException("TAVILY_API_KEY is not set");
		}
		int limit = Math.max(1, Math.min(maxResults, props.maxResults()));
		TavilyResponse response = restClient.post()
			.uri("/search")
			.header("Authorization", "Bearer " + props.apiKey())
			.contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("query", query, "max_results", limit, "search_depth", "basic", "topic",
					news ? "news" : "general", "include_answer", false))
			.retrieve()
			.body(TavilyResponse.class);
		if (response == null || response.results() == null) {
			return List.of();
		}
		return response.results().stream().limit(limit).map(result -> new SearchHit(result.title(), result.url(),
				trim(result.content(), props.maxSnippetChars()))).toList();
	}

	private static String trim(String text, int max) {
		if (text == null) {
			return "";
		}
		String clean = text.replaceAll("\\s+", " ").strip();
		return clean.length() <= max ? clean : clean.substring(0, max) + "...";
	}

	public record SearchHit(String title, String url, String snippet) {
	}

	record TavilyResponse(List<TavilyResult> results) {
	}

	record TavilyResult(String title, String url, String content) {
	}

}
