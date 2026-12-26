package com.gkvideos.video;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one-line fact shown silently under a revealed answer: the first sentence of the explanation,
 * cut at a word when it is still too long for three lines on screen, and how long it needs to be read.
 */
final class AnswerCaption {

	/** About three lines at the caption's font size. */
	static final int MAX_CHARS = 110;

	/** The wrong options collapse first; the caption appears this long after the reveal. */
	static final long DELAY_MS = 600;

	static final long MIN_READ_MS = 1600;

	static final long MAX_READ_MS = 3200;

	/** A picture beside or instead of the fact needs a moment to be taken in. */
	static final long PICTURE_EXTRA_MS = 300;

	private static final Pattern SENTENCE_END = Pattern.compile("[.!?।](?=\\s|$)");

	private AnswerCaption() {
	}

	static String of(String explanation) {
		String text = explanation == null ? "" : explanation.replaceAll("[*_`]+", "").replaceAll("\\s+", " ").strip();
		if (text.isEmpty()) {
			return null;
		}
		text = firstSentence(text);
		if (text.length() <= MAX_CHARS) {
			return text;
		}
		int cut = text.lastIndexOf(' ', MAX_CHARS - 1);
		return text.substring(0, cut > MAX_CHARS / 2 ? cut : MAX_CHARS - 1).strip() + "…";
	}

	/** Time to read the caption once it is on screen; 0 without a caption. */
	static long readMs(String caption) {
		if (caption == null || caption.isBlank()) {
			return 0;
		}
		return Math.max(MIN_READ_MS, Math.min(MAX_READ_MS, 200 + 28L * caption.length()));
	}

	/** Ends at the first ".", "!", "?" or "।" that closes a sentence, not an initial such as "B.R.". */
	private static String firstSentence(String text) {
		Matcher end = SENTENCE_END.matcher(text);
		while (end.find()) {
			if (text.charAt(end.start()) != '.' || wordBefore(text, end.start()) >= 3) {
				return text.substring(0, end.end()).strip();
			}
		}
		return text;
	}

	private static int wordBefore(String text, int index) {
		int start = index;
		while (start > 0 && Character.isLetterOrDigit(text.charAt(start - 1))) {
			start--;
		}
		return index - start;
	}

}
