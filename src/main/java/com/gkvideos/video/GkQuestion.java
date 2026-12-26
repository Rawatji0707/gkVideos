package com.gkvideos.video;

import java.util.List;
import java.util.Locale;

/**
 * {@code difficulty} is easy, medium or hard, or null when the model did not give one.
 * {@code familiarity} is how many viewers would know the fact, 1 (almost nobody) to 5 (almost
 * everybody), or null when unknown. {@code answerMap} is the map shown with the answer, or null;
 * {@code answerPicture} is a free picture of the answer, or null. Both are only used once approved.
 */
public record GkQuestion(String question, List<String> options, int answerIndex, String explanation,
		QuestionVisual visual, String difficulty, Integer familiarity, AnswerMap answerMap,
		AnswerPicture answerPicture) {

	public static final int MAX_QUESTION_CHARS = 160;

	public static final int MAX_OPTION_CHARS = 48;

	public static final int MAX_EXPLANATION_CHARS = 220;

	public static final List<String> DIFFICULTIES = List.of("easy", "medium", "hard");

	public GkQuestion(String question, List<String> options, int answerIndex, String explanation,
			QuestionVisual visual, String difficulty, Integer familiarity, AnswerMap answerMap) {
		this(question, options, answerIndex, explanation, visual, difficulty, familiarity, answerMap, null);
	}

	public GkQuestion(String question, List<String> options, int answerIndex, String explanation,
			QuestionVisual visual, String difficulty, Integer familiarity) {
		this(question, options, answerIndex, explanation, visual, difficulty, familiarity, null, null);
	}

	public GkQuestion(String question, List<String> options, int answerIndex, String explanation,
			QuestionVisual visual, String difficulty) {
		this(question, options, answerIndex, explanation, visual, difficulty, null, null, null);
	}

	public GkQuestion(String question, List<String> options, int answerIndex, String explanation,
			QuestionVisual visual) {
		this(question, options, answerIndex, explanation, visual, null, null, null, null);
	}

	public GkQuestion(String question, List<String> options, int answerIndex, String explanation) {
		this(question, options, answerIndex, explanation, null, null, null, null, null);
	}

	public String answer() {
		return options.get(answerIndex);
	}

	/** The one-line "Did you know?" fact shown under the revealed answer, or null without an explanation. */
	public String caption() {
		return AnswerCaption.of(explanation);
	}

	public GkQuestion withVisual(QuestionVisual newVisual) {
		return new GkQuestion(question, options, answerIndex, explanation, newVisual, difficulty, familiarity,
				answerMap, answerPicture);
	}

	public GkQuestion withAnswerMap(AnswerMap newMap) {
		return new GkQuestion(question, options, answerIndex, explanation, visual, difficulty, familiarity, newMap,
				answerPicture);
	}

	public GkQuestion withAnswerPicture(AnswerPicture newPicture) {
		return new GkQuestion(question, options, answerIndex, explanation, visual, difficulty, familiarity,
				answerMap, newPicture);
	}

	/** True when the question's picture is optional: shown beside it, not the thing it asks about. */
	public boolean hasOptionalPicture() {
		return hasPicture() && !visual.identify();
	}

	/** True when the question shows a picture that a tool has produced. */
	public boolean hasPicture() {
		return visual != null && visual.resolved() != null;
	}

	/** 0 for easy, 1 for medium, 2 for hard; questions without a difficulty count as medium. */
	public int difficultyRank() {
		return difficulty == null || !DIFFICULTIES.contains(difficulty) ? 1 : DIFFICULTIES.indexOf(difficulty);
	}

	/** Familiarity, counting an unknown one as 3 (middling). */
	public int familiarityScore() {
		return familiarity == null ? 3 : familiarity;
	}

	/** Returns easy, medium or hard, or null for anything else. */
	public static String difficultyOf(String text) {
		String value = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
		return DIFFICULTIES.contains(value) ? value : null;
	}

	/** Returns a familiarity from 1 to 5, or null for anything outside that range. */
	public static Integer familiarityOf(Integer value) {
		return value == null || value < 1 || value > 5 ? null : value;
	}

}
