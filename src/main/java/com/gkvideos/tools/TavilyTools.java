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

	private final WebSearchLog searchLog;

	public TavilyTools(GkProperties properties, WebSearchLog searchLog) {
		this.props = properties.tavily();
		this.restClient = RestClient.builder().baseUrl(props.baseUrl()).build();
		this.searchLog = searchLog;
	}

	public boolean enabled() {
		return props.enabled();
	}

	@Tool(name = "webSearch",
			description = "Search the web for recent, factual information. Returns short results with title, url and snippet.")
	public String webSearch(@ToolParam(description = "Search query, at most 200 characters") String query,
			@ToolParam(description = "Number of results, 1 to 5", required = false) Integer maxResults) {
		return format(search(query, maxResults == null ? props.maxResults() : maxResults, false));
	}

	public static String format(List<SearchHit> hits) {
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

	public GkProperties.Tavily settings() {
		return props;
	}

	public List<SearchHit> searchBasic(String query, int maxResults) {
		return search(query, maxResults, false, "basic");
	}

	public List<SearchHit> search(String query, int maxResults, boolean news) {
		return search(query, maxResults, news, props.searchDepth());
	}

	public List<SearchHit> search(String query, int maxResults, boolean news, String depth) {
		if (!enabled()) {
			throw new IllegalStateException("TAVILY_API_KEY is not set");
		}
		int limit = Math.max(1, Math.min(maxResults, props.maxResults()));
		String searchDepth = depth == null || depth.isBlank() ? props.searchDepth() : depth;
		String source = news ? "news pre-search" : "Tavily (" + searchDepth + ")";
		TavilyResponse response;
		try {
			response = restClient.post()
				.uri("/search")
				.header("Authorization", "Bearer " + props.apiKey())
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("query", query, "max_results", limit, "search_depth", searchDepth, "topic",
						news ? "news" : "general", "include_answer", false))
				.retrieve()
				.body(TavilyResponse.class);
		}
		catch (RuntimeException ex) {
			searchLog.searchFailed(source, query, ex);
			throw ex;
		}
		List<TavilyResult> results = response == null || response.results() == null ? List.of()
				: response.results().stream().limit(limit).toList();
		List<SearchHit> hits = results.stream()
			.map(result -> new SearchHit(result.title(), result.url(), trim(result.content(), props.maxSnippetChars())))
			.toList();
		searchLog.search(source, query, limit, hits, results.stream().map(TavilyResult::content).toList(),
				props.maxSnippetChars());
		return hits;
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
