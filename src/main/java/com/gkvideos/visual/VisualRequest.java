package com.gkvideos.visual;

import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.QuestionVisual;

/** What the model asked a picture tool to show, with the question for context. */
public record VisualRequest(String subject, String role, String kind, String country, GkQuestion question,
		boolean hindi) {

	public boolean identify() {
		return QuestionVisual.IDENTIFY.equals(role);
	}

}
