package com.gkvideos.commons;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gkvideos.video.AnswerMap;
import com.gkvideos.video.AnswerPicture;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.QuestionVisual;
import com.gkvideos.video.VideoRequest;
import com.gkvideos.video.Visual;
import com.gkvideos.visual.LicencePolicy;
import com.gkvideos.visual.VisualProperties;
import com.gkvideos.visual.VisualProvider;

class CommonsAnswerPictureSuggesterTests {

	private static final VideoRequest ENGLISH = new VideoRequest("Temples", 2, "en", "easy", false, null);

	private final LicencePolicy free = new LicencePolicy(new VisualProperties(true, List.of("pd", "cc0"), 0));

	private final List<String> searched = new ArrayList<>();

	/** Knows pictures for the given subjects only, each with the given licence. */
	private VisualProvider provider(String licence, String... known) {
		return new VisualProvider() {
			@Override
			public String id() {
				return "commons";
			}

			@Override
			public String capability() {
				return "";
			}

			@Override
			public Optional<Visual> resolve(com.gkvideos.visual.VisualRequest request) {
				searched.add(request.subject());
				return java.util.Arrays.asList(known).contains(request.subject())
						? Optional.of(new Visual("image", new ImageScene("/api/visual/images/x.jpg", 800, 600), licence,
								"Image: Someone · " + licence + " · Wikimedia Commons"))
						: Optional.empty();
			}
		};
	}

	private static GkQuestion question(String answer) {
		return new GkQuestion("Which one?", List.of(answer, "Other A", "Other B", "Other C"), 0, "");
	}

	@Test
	void freePicturesOfTheAnswerAreSuggestedByPosition() {
		CommonsAnswerPictureSuggester suggester = new CommonsAnswerPictureSuggester(
				provider("pd", "Lepakshi Temple"), free);

		Map<Integer, AnswerPicture> found = suggester.suggest(ENGLISH,
				List.of(question("Meenakshi Temple"), question("Lepakshi Temple")));

		assertThat(found).containsOnlyKeys(1);
		assertThat(found.get(1)).isEqualTo(new AnswerPicture("Lepakshi Temple", "/api/visual/images/x.jpg", "pd",
				"Image: Someone · pd · Wikimedia Commons"));
	}

	@Test
	void pictureThatIsNotFreeIsNeverSuggested() {
		for (String licence : List.of("cc-by", "cc-by-sa", "restricted", "unknown")) {
			CommonsAnswerPictureSuggester suggester = new CommonsAnswerPictureSuggester(
					provider(licence, "Lepakshi Temple"), free);

			assertThat(suggester.suggest(ENGLISH, List.of(question("Lepakshi Temple")))).as(licence).isEmpty();
		}
	}

	@Test
	void searchesTheMainNameWhenTheFullAnswerHasNoPicture() {
		CommonsAnswerPictureSuggester suggester = new CommonsAnswerPictureSuggester(
				provider("cc0", "Kailasa Temple"), free);

		Map<Integer, AnswerPicture> found = suggester.suggest(ENGLISH, List.of(question("Kailasa Temple, Ellora")));

		assertThat(searched).containsExactly("Kailasa Temple, Ellora", "Kailasa Temple");
		assertThat(found.get(0).subject()).isEqualTo("Kailasa Temple");
	}

	@Test
	void answersThatCannotBePicturedAreNotSearched() {
		CommonsAnswerPictureSuggester suggester = new CommonsAnswerPictureSuggester(provider("pd", "1947"), free);

		assertThat(suggester.suggest(ENGLISH, List.of(question("1947"), question("None of these"),
				question("Article 370"), question("No")))).isEmpty();
		assertThat(searched).isEmpty();
	}

	@Test
	void questionsThatAlreadyShowAPictureOrWhenPicturesAreOffGetNone() {
		Visual shown = new Visual("image", Map.of(), "pd", "x");
		GkQuestion withPicture = question("Lepakshi Temple")
			.withVisual(new QuestionVisual("commons", "Lepakshi Temple", "identify", null, null, shown));
		CommonsAnswerPictureSuggester suggester = new CommonsAnswerPictureSuggester(
				provider("pd", "Lepakshi Temple"), free);

		assertThat(suggester.suggest(ENGLISH, List.of(withPicture))).isEmpty();
		assertThat(suggester.suggest(new VideoRequest("Temples", 2, "en", "easy", false, null, VideoRequest.VISUALS_OFF),
				List.of(question("Lepakshi Temple")))).isEmpty();
	}

	@Test
	void hindiQuizzesSearchTheEnglishMapNameFirst() {
		GkQuestion hindi = question("मेघालय")
			.withAnswerMap(new AnswerMap("state", "Meghalaya", List.of(), "India"));
		CommonsAnswerPictureSuggester suggester = new CommonsAnswerPictureSuggester(provider("pd", "Meghalaya"), free);

		Map<Integer, AnswerPicture> found = suggester.suggest(
				new VideoRequest("मंदिर", 1, "hi", "easy", false, null), List.of(hindi));

		assertThat(searched).first().isEqualTo("Meghalaya");
		assertThat(found.get(0).subject()).isEqualTo("Meghalaya");
	}

	@Test
	void pictureWorthyAnswers() {
		assertThat(CommonsAnswerPictureSuggester.pictureWorthy("Chilika Lake")).isTrue();
		assertThat(CommonsAnswerPictureSuggester.pictureWorthy("मेघालय")).isTrue();
		assertThat(CommonsAnswerPictureSuggester.pictureWorthy("21 June")).isFalse();
		assertThat(CommonsAnswerPictureSuggester.pictureWorthy("All of the above.")).isFalse();
		assertThat(CommonsAnswerPictureSuggester.pictureWorthy("इनमें से कोई नहीं")).isFalse();
		assertThat(CommonsAnswerPictureSuggester.pictureWorthy("UK")).isFalse();
	}

}
