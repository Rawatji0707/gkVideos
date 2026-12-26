package com.gkvideos.video;

/**
 * A picture of a question's answer, shown under the revealed answer. {@code url} is a locally
 * served copy, {@code licence} its normalized licence code ({@link #OWN} for one the user uploaded) and
 * {@code credit} the source line. It is only used when the user approves it in review.
 */
public record AnswerPicture(String subject, String url, String licence, String credit) {

	/** Licence code of a picture the user uploaded themselves, for example one they generated. */
	public static final String OWN = "own";

}
