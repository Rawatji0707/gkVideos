package com.gkvideos.visual;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.QuestionVisual;
import com.gkvideos.video.VideoRequest;
import com.gkvideos.video.Visual;

class VisualResolverTests {

	private static final VisualProperties PROPS = new VisualProperties(true, List.of("pd", "cc0"), 2000);

	private final List<VisualRequest> calls = new ArrayList<>();

	private final VideoRequest english = new VideoRequest("World maps", 3, "en", null, null, "ocean");

	@Test
	void identifyPictureOfTheAnswerIsResolved() {
		GkQuestion q = question("Which country is highlighted on the map?", "Brazil",
				visual("map", "Brazil", "identify"));
		VisualResolver.Resolution result = resolver(tool("map", "pd")).resolve(q, english);
		assertThat(result.accepted()).isTrue();
		assertThat(result.question().hasPicture()).isTrue();
		assertThat(result.question().visual().resolved().plugin()).isEqualTo("map");
		assertThat(calls).singleElement().extracting(VisualRequest::subject).isEqualTo("Brazil");
	}

	@Test
	void identifyPictureOfSomethingElseDropsTheQuestion() {
		GkQuestion q = question("Which country is highlighted on the map?", "Brazil",
				visual("map", "Argentina", "identify"));
		VisualResolver.Resolution result = resolver(tool("map", "pd")).resolve(q, english);
		assertThat(result.accepted()).isFalse();
		assertThat(result.problem()).contains("must show the correct answer");
		assertThat(calls).isEmpty();
	}

	@Test
	void contextPictureOfTheAnswerBecomesIdentifyWhenTheQuestionAsksWhatIsShown() {
		GkQuestion q = question("Which country is highlighted on the map?", "Brazil",
				visual("map", "Brazil", "context"));
		VisualResolver.Resolution result = resolver(tool("map", "pd")).resolve(q, english);
		assertThat(result.question().visual().identify()).isTrue();
		assertThat(calls).singleElement().extracting(VisualRequest::identify).isEqualTo(true);
	}

	@Test
	void contextPictureOfTheAnswerIsRemovedFromAnOrdinaryQuestion() {
		GkQuestion q = question("Which country's flag shows a dragon?", "Bhutan",
				visual("map", "Bhutan", "context"));
		VisualResolver.Resolution result = resolver(tool("map", "pd")).resolve(q, english);
		assertThat(result.accepted()).isTrue();
		assertThat(result.question().visual()).isNull();
		assertThat(calls).isEmpty();
	}

	@Test
	void identifyPictureOfTheAnswerIsRemovedWhenTheQuestionDoesNotAskWhatIsShown() {
		GkQuestion q = question("Which Indian state has the largest area?", "Rajasthan",
				visual("map", "Rajasthan", "identify"));
		VisualResolver.Resolution result = resolver(tool("map", "pd")).resolve(q, english);
		assertThat(result.accepted()).isTrue();
		assertThat(result.question().visual()).isNull();
		assertThat(result.note()).contains("does not ask what is shown");
		assertThat(calls).isEmpty();
	}

	@Test
	void hindiIdentifyPictureNeedsAQuestionAboutThePicture() {
		VideoRequest hindi = new VideoRequest("भारत", 3, "hi", null, null, "ocean");
		VisualResolver resolver = resolver(tool("map", "pd"));
		GkQuestion largest = question("क्षेत्रफल में भारत का सबसे बड़ा राज्य कौन सा है?", "राजस्थान",
				visual("map", "Rajasthan", "identify"));
		assertThat(resolver.resolve(largest, hindi).question().visual()).isNull();
		GkQuestion highlighted = question("मानचित्र पर हाइलाइट किया गया राज्य कौन सा है?", "राजस्थान",
				visual("map", "Rajasthan", "identify"));
		assertThat(resolver.resolve(highlighted, hindi).question().hasPicture()).isTrue();
	}

	@Test
	void contextPictureOfTheAnswerIsRemovedWhenTheQuestionNamesIt() {
		GkQuestion q = question("Is Dispur the capital of Assam?", "Dispur", visual("map", "Dispur", "context"));
		VisualResolver.Resolution result = resolver(tool("map", "pd")).resolve(q, english);
		assertThat(result.accepted()).isTrue();
		assertThat(result.question().visual()).isNull();
		assertThat(calls).isEmpty();
	}

	@Test
	void failedUpgradedPictureKeepsTheQuestion() {
		GkQuestion q = question("Which country's flag shows a dragon?", "Bhutan",
				visual("commons", "Flag of Bhutan", "context"));
		VisualResolver.Resolution result = resolver(tool("map", "pd")).resolve(q, english);
		assertThat(result.accepted()).isTrue();
		assertThat(result.question().visual()).isNull();
	}

	@Test
	void contextPictureOfSomethingInTheQuestionIsKept() {
		GkQuestion q = question("What is the capital of Assam?", "Dispur", visual("map", "Assam", "context"));
		assertThat(resolver(tool("map", "pd")).resolve(q, english).question().hasPicture()).isTrue();
	}

	@Test
	void contextSubjectMayBeWordedDifferentlyButMustBeRelated() {
		VisualResolver resolver = resolver(tool("commons", "pd"));
		GkQuestion taj = question("Who built the Taj Mahal?", "Shah Jahan", visual("commons", "Taj Mahal, Agra", "context"));
		assertThat(resolver.resolve(taj, english).note()).startsWith("Picture from commons");
		GkQuestion other = question("Who built the Taj Mahal?", "Shah Jahan", visual("commons", "Qutub Minar", "context"));
		assertThat(resolver.resolve(other, english).note()).contains("named in the question");
	}

	@Test
	void unfreeLicencesUnknownToolsAndFailuresAreRejected() {
		GkQuestion flag = question("Whose flag is shown?", "India", visual("commons", "Flag of India", "identify"));
		assertThat(resolver(tool("commons", "cc-by-sa")).resolve(flag, english).problem()).contains("not free to use");
		assertThat(resolver(tool("map", "pd")).resolve(flag, english).problem()).contains("does not exist");
		VisualProvider broken = new VisualProvider() {
			public String id() {
				return "commons";
			}

			public String capability() {
				return "test";
			}

			public Optional<Visual> resolve(VisualRequest request) {
				throw new IllegalStateException("offline");
			}
		};
		assertThat(resolver(broken).resolve(flag, english).problem()).contains("has no picture");
	}

	@Test
	void picturesOffStripsThemAndPromptStaysEmpty() {
		VideoRequest off = new VideoRequest("World maps", 3, "en", null, null, "ocean", "off");
		GkQuestion q = question("Which country is highlighted on the map?", "Brazil",
				visual("map", "Brazil", "identify"));
		VisualResolver resolver = resolver(tool("map", "pd"));
		assertThat(resolver.resolve(q, off).question().visual()).isNull();
		assertThat(resolver.promptRules(off)).isEmpty();
		assertThat(resolver.promptRules(english)).contains("- map: test tool", "role \"identify\"")
			.doesNotContain("every question");
		assertThat(resolver.promptRules(new VideoRequest("x", 3, "en", null, null, null, "on")))
			.contains("every question");
	}

	@Test
	void selfContainedQuestionKeepsWorkingWithoutAMissingPicture() {
		VisualProvider empty = new VisualProvider() {
			public String id() {
				return "commons";
			}

			public String capability() {
				return "test";
			}

			public Optional<Visual> resolve(VisualRequest request) {
				return Optional.empty();
			}
		};
		GkQuestion standAlone = question("Which Indian state has the largest area?", "Rajasthan",
				visual("commons", "Rajasthan", "identify"));
		VisualResolver.Resolution kept = resolver(empty).resolve(standAlone, english);
		assertThat(kept.accepted()).isTrue();
		assertThat(kept.question().visual()).isNull();
	}

	@Test
	void questionThatNamesItsOwnAnswerIsRejected() {
		GkQuestion q = question("Is Brazil the highlighted country?", "Brazil", visual("map", "Brazil", "identify"));
		assertThat(resolver(tool("map", "pd")).resolve(q, english).problem()).contains("names its own answer");
	}

	private VisualResolver resolver(VisualProvider... providers) {
		return new VisualResolver(List.of(providers), PROPS, new LicencePolicy(PROPS));
	}

	private VisualProvider tool(String id, String licence) {
		return new VisualProvider() {
			public String id() {
				return id;
			}

			public String capability() {
				return "test tool";
			}

			public Optional<Visual> resolve(VisualRequest request) {
				calls.add(request);
				return Optional.of(new Visual(id, "scene", licence, "credit"));
			}
		};
	}

	private static QuestionVisual visual(String provider, String subject, String role) {
		return new QuestionVisual(provider, subject, role, null, null, null);
	}

	private static GkQuestion question(String text, String answer, QuestionVisual visual) {
		List<String> options = new ArrayList<>(List.of("Option one", "Option two", "Option three"));
		options.add(1, answer);
		return new GkQuestion(text, options, 1, answer + " is correct.", visual);
	}

}
