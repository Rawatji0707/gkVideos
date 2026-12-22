package com.gkvideos.video;

import java.util.List;

public record GkQuestion(String question, List<String> options, int answerIndex, String explanation) {

	public static final int MAX_QUESTION_CHARS = 160;

	public static final int MAX_OPTION_CHARS = 48;

	public static final int MAX_EXPLANATION_CHARS = 220;

	public String answer() {
		return options.get(answerIndex);
	}

	public record QuestionSet(List<GkQuestion> questions) {
	}

}
