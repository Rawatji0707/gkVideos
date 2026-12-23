package com.gkvideos.video;

import java.util.List;

/**
 * A map suggested for a question's answer reveal: the place to show, its kind (country, state,
 * city, river or landmark), other spellings and the country it is in. It is only shown when the
 * user approves it in review.
 */
public record AnswerMap(String kind, String name, List<String> altNames, String country) {

	public AnswerMap {
		altNames = altNames == null ? List.of() : List.copyOf(altNames);
	}

}
