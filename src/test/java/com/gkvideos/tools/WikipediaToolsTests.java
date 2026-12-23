package com.gkvideos.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gkvideos.config.GkProperties;
import com.gkvideos.tools.WikipediaTools.WikiHit;

class WikipediaToolsTests {

	@Test
	void stripsMarkupAndSkipsDisambiguationPagesWhenArticlesExist() {
		String json = """
				{"query":{"search":[
				  {"title":"Ganges (disambiguation)","snippet":"<span class=\\"searchmatch\\">Ganges</span> may refer to"},
				  {"title":"Ganges","snippet":"The <span class=\\"searchmatch\\">Ganges</span> (&quot;Ganga&quot;) is a trans-boundary river of Asia."},
				  {"title":"Geography of India","snippet":"Major Himalayan rivers include the Indus &amp; Brahmaputra."}
				]}}""";

		List<WikiHit> hits = WikipediaTools.parseSearchHits(json);

		assertThat(hits).extracting(WikiHit::title).containsExactly("Ganges", "Geography of India");
		assertThat(hits.get(0).snippet()).isEqualTo("The Ganges (\"Ganga\") is a trans-boundary river of Asia.");
		assertThat(hits.get(1).snippet()).contains("Indus & Brahmaputra");
	}

	@Test
	void combinesLeadBestMatchingParagraphAndTableSearchSnippets() {
		String extract = """
				Jaipur is the capital and largest city of the Indian state of Rajasthan. Founded in 1727 by Sawai Jai Singh II, it is a popular tourist destination in India.

				Geography and climate
				Jaipur lies in eastern Rajasthan on the edge of the Thar Desert and experiences a hot semi-arid climate with monsoon rains between July and September.

				Architecture and nickname
				During the rule of Sawai Ram Singh I in 1876, the city was painted terracotta pink to welcome the Prince of Wales, earning Jaipur the famous nickname the Pink City.
				""";
		List<WikiHit> hits = List.of(
				new WikiHit("Jaipur", "known as the Pink City due to the dominant color scheme of its buildings"),
				new WikiHit("Tourism in Rajasthan", "Jaipur, Udaipur and Jodhpur form Rajasthan's major circuit."));

		String excerpt = WikipediaTools.selectExcerpt(extract, hits, "Jaipur Pink City nickname", 1200);

		assertThat(excerpt).contains("capital and largest city of the Indian state of Rajasthan")
			.contains("earning Jaipur the famous nickname the Pink City")
			.doesNotContain("hot semi-arid climate");
	}

	@Test
	void preservesTableSnippetsWhenArticleExtractOnlyHasShortIntro() {
		String extract = "This is a list of states and union territories of India ranked by area according to census data.";
		List<WikiHit> hits = List.of(
				new WikiHit("List of states and union territories of India by area",
						"UT1 Ladakh 59,146 km2 largest union territory of India since October 2019."),
				new WikiHit("Ladakh", "Ladakh is a region administered by India as a union territory."));

		String excerpt = WikipediaTools.selectExcerpt(extract, hits, "largest union territory India area", 1200);

		assertThat(excerpt).contains("Ladakh 59,146 km2 largest union territory");
	}

	@Test
	void skipsBlankAndDevanagariQueriesWithoutNetworkCalls(@TempDir Path dir) {
		GkProperties props = new GkProperties(dir, "http://localhost:8080",
				new GkProperties.Tavily("", "https://api.tavily.com", 5, 1000, 10000, "basic"),
				new GkProperties.Wikipedia(true, "http://127.0.0.1:1/unused", "test-agent", 2, 1200),
				GkProperties.Tts.edgeOnly(),
				new GkProperties.Media("ffmpeg", "ffprobe"),
				new GkProperties.Render("playwright", 720, 1280, 5, true));
		WikipediaTools tools = new WikipediaTools(props, new WebSearchLog(props));

		assertThat(tools.lookup("   ")).isEmpty();
		assertThat(tools.lookup("भारत की सबसे लंबी नदी कौन सी है?")).isEmpty();
	}

	@Test
	void rejectsUnrelatedWikipediaArticlesSoCallerFallsBackToWebSearch() {
		assertThat(WikipediaTools.isRelevant("List of longest-reigning monarchs",
				"This is a list of monarchs ranked by length of reign.",
				WikipediaTools.queryTerms("longest river entirely within India"))).isFalse();
		assertThat(WikipediaTools.isRelevant("Godavari River",
				"The Godavari is India's second longest river and longest river in peninsular India.",
				WikipediaTools.queryTerms("Godavari River longest peninsular India"))).isTrue();
	}

}
