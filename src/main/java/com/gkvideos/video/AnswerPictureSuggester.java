package com.gkvideos.video;

import java.util.List;
import java.util.Map;

/**
 * Optional: finds a free picture of each question's answer, so the user can keep or remove it in review.
 * Implementations must only return pictures that are free to use.
 */
public interface AnswerPictureSuggester {

	/** Suggestions keyed by the question's position (0-based); empty when there are none. */
	Map<Integer, AnswerPicture> suggest(VideoRequest request, List<GkQuestion> questions);

}
