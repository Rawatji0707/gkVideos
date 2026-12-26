package com.gkvideos.importer;

import java.util.Locale;
import java.util.Optional;

/**
 * A chat message that starts with {@value #MARKER}: a quiz the user pasted from another chatbot.
 * {@code header} is the rest of the marker line (optional details such as "5 questions, hard"),
 * {@code body} the pasted quiz below it.
 */
public record QuizPaste(String header, String body) {

	public static final String MARKER = "##quiz##";

	/** The paste in the message, or empty when the message does not start with the marker. */
	public static Optional<QuizPaste> of(String message) {
		String text = message == null ? "" : message.strip();
		if (!text.toLowerCase(Locale.ROOT).startsWith(MARKER)) {
			return Optional.empty();
		}
		String rest = text.substring(MARKER.length());
		int newline = rest.indexOf('\n');
		String header = (newline < 0 ? rest : rest.substring(0, newline)).strip();
		String body = newline < 0 ? "" : rest.substring(newline + 1).strip();
		return Optional.of(new QuizPaste(header, body));
	}

}
