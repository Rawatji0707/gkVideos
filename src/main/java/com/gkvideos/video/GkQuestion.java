package com.gkvideos.video;

import java.util.List;

public record GkQuestion(String question, List<String> options, int answerIndex, String explanation,
		QuestionVisual visual) {

	public static final int MAX_QUESTION_CHARS = 160;

	public static final int MAX_OPTION_CHARS = 48;

	public static final int MAX_EXPLANATION_CHARS = 220;

	public GkQuestion(String question, List<String> options, int answerIndex, String explanation) {
		this(question, options, answerIndex, explanation, null);
	}

	public String answer() {
		return options.get(answerIndex);
	}

	public GkQuestion withVisual(QuestionVisual newVisual) {
		return new GkQuestion(question, options, answerIndex, explanation, newVisual);
	}

	/** True when the question shows a picture that a tool has produced. */
	public boolean hasPicture() {
		return visual != null && visual.resolved() != null;
	}

}
