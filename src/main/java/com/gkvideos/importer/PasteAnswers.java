package com.gkvideos.importer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the answer each question is marked with straight from the pasted quiz, without a model:
 * an answer line ("उत्तर: C) मूषक", "Answer: B"), a tick on an option ("C) मूषक ✅") or an answer
 * key at the end ("1-B, 2-C"). Letters refer to the paste's own option order, so a converter that
 * reordered the options cannot shift the answer. To support a new label, add it to ANSWER_LINE.
 */
final class PasteAnswers {

	private static final String LETTER = "[A-Da-dकखगघ]";

	private static final Pattern ANSWER_LINE = Pattern.compile("(?i)^[\\s*_>#•\\-]*(?:[✅✔☑]\\x{FE0F}?\\s*)?[*_]*\\s*"
			+ "(?:सही\\s+उत्तर|सही\\s+जवाब|सही\\s+विकल्प|उत्तर|जवाब|correct\\s+answer|right\\s+answer|answer|ans)"
			+ "\\s*[*_]*\\s*[:：\\-–—]\\s*(.+)$");

	private static final Pattern OPTION_AT_START = Pattern
		.compile("^[\\s*_>•\\-]*\\(?(" + LETTER + ")\\s*[).:\\-]\\s*(.+)$");

	/** "(a) Yamuna (b) Ganga" or "a) Yamuna b) Ganga" on one line. */
	private static final Pattern INLINE_OPTION = Pattern.compile("(?:^|\\s)\\(?(" + LETTER + ")\\)\\s*");

	private static final Pattern LETTER_ANSWER = Pattern.compile("^\\(?(" + LETTER + ")\\s*(?:[).:\\-]|$)\\s*(.*)$");

	private static final Pattern QUESTION_NUMBER = Pattern
		.compile("^[\\s*_#]*(?:Q(?:uestion)?|प्रश्न)?\\s*(\\d{1,2})\\s*[.):\\-]", Pattern.CASE_INSENSITIVE);

	private static final Pattern KEY_HEADING = Pattern.compile("(?i)answer|उत्तर");

	private static final Pattern KEY_ENTRY = Pattern.compile("(?:^|[\\s,;|])(?:Q|प्रश्न)?\\s*(\\d{1,2})\\s*[.):\\-–=]\\s*\\(?("
			+ LETTER + ")\\)?(?=$|[\\s,;.|)])", Pattern.CASE_INSENSITIVE);

	private static final Pattern TICK = Pattern.compile("[✅✔☑]\\x{FE0F}?");

	private PasteAnswers() {
	}

	/**
	 * The option each question is marked with in the paste, as the text of one of its
	 * {@code options}; empty when the paste marks no answer the code can read.
	 */
	static List<Optional<String>> find(String paste, List<String> questions, List<List<String>> options) {
		String[] lines = paste == null ? new String[0] : paste.split("\\R");
		int[] starts = new int[questions.size()];
		int from = 0;
		for (int i = 0; i < questions.size(); i++) {
			starts[i] = lineOf(lines, questions.get(i), from);
			if (starts[i] >= 0) {
				from = starts[i] + 1;
			}
		}
		Map<Integer, String> key = answerKey(lines, starts);
		List<Optional<String>> answers = new ArrayList<>();
		for (int i = 0; i < questions.size(); i++) {
			answers.add(answer(lines, starts, i, key, options.get(i)));
		}
		return answers;
	}

	private static Optional<String> answer(String[] lines, int[] starts, int i, Map<Integer, String> key,
			List<String> options) {
		if (starts[i] < 0 || options == null) {
			return Optional.empty();
		}
		int end = lines.length;
		for (int j = i + 1; j < starts.length; j++) {
			if (starts[j] > starts[i]) {
				end = starts[j];
				break;
			}
		}
		Map<String, String> lettered = new LinkedHashMap<>();
		String ticked = null;
		String marked = null;
		for (int l = starts[i]; l < end; l++) {
			String line = lines[l];
			Matcher answerLine = ANSWER_LINE.matcher(line);
			if (answerLine.find()) {
				if (marked == null) {
					marked = answerLine.group(1);
				}
				continue;
			}
			for (Map.Entry<String, String> option : options(line).entrySet()) {
				lettered.putIfAbsent(option.getKey(), clean(option.getValue()));
				if (ticked == null && TICK.matcher(option.getValue()).find()) {
					ticked = option.getKey();
				}
			}
		}
		Optional<String> found = marked == null ? Optional.empty() : resolve(marked, lettered, options);
		if (found.isEmpty() && ticked != null) {
			found = match(lettered.get(ticked), options);
		}
		if (found.isEmpty()) {
			Matcher number = QUESTION_NUMBER.matcher(lines[starts[i]]);
			String letter = key.get(number.find() ? Integer.parseInt(number.group(1)) : i + 1);
			if (letter != null) {
				found = match(lettered.get(letter), options);
			}
		}
		return found;
	}

	/** The options on one line: "A) text", or several "(a) x (b) y" on the same line, by letter A-D. */
	private static Map<String, String> options(String line) {
		Map<String, String> result = new LinkedHashMap<>();
		Matcher inline = INLINE_OPTION.matcher(line);
		List<int[]> spans = new ArrayList<>();
		List<String> letters = new ArrayList<>();
		while (inline.find()) {
			spans.add(new int[] { inline.start(), inline.end() });
			letters.add(letter(inline.group(1)));
		}
		if (spans.size() >= 2) {
			for (int k = 0; k < spans.size(); k++) {
				int stop = k + 1 < spans.size() ? spans.get(k + 1)[0] : line.length();
				result.putIfAbsent(letters.get(k), line.substring(spans.get(k)[1], stop));
			}
			return result;
		}
		Matcher start = OPTION_AT_START.matcher(line);
		if (start.find()) {
			result.put(letter(start.group(1)), start.group(2));
		}
		return result;
	}

	/** An answer given as a letter ("B", "(ग)", "C) मूषक") or as the option's text. */
	private static Optional<String> resolve(String marked, Map<String, String> lettered, List<String> options) {
		String value = clean(marked);
		Matcher letter = LETTER_ANSWER.matcher(value);
		if (letter.find()) {
			Optional<String> byLetter = match(lettered.get(letter(letter.group(1))), options);
			if (byLetter.isPresent()) {
				return byLetter;
			}
			if (!letter.group(2).isBlank()) {
				return match(letter.group(2), options);
			}
		}
		return match(value, options);
	}

	/** The option with this text, or the only option it contains or is contained in. */
	private static Optional<String> match(String text, List<String> options) {
		String wanted = QuizImporter.normalize(text).strip();
		if (wanted.isEmpty()) {
			return Optional.empty();
		}
		for (String option : options) {
			if (QuizImporter.normalize(option).strip().equals(wanted)) {
				return Optional.of(option);
			}
		}
		String padded = " " + wanted + " ";
		String found = null;
		for (String option : options) {
			String norm = QuizImporter.normalize(option);
			if (norm.isBlank()) {
				continue;
			}
			if (padded.contains(norm) || norm.contains(padded)) {
				if (found != null) {
					return Optional.empty();
				}
				found = option;
			}
		}
		return Optional.ofNullable(found);
	}

	/** Question number to answer letter, from an answer key after the last question ("1-B, 2. C"). */
	private static Map<Integer, String> answerKey(String[] lines, int[] starts) {
		int last = -1;
		for (int start : starts) {
			last = Math.max(last, start);
		}
		Map<Integer, String> key = new LinkedHashMap<>();
		boolean inKey = false;
		for (int l = last + 1; l < lines.length; l++) {
			inKey = inKey || KEY_HEADING.matcher(lines[l]).find();
			if (!inKey) {
				continue;
			}
			Matcher entry = KEY_ENTRY.matcher(lines[l]);
			while (entry.find()) {
				key.putIfAbsent(Integer.parseInt(entry.group(1)), letter(entry.group(2)));
			}
		}
		return key;
	}

	/** The first line from {@code from} on that contains the question, or -1. */
	private static int lineOf(String[] lines, String question, int from) {
		String wanted = QuizImporter.normalize(question);
		if (wanted.isBlank()) {
			return -1;
		}
		for (int l = Math.max(0, from); l < lines.length; l++) {
			if (QuizImporter.normalize(lines[l]).contains(wanted)) {
				return l;
			}
		}
		return from > 0 ? lineOf(lines, question, 0) : -1;
	}

	/** A-D for both Latin and Hindi option letters (क ख ग घ). */
	private static String letter(String raw) {
		return switch (raw) {
			case "क" -> "A";
			case "ख" -> "B";
			case "ग" -> "C";
			case "घ" -> "D";
			default -> raw.toUpperCase(Locale.ROOT);
		};
	}

	private static String clean(String text) {
		return text == null ? "" : TICK.matcher(text).replaceAll("").replaceAll("[*_]", "").strip();
	}

}
