package com.gkvideos.tools;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Semaphore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.gkvideos.config.GkProperties;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Looks up quiz angles on English Wikipedia (free, no API key). Fetches search snippets
 * (which include text inside wiki tables) plus the top article's plain-text extract, and
 * keeps the lead summary together with the paragraph that best matches the query.
 */
@Component
public class WikipediaTools {

	private static final Logger log = LoggerFactory.getLogger(WikipediaTools.class);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final int MIN_USEFUL_CHARS = 80;

	private static final int LEAD_MAX_CHARS = 380;

	private static final int PARAGRAPH_MAX_CHARS = 240;

	private static final Set<String> STOPWORDS = Set.of("the", "and", "for", "with", "from", "that", "this", "what",
			"which", "where", "when", "who", "whom", "whose", "how", "most", "facts", "fact", "about", "into", "over",
			"under", "between", "among", "have", "has", "had", "was", "were", "are", "been", "being", "known", "called",
			"list");

	private final GkProperties.Wikipedia props;

	private final RestClient client;

	private final WebSearchLog searchLog;

	private final Semaphore permits;

	public WikipediaTools(GkProperties properties, WebSearchLog searchLog) {
		this.props = properties.wikipedia();
		this.searchLog = searchLog;
		this.permits = new Semaphore(Math.max(1, props.concurrency()));
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(Duration.ofSeconds(10));
		factory.setReadTimeout(Duration.ofSeconds(15));
		this.client = RestClient.builder()
			.requestFactory(factory)
			.baseUrl(props.apiUrl())
			.defaultHeader("User-Agent", props.userAgent())
			.build();
	}

	public boolean enabled() {
		return props.enabled();
	}

	/**
	 * Searches English Wikipedia for {@code query} and returns a focused excerpt from the best
	 * matching article, or empty when nothing useful is found so the caller can fall back.
	 */
	public Optional<TavilyTools.SearchHit> lookup(String query) {
		if (!enabled() || query == null || query.isBlank() || hasDevanagari(query)) {
			return Optional.empty();
		}
		String cleaned = clean(query);
		if (cleaned.isEmpty()) {
			return Optional.empty();
		}
		boolean acquired = false;
		try {
			permits.acquire();
			acquired = true;
			return doLookup(cleaned);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return Optional.empty();
		}
		catch (RuntimeException ex) {
			log.warn("Wikipedia lookup failed for '{}': {}", cleaned, ex.getMessage());
			searchLog.searchFailed("Wikipedia", cleaned, ex);
			return Optional.empty();
		}
		finally {
			if (acquired) {
				permits.release();
			}
		}
	}

	private Optional<TavilyTools.SearchHit> doLookup(String query) {
		String searchBody = client.get()
			.uri(b -> b.queryParam("action", "query")
				.queryParam("format", "json")
				.queryParam("formatversion", "2")
				.queryParam("list", "search")
				.queryParam("srsearch", query)
				.queryParam("srlimit", 3)
				.queryParam("srprop", "snippet")
				.build())
			.retrieve()
			.body(String.class);
		List<WikiHit> hits = parseSearchHits(searchBody);
		if (hits.isEmpty()) {
			searchLog.search("Wikipedia", query, 3, List.of(), List.of(), props.maxExcerptChars());
			return Optional.empty();
		}
		WikiHit primary = hits.get(0);
		String extractBody = client.get()
			.uri(b -> b.queryParam("action", "query")
				.queryParam("format", "json")
				.queryParam("formatversion", "2")
				.queryParam("redirects", "1")
				.queryParam("prop", "extracts")
				.queryParam("explaintext", "1")
				.queryParam("exsectionformat", "plain")
				.queryParam("exchars", 10000)
				.queryParam("titles", clean(primary.title()))
				.build())
			.retrieve()
			.body(String.class);
		WikiExtract article = parseExtract(extractBody, primary.title());
		String excerpt = selectExcerpt(article.extract(), hits, query, props.maxExcerptChars());
		Set<String> terms = queryTerms(query);
		if (excerpt.length() < MIN_USEFUL_CHARS || !isRelevant(article.title(), excerpt, terms)) {
			searchLog.search("Wikipedia (insufficient match)", query, 3, List.of(), List.of(article.extract()),
					props.maxExcerptChars());
			return Optional.empty();
		}
		TavilyTools.SearchHit hit = new TavilyTools.SearchHit(article.title(), wikiUrl(article.title()), excerpt);
		searchLog.search("Wikipedia", query, 3, List.of(hit), List.of(article.extract()), props.maxExcerptChars());
		return Optional.of(hit);
	}

	static List<WikiHit> parseSearchHits(String body) {
		JsonNode search = JSON.readTree(body == null ? "{}" : body).path("query").path("search");
		if (!search.isArray() || search.isEmpty()) {
			return List.of();
		}
		List<WikiHit> regular = new ArrayList<>();
		List<WikiHit> disambig = new ArrayList<>();
		for (JsonNode item : search) {
			String title = item.path("title").asString("").strip();
			if (title.isEmpty()) {
				continue;
			}
			WikiHit hit = new WikiHit(title, stripHtml(item.path("snippet").asString("")));
			if (title.toLowerCase(Locale.ROOT).endsWith("(disambiguation)")) {
				disambig.add(hit);
			}
			else {
				regular.add(hit);
			}
		}
		return !regular.isEmpty() ? regular : disambig;
	}

	static WikiExtract parseExtract(String body, String fallbackTitle) {
		JsonNode pages = JSON.readTree(body == null ? "{}" : body).path("query").path("pages");
		if (!pages.isArray() || pages.isEmpty() || pages.get(0).path("missing").asBoolean(false)) {
			return new WikiExtract(fallbackTitle, "");
		}
		JsonNode page = pages.get(0);
		String title = page.path("title").asString(fallbackTitle).strip();
		return new WikiExtract(title.isEmpty() ? fallbackTitle : title, page.path("extract").asString(""));
	}

	/**
	 * Combines the article's lead summary, the body paragraph with the strongest query keyword
	 * overlap, and search snippets (which preserve text from Wikipedia tables).
	 */
	static String selectExcerpt(String extract, List<WikiHit> hits, String query, int maxChars) {
		List<String> paragraphs = splitParagraphs(extract);
		StringBuilder out = new StringBuilder();
		int leadCount = 0;
		for (String p : paragraphs) {
			if (out.length() == 0) {
				out.append(trimAtSentence(p, Math.min(LEAD_MAX_CHARS, maxChars)));
				leadCount++;
			}
			else if (out.length() < 120 && out.length() + 1 + p.length() <= LEAD_MAX_CHARS) {
				out.append(' ').append(p);
				leadCount++;
			}
			else {
				break;
			}
		}
		Set<String> terms = queryTerms(query);
		String bestParagraph = bestParagraph(paragraphs.subList(leadCount, paragraphs.size()), terms, out.toString());
		if (!bestParagraph.isEmpty()) {
			appendWithin(out, bestParagraph, PARAGRAPH_MAX_CHARS, maxChars);
		}
		if (!hits.isEmpty() && !hits.get(0).snippet().isEmpty() && !alreadyCovered(out.toString(), hits.get(0).snippet())) {
			appendWithin(out, "Match: " + hits.get(0).snippet(), 320, maxChars);
		}
		if (hits.size() > 1 && !hits.get(1).snippet().isEmpty() && out.length() + 80 < maxChars) {
			appendWithin(out, "Related (" + hits.get(1).title() + "): " + hits.get(1).snippet(), 280, maxChars);
		}
		return out.toString().strip();
	}

	private static List<String> splitParagraphs(String extract) {
		if (extract == null || extract.isBlank()) {
			return List.of();
		}
		List<String> list = new ArrayList<>();
		for (String raw : extract.split("\\r?\\n+")) {
			String clean = raw.replaceAll("\\s+", " ").strip();
			// Skip short section headings; keep real prose sentences.
			if (clean.length() >= 45 && (clean.contains(".") || clean.length() >= 90)) {
				list.add(clean);
			}
		}
		return list;
	}

	private static String bestParagraph(List<String> candidates, Set<String> terms, String lead) {
		if (candidates.isEmpty() || terms.isEmpty()) {
			return "";
		}
		String leadLower = lead.toLowerCase(Locale.ROOT);
		String best = "";
		int bestScore = 0;
		for (String p : candidates) {
			String lower = p.toLowerCase(Locale.ROOT);
			if (leadLower.contains(lower)) {
				continue;
			}
			int score = 0;
			for (String term : terms) {
				if (lower.contains(term)) {
					score += leadLower.contains(term) ? 1 : 3;
				}
			}
			if (score > bestScore) {
				bestScore = score;
				best = p;
			}
		}
		return bestScore >= 2 ? best : "";
	}

	static boolean isRelevant(String title, String excerpt, Set<String> terms) {
		if (terms.isEmpty()) {
			return true;
		}
		String combined = (title + " " + excerpt).toLowerCase(Locale.ROOT);
		long matched = terms.stream().filter(combined::contains).count();
		int required = Math.max(1, (int) Math.ceil(terms.size() * 0.6));
		return matched >= required;
	}

	static Set<String> queryTerms(String query) {
		Set<String> terms = new LinkedHashSet<>();
		if (query == null) {
			return terms;
		}
		Arrays.stream(query.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
			.filter(w -> w.length() >= 3 && !STOPWORDS.contains(w))
			.forEach(terms::add);
		return terms;
	}

	private static boolean alreadyCovered(String existing, String snippet) {
		String normExisting = existing.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ");
		String probe = snippet.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").strip();
		if (probe.length() > 45) {
			probe = probe.substring(0, 45).strip();
		}
		return !probe.isEmpty() && normExisting.contains(probe);
	}

	private static void appendWithin(StringBuilder out, String addition, int partLimit, int totalLimit) {
		int remaining = totalLimit - out.length() - (out.isEmpty() ? 0 : 1);
		if (remaining < 60) {
			return;
		}
		String trimmed = trimAtSentence(addition, Math.min(partLimit, remaining));
		if (!trimmed.isEmpty()) {
			if (!out.isEmpty()) {
				out.append('\n');
			}
			out.append(trimmed);
		}
	}

	private static String trimAtSentence(String text, int max) {
		if (text.length() <= max) {
			return text;
		}
		int dot = text.lastIndexOf(". ", max);
		return dot >= max / 2 ? text.substring(0, dot + 1) : text.substring(0, max).strip() + "...";
	}

	static String stripHtml(String html) {
		if (html == null || html.isBlank()) {
			return "";
		}
		return html.replaceAll("<[^>]*>", " ")
			.replace("&quot;", "\"")
			.replace("&#039;", "'")
			.replace("&apos;", "'")
			.replace("&amp;", "&")
			.replace("&lt;", "<")
			.replace("&gt;", ">")
			.replace("&nbsp;", " ")
			.replaceAll("\\s+", " ")
			.strip();
	}

	private static String wikiUrl(String title) {
		return "https://en.wikipedia.org/wiki/"
				+ URLEncoder.encode(title.replace(' ', '_'), StandardCharsets.UTF_8).replace("+", "%20");
	}

	private static boolean hasDevanagari(String text) {
		return text.codePoints().anyMatch(c -> c >= 0x0900 && c <= 0x097F);
	}

	/** Braces and pipes would be read as URI template variables or multi-title separators. */
	static String clean(String query) {
		return query.replaceAll("[{}|\\[\\]#<>]", " ").replaceAll("\\s+", " ").strip();
	}

	record WikiHit(String title, String snippet) {
	}

	record WikiExtract(String title, String extract) {
	}

}
