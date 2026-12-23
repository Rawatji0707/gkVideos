package com.gkvideos.video;

import java.util.List;
import java.util.Map;

/** Optional: suggests answer maps for draft questions, so the user can approve them in review. */
public interface AnswerMapSuggester {

	/** Suggestions keyed by the question's position (0-based); empty when there are none. */
	Map<Integer, AnswerMap> suggest(VideoRequest request, List<GkQuestion> questions);

}
