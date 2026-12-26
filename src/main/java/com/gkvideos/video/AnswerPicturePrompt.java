package com.gkvideos.video;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A ready-to-paste prompt for an image generator (Gemini, ChatGPT and the like) that pictures a
 * question's answer the way the answer card shows it: a small landscape tile beside the fact, or a
 * wide banner without one. The style follows what the answer is; real people and history are
 * painted rather than photorealistic, so nothing passes for a real photo or a real likeness.
 */
public final class AnswerPicturePrompt {

	enum Kind {

		PERSON, HISTORY, PLACE, LIVING, OTHER

	}

	private static final Pattern PERSON = Pattern.compile(
			"(^|\\W)(who|whom|whose)\\W|\\b(scientist|poet|author|writer|king|queen|emperor|ruler|leader|freedom fighter|"
					+ "president|prime minister|founder|inventor|player|cricketer|athlete|singer|actor|saint|guru)\\b"
					+ "|कौन|किसने|किसे|किसको");

	private static final Pattern HISTORY = Pattern.compile(
			"\\b(battle|war|revolt|movement|treaty|dynasty|empire|kingdom|massacre|satyagraha|independence|ancient|"
					+ "century|era|period)\\b|युद्ध|आंदोलन|साम्राज्य|वंश");

	private static final Pattern PLACE = Pattern.compile(
			"\\b(temple|fort|palace|lake|river|mountain|peak|hill|valley|city|town|village|state|capital|monument|"
					+ "national park|sanctuary|park|reserve|waterfall|falls|island|desert|forest|beach|cave|caves|stupa|"
					+ "mosque|church|gurudwara|dam|bridge|tower|gate|lagoon|glacier|plateau|delta|sea|ocean|bay|"
					+ "landmark|heritage site|step ?well|stadium)\\b|मंदिर|किला|महल|झील|नदी|पर्वत|पहाड़|शहर|राज्य|झरना|द्वीप|"
					+ "रेगिस्तान|जंगल|गुफा|बांध|पुल");

	private static final Pattern LIVING = Pattern.compile(
			"\\b(animal|bird|species|mammal|reptile|fish|insect|butterfly|tree|plant|flower|fruit|tiger|lion|elephant|"
					+ "rhino|rhinoceros|leopard|deer|snake|turtle|dolphin|whale|peacock|crane|wildlife)\\b"
					+ "|जानवर|पशु|पक्षी|पेड़|पौधा|फूल|फल|जीव");

	private AnswerPicturePrompt() {
	}

	public static String of(GkQuestion question) {
		String answer = question.answer().strip();
		String subject = question.answerMap() != null && question.answerMap().name() != null
				&& !question.answerMap().name().isBlank() && !isLatin(answer) ? question.answerMap().name() : answer;
		String fact = question.caption();
		Kind kind = kindOf(question);
		StringBuilder prompt = new StringBuilder();
		prompt.append("Create one image of ").append(subject).append(" for the answer card of a general-knowledge quiz video.\n");
		prompt.append("Quiz question: ").append(question.question().strip()).append('\n');
		prompt.append("Correct answer: ").append(answer).append('\n');
		if (fact != null) {
			prompt.append("Fact to bring to life: ").append(fact).append('\n');
		}
		if (!isLatin(question.question() + answer)) {
			prompt.append("(The quiz is in Hindi; picture the subject itself, not the words.)\n");
		}
		prompt.append('\n').append("Style: ").append(style(kind)).append('\n');
		prompt.append("Framing: landscape 4:3, the main subject large and centred, a simple uncluttered background "
				+ "toward the edges so it still reads when shown small on a phone screen.\n");
		prompt.append("Look: bright, vivid but natural colours, crisp detail, soft cinematic light.\n");
		String accuracy = accuracy(kind);
		if (accuracy != null) {
			prompt.append(accuracy).append('\n');
		}
		prompt.append("Do not include: any text, letters, numbers, labels, captions, signatures, watermarks or logos; "
				+ "borders or frames; collages or split panels.");
		return prompt.toString();
	}

	static Kind kindOf(GkQuestion question) {
		String text = (question.question() + " " + question.answer() + " "
				+ (question.explanation() == null ? "" : question.explanation())).toLowerCase(Locale.ROOT);
		String asked = question.question().toLowerCase(Locale.ROOT);
		if (PERSON.matcher(asked).find()) {
			return Kind.PERSON;
		}
		if (HISTORY.matcher(asked).find()) {
			return Kind.HISTORY;
		}
		if (LIVING.matcher(asked).find()) {
			return Kind.LIVING;
		}
		if (PLACE.matcher(text).find()) {
			return Kind.PLACE;
		}
		if (LIVING.matcher(text).find()) {
			return Kind.LIVING;
		}
		if (HISTORY.matcher(text).find()) {
			return Kind.HISTORY;
		}
		return Kind.OTHER;
	}

	private static String style(Kind kind) {
		return switch (kind) {
			case PERSON -> "a respectful, richly detailed painted illustration (digital painting, not a photograph), "
					+ "showing the person in a setting that tells their story.";
			case HISTORY -> "a dramatic painted illustration of the scene (digital painting, not a photograph), "
					+ "with period-accurate clothing, buildings and objects.";
			case PLACE -> "a realistic travel-photography shot of the place at golden hour, taken from a viewpoint "
					+ "that shows what makes it famous.";
			case LIVING -> "a realistic wildlife / nature photograph in its natural habitat, sharp focus on the subject "
					+ "with a softly blurred background.";
			case OTHER -> "a clean, colourful illustration (or a realistic photo if it is a real object), "
					+ "simple and instantly recognisable.";
		};
	}

	private static String accuracy(Kind kind) {
		return switch (kind) {
			case PLACE -> "Accuracy: keep it true to the real place: its real shape, colours, materials and "
					+ "surroundings; do not invent extra towers, carvings or features.";
			case LIVING -> "Accuracy: show the correct species with its real markings and colours.";
			case PERSON -> "Do not attempt a photorealistic likeness of a real person's face.";
			case HISTORY, OTHER -> null;
		};
	}

	private static boolean isLatin(String text) {
		return text.chars().noneMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.DEVANAGARI);
	}

}
