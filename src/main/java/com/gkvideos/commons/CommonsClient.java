package com.gkvideos.commons;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.gkvideos.visual.LicencePolicy;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Small client for the Wikimedia Commons and Wikipedia APIs (free, no key needed). */
public class CommonsClient {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String METADATA = "License|LicenseShortName|Artist|NonFree";

	private final CommonsProperties props;

	private final RestClient commons;

	private final RestClient wikipedia;

	public CommonsClient(CommonsProperties props) {
		this.props = props;
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(Duration.ofSeconds(10));
		factory.setReadTimeout(Duration.ofSeconds(20));
		this.commons = RestClient.builder().requestFactory(factory).baseUrl(props.apiUrl())
			.defaultHeader("User-Agent", props.userAgent()).build();
		this.wikipedia = RestClient.builder().requestFactory(factory).baseUrl(props.wikipediaApiUrl())
			.defaultHeader("User-Agent", props.userAgent()).build();
	}

	/** Files whose title is exactly the subject, for example "File:Flag of India.svg". */
	public List<CommonsFile> exactFiles(String subject) {
		String name = clean(subject);
		return files(String.join("|", "File:" + name + ".svg", "File:" + name + ".png", "File:" + name + ".jpg"));
	}

	/** The main picture of the subject's English Wikipedia article, if it has one. */
	public List<CommonsFile> articleImage(String subject) {
		String body = wikipedia.get().uri(b -> b.queryParam("action", "query").queryParam("format", "json")
			.queryParam("formatversion", "2").queryParam("redirects", "1").queryParam("prop", "pageimages")
			.queryParam("piprop", "name").queryParam("titles", clean(subject)).build())
			.retrieve().body(String.class);
		JsonNode pages = JSON.readTree(body == null ? "{}" : body).path("query").path("pages");
		Optional<String> image = pages.isArray() && !pages.isEmpty()
				? Optional.of(pages.get(0).path("pageimage").asString("")).filter(s -> !s.isBlank()) : Optional.empty();
		return image.map(name -> files("File:" + name)).orElse(List.of());
	}

	/** Files found by searching Commons for the subject, best match first. */
	public List<CommonsFile> search(String subject) {
		String body = commons.get().uri(b -> withImageInfo(b.queryParam("generator", "search")
			.queryParam("gsrnamespace", "6").queryParam("gsrlimit", props.searchLimit())
			.queryParam("gsrsearch", clean(subject))).build())
			.retrieve().body(String.class);
		return parse(body, true);
	}

	private List<CommonsFile> files(String titles) {
		String body = commons.get().uri(b -> withImageInfo(b.queryParam("titles", titles)).build())
			.retrieve().body(String.class);
		return parse(body, false);
	}

	private org.springframework.web.util.UriBuilder withImageInfo(org.springframework.web.util.UriBuilder b) {
		return b.queryParam("action", "query").queryParam("format", "json").queryParam("formatversion", "2")
			.queryParam("prop", "imageinfo").queryParam("iiprop", "url|mime|size|extmetadata")
			.queryParam("iiurlwidth", props.thumbWidth()).queryParam("iiextmetadatafilter", METADATA);
	}

	static List<CommonsFile> parse(String body, boolean byIndex) {
		JsonNode pages = JSON.readTree(body == null ? "{}" : body).path("query").path("pages");
		List<JsonNode> list = new ArrayList<>();
		pages.forEach(list::add);
		if (byIndex) {
			list.sort(Comparator.comparingInt(p -> p.path("index").asInt(Integer.MAX_VALUE)));
		}
		List<CommonsFile> files = new ArrayList<>();
		for (JsonNode page : list) {
			JsonNode info = page.path("imageinfo").path(0);
			if (page.path("missing").asBoolean(false) || info.isMissingNode()) {
				continue;
			}
			JsonNode meta = info.path("extmetadata");
			String licence = LicencePolicy.normalize(value(meta, "License"), value(meta, "LicenseShortName"));
			String thumb = info.path("thumburl").asString(info.path("url").asString(""));
			int width = info.path("thumbwidth").asInt(info.path("width").asInt(0));
			int height = info.path("thumbheight").asInt(info.path("height").asInt(0));
			files.add(new CommonsFile(page.path("title").asString(""), thumb, width, height,
					info.path("mime").asString(""), licence, value(meta, "LicenseShortName"),
					plain(value(meta, "Artist")), "true".equalsIgnoreCase(value(meta, "NonFree").strip()),
					info.path("descriptionurl").asString("")));
		}
		return files;
	}

	private static String value(JsonNode meta, String field) {
		return meta.path(field).path("value").asString("");
	}

	/** Artist names come as HTML; keep the text only. */
	static String plain(String html) {
		String text = html.replaceAll("<[^>]*>", " ").replace("&amp;", "&").replace("&nbsp;", " ")
			.replaceAll("\\s+", " ").strip();
		return text.length() > 60 ? text.substring(0, 57) + "..." : text;
	}

	/** Braces would be read as URI template variables. */
	private static String clean(String subject) {
		return subject.replaceAll("[{}|\\[\\]#<>]", " ").replaceAll("\\s+", " ").strip();
	}

}
