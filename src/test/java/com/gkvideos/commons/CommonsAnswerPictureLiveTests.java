package com.gkvideos.commons;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import com.gkvideos.video.AnswerPicture;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.VideoRequest;
import com.gkvideos.visual.LicencePolicy;
import com.gkvideos.visual.VisualProperties;

/** Searches the real Wikimedia Commons for free answer pictures; enable with -Dlive=true. */
@EnabledIfSystemProperty(named = "live", matches = "true")
class CommonsAnswerPictureLiveTests {

	@TempDir
	Path cache;

	@Test
	void findsOnlyFreePicturesForRealAnswers() {
		CommonsProperties props = new CommonsProperties(true, "https://commons.wikimedia.org/w/api.php",
				"https://en.wikipedia.org/w/api.php",
				"gkVideos/1.0 (local GK quiz video generator; https://github.com/Rawatji0707/gkVideos)", cache, 800,
				300, 5_000_000, 10, true);
		LicencePolicy free = new LicencePolicy(new VisualProperties(true, List.of("pd", "cc0"), 0));
		ImageDownloader downloader = new ImageDownloader(cache, props.userAgent(), props.maxBytes(),
				Set.of("upload.wikimedia.org", "thumb.wikimedia.org"));
		CommonsAnswerPictureSuggester suggester = new CommonsAnswerPictureSuggester(
				new CommonsImageProvider(new CommonsClient(props), downloader, free, props.minWidth()), free);
		List<String> answers = List.of("Lepakshi Veerabhadra Temple", "Kailasa Temple, Ellora", "Chilika Lake",
				"Lonar Lake", "Meghalaya", "Sundarbans", "Taj Mahal", "Brihadeeswara Temple");
		List<GkQuestion> questions = answers.stream()
			.map(a -> new GkQuestion("Which one?", List.of(a, "Other A", "Other B", "Other C"), 0, ""))
			.toList();

		Map<Integer, AnswerPicture> found = suggester
			.suggest(new VideoRequest("India", answers.size(), "en", "easy", false, null), questions);

		for (int i = 0; i < answers.size(); i++) {
			AnswerPicture picture = found.get(i);
			System.out.println(answers.get(i) + " -> "
					+ (picture == null ? "no free picture" : picture.url() + " [" + picture.licence() + "] "
							+ picture.credit()));
		}
		assertThat(found.values()).allSatisfy(p -> assertThat(p.licence()).isIn("pd", "cc0"));
	}

}
