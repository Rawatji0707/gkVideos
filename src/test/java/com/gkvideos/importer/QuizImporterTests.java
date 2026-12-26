package com.gkvideos.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gkvideos.video.GkQuestion;

class QuizImporterTests {

	private static final String GANESH_PASTE = resource("ganesh-quiz.txt");

	private static final String GANESH_REPLY = resource("ganesh-reply.json");

	@Test
	void importsEveryQuestionOfAHindiChatGptQuizWordForWord() {
		QuizImporter.Result result = QuizImporter.fromReply(GANESH_PASTE, GANESH_REPLY);

		assertThat(result.problems()).isEmpty();
		assertThat(result.notes()).isEmpty();
		assertThat(result.topic()).isEqualTo("भगवान गणेश");
		assertThat(result.questions()).hasSize(10);
		GkQuestion vehicle = result.questions().get(2);
		assertThat(vehicle.question()).isEqualTo("भगवान गणेश का वाहन कौन-सा है?");
		assertThat(vehicle.options()).containsExactlyInAnyOrder("गरुड़", "नंदी", "मूषक", "सिंह");
		assertThat(vehicle.answer()).isEqualTo("मूषक");
		assertThat(vehicle.explanation()).isEmpty();
		assertThat(result.questions().get(9).answer()).isEqualTo("वे विघ्नहर्ता हैं और बाधाएँ दूर करते हैं");
	}

	@Test
	void rewordedOrInventedQuestionsAreLeftOut() {
		String reply = """
				{"topic": null, "questions": [
				{"question": "भगवान गणेश का वाहन कौन-सा है?", "options": ["गरुड़", "नंदी", "मूषक", "सिंह"],
				 "correctAnswer": "मूषक"},
				{"question": "गणेश जी का वाहन क्या है?", "options": ["गरुड़", "नंदी", "मूषक", "सिंह"],
				 "correctAnswer": "मूषक"},
				{"question": "भगवान गणेश के भाई कौन हैं?", "options": ["भगवान कार्तिकेय", "भगवान हनुमान",
				 "भगवान परशुराम", "भगवान राम"], "correctAnswer": "भगवान कार्तिकेय"}
				]}""";

		QuizImporter.Result result = QuizImporter.fromReply(GANESH_PASTE, reply);

		assertThat(result.questions()).extracting(GkQuestion::question)
			.containsExactly("भगवान गणेश का वाहन कौन-सा है?");
		assertThat(result.problems()).hasSize(2);
		assertThat(result.problems().get(0)).startsWith("Q2 was left out").contains("गणेश जी का वाहन क्या है?");
		assertThat(result.problems().get(1)).startsWith("Q3 was left out").contains("भगवान राम");
		assertThat(result.topic()).isNull();
	}

	@Test
	void numbersAndOptionLettersTheModelKeptAreRemoved() {
		String paste = """
				**Q1. Which river is the longest in India?**
				(a) Yamuna  (b) Ganga  (c) Godavari  (d) Narmada
				Answer key: 1-b""";
		String reply = """
				```json
				{"questions": [{"question": "Q1. Which river is the longest in India?",
				 "options": ["(a) Yamuna", "(b) Ganga", "(c) Godavari", "(d) Narmada"], "correctAnswer": "(b) Ganga"}]}
				```""";

		QuizImporter.Result result = QuizImporter.fromReply(paste, reply);

		assertThat(result.problems()).isEmpty();
		GkQuestion q = result.questions().get(0);
		assertThat(q.question()).isEqualTo("Which river is the longest in India?");
		assertThat(q.options()).containsExactlyInAnyOrder("Yamuna", "Ganga", "Godavari", "Narmada");
		assertThat(q.answer()).isEqualTo("Ganga");
	}

	@Test
	void invalidQuestionsAreReportedWithTheirNumber() {
		String paste = "1. Capital of India?\nA) Delhi B) Mumbai C) Delhi D) Pune\nAnswer: A";
		String reply = "{\"questions\": [{\"question\": \"Capital of India?\", \"options\": [\"Delhi\", \"Mumbai\","
				+ " \"Delhi\", \"Pune\"], \"correctAnswer\": \"Delhi\"}]}";

		QuizImporter.Result result = QuizImporter.fromReply(paste, reply);

		assertThat(result.questions()).isEmpty();
		assertThat(result.problems()).containsExactly("Q1 has duplicate options");
	}

	@Test
	void answerMarkedInThePasteWinsOverTheConvertersPick() {
		String wrong = GANESH_REPLY.replace("\"correctAnswer\": \"मूषक\"", "\"correctAnswer\": \"नंदी\"");

		QuizImporter.Result result = QuizImporter.fromReply(GANESH_PASTE, wrong);

		assertThat(result.questions()).hasSize(10);
		assertThat(result.questions().get(2).answer()).isEqualTo("मूषक");
		assertThat(result.notes()).containsExactly("Q3: answer set to \"मूषक\" as marked in your paste");
		assertThat(result.problems()).isEmpty();
	}

	@Test
	void letterAnswersUseThePastesOptionOrderNotTheConverters() {
		String paste = """
				प्रश्न 1: भगवान शिव के गले में कौन-सा नाग विराजमान रहता है?
				(क) शेषनाग
				(ख) वासुकि
				(ग) तक्षक
				(घ) कालिया
				सही उत्तर: (ख)""";
		String reply = "{\"questions\": [{\"question\": \"भगवान शिव के गले में कौन-सा नाग विराजमान रहता है?\","
				+ " \"options\": [\"वासुकि\", \"शेषनाग\", \"तक्षक\", \"कालिया\"], \"correctAnswer\": \"B\"}]}";

		QuizImporter.Result result = QuizImporter.fromReply(paste, reply);

		// The converter's "B" points at शेषनाग in its own reordered list; (ख) in the paste is वासुकि.
		assertThat(result.questions().get(0).answer()).isEqualTo("वासुकि");
		assertThat(result.notes()).containsExactly("Q1: answer set to \"वासुकि\" as marked in your paste");
	}

	@Test
	void tickedOptionsAndAnswerKeysAreRead() {
		String ticked = """
				1. Which planet is the largest?
				A) Mars
				B) Jupiter ✅
				C) Venus
				D) Earth""";
		String reply = "{\"questions\": [{\"question\": \"Which planet is the largest?\", \"options\": [\"Mars\","
				+ " \"Jupiter\", \"Venus\", \"Earth\"], \"correctAnswer\": \"Mars\"}]}";
		assertThat(QuizImporter.fromReply(ticked, reply).questions().get(0).answer()).isEqualTo("Jupiter");

		String keyed = """
				1. Which planet is the largest?
				a) Mars  b) Jupiter  c) Venus  d) Earth
				2. Which planet is the hottest?
				a) Mars  b) Jupiter  c) Venus  d) Mercury

				Answers: 1-b, 2-c""";
		String two = "{\"questions\": [{\"question\": \"Which planet is the largest?\", \"options\": [\"Mars\","
				+ " \"Jupiter\", \"Venus\", \"Earth\"], \"correctAnswer\": \"Earth\"}, {\"question\": \"Which planet is"
				+ " the hottest?\", \"options\": [\"Mars\", \"Jupiter\", \"Venus\", \"Mercury\"], \"correctAnswer\":"
				+ " \"Mercury\"}]}";
		QuizImporter.Result result = QuizImporter.fromReply(keyed, two);
		assertThat(result.questions()).extracting(GkQuestion::answer).containsExactly("Jupiter", "Venus");
		assertThat(result.notes()).hasSize(2);
	}

	@Test
	void questionsWithNoMarkedAnswerAreKeptButFlagged() {
		String paste = "1. Which planet is the largest?\nA) Mars\nB) Jupiter\nC) Venus\nD) Earth";
		String reply = "{\"questions\": [{\"question\": \"Which planet is the largest?\", \"options\": [\"Mars\","
				+ " \"Jupiter\", \"Venus\", \"Earth\"], \"correctAnswer\": \"Jupiter\"}]}";

		QuizImporter.Result result = QuizImporter.fromReply(paste, reply);

		assertThat(result.questions().get(0).answer()).isEqualTo("Jupiter");
		assertThat(result.notes()).singleElement().asString().startsWith("Q1: no answer is marked");
	}

	@Test
	void chatGptFactsLayoutKeepsTheAnswerExplanationAndDescription() {
		String paste = """
				Description: India is full of mind-blowing secrets! How many of these facts do you know?

				Q1. Which Indian lake is famous for being the largest brackish water lagoon in the country?

				A. Dal Lake
				B. Chilika Lake
				C. Wular Lake
				D. Sambhar Lake

				ANSWER: CHILIKA LAKE!

				Located in Odisha, Chilika is India's largest brackish water lagoon. It is also a paradise for birds.""";
		String reply = "{\"topic\": null, \"questions\": [{\"question\": \"Which Indian lake is famous for being the"
				+ " largest brackish water lagoon in the country?\", \"options\": [\"Dal Lake\", \"Chilika Lake\","
				+ " \"Wular Lake\", \"Sambhar Lake\"], \"correctAnswer\": \"Chilika Lake\", \"explanation\": \"Located"
				+ " in Odisha, Chilika is India's largest brackish water lagoon. It is also a paradise for birds.\"}]}";

		QuizImporter.Result result = QuizImporter.fromReply(paste, reply);

		assertThat(result.problems()).isEmpty();
		assertThat(result.notes()).isEmpty();
		GkQuestion q = result.questions().get(0);
		assertThat(q.answer()).isEqualTo("Chilika Lake");
		assertThat(q.caption()).isEqualTo("Located in Odisha, Chilika is India's largest brackish water lagoon.");
		assertThat(result.description())
			.isEqualTo("India is full of mind-blowing secrets! How many of these facts do you know?");
	}

	@Test
	void letterAndTextAnswersWithShortHookDescription() {
		String paste = """
				Description: India's Temple Mysteries! 🔱

				Q1. Which Indian temple is famous for a mysterious pillar that hangs above the ground without fully touching it?

				A. Brihadeeswara Temple
				B. Lepakshi Veerabhadra Temple
				C. Meenakshi Temple
				D. Jagannath Temple

				ANSWER: B. LEPAKSHI VEERABHADRA TEMPLE!

				The temple has a famous hanging pillar that barely touches the floor. Visitors have traditionally tried passing cloth underneath it, making it an architectural wonder!

				Q2. Which Indian temple was carved out of a single massive rock, from top to bottom?

				A. Somnath Temple
				B. Kailasa Temple, Ellora
				C. Kedarnath Temple
				D. Sun Temple, Konark

				ANSWER: B. KAILASA TEMPLE, ELLORA!

				This incredible structure was carved directly from a single rock formation. Instead of building it stone by stone, ancient craftsmen removed enormous amounts of rock to create it!""";
		// The converter picks the wrong options on purpose; the paste's ANSWER lines must win.
		String reply = "{\"topic\": \"Indian temples\", \"questions\": [{\"question\": \"Which Indian temple is famous"
				+ " for a mysterious pillar that hangs above the ground without fully touching it?\", \"options\":"
				+ " [\"Brihadeeswara Temple\", \"Lepakshi Veerabhadra Temple\", \"Meenakshi Temple\", \"Jagannath Temple\"],"
				+ " \"correctAnswer\": \"Meenakshi Temple\", \"explanation\": \"The temple has a famous hanging pillar that"
				+ " barely touches the floor. Visitors have traditionally tried passing cloth underneath it.\"},"
				+ " {\"question\": \"Which Indian temple was carved out of a single massive rock, from top to bottom?\","
				+ " \"options\": [\"Somnath Temple\", \"Kailasa Temple, Ellora\", \"Kedarnath Temple\", \"Sun Temple,"
				+ " Konark\"], \"correctAnswer\": \"Sun Temple, Konark\", \"explanation\": \"This incredible structure was"
				+ " carved directly from a single rock formation.\"}]}";

		QuizImporter.Result result = QuizImporter.fromReply(paste, reply);

		assertThat(result.problems()).isEmpty();
		assertThat(result.questions()).extracting(GkQuestion::answer)
			.containsExactly("Lepakshi Veerabhadra Temple", "Kailasa Temple, Ellora");
		assertThat(result.questions().get(0).caption())
			.isEqualTo("The temple has a famous hanging pillar that barely touches the floor.");
		assertThat(result.description()).isEqualTo("India's Temple Mysteries! 🔱");
	}

	@Test
	void descriptionMayRunOverSeveralLinesOrBeMissing() {
		assertThat(QuizImporter.description("**Description:**\nLine one\nLine two\n\nQ1. Next?"))
			.isEqualTo("Line one\nLine two");
		assertThat(QuizImporter.description("Q1. What?\nA) x")).isNull();
	}

	@Test
	void unreadableReplyIsAProblemNotAnError() {
		QuizImporter.Result result = QuizImporter.fromReply(GANESH_PASTE, "Sorry, I cannot help with that.");
		assertThat(result.questions()).isEmpty();
		assertThat(result.problems()).singleElement().asString().startsWith("the quiz could not be read");
	}

	@Test
	void normalizeIgnoresPunctuationDandaAndMarkdown() {
		assertThat(QuizImporter.normalize("**भारत की राजधानी।**  क्या है?")).isEqualTo(" भारत की राजधानी क्या है ");
	}

	private static String resource(String name) {
		try (InputStream in = QuizImporterTests.class.getResourceAsStream("/import/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
