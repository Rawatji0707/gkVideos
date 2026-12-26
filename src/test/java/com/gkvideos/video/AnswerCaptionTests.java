package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AnswerCaptionTests {

	@Test
	void keepsOnlyTheFirstSentence() {
		assertThat(AnswerCaption.of("Located in **Odisha**, *Chilika* is India's largest lagoon. It hosts flamingos."))
			.isEqualTo("Located in Odisha, Chilika is India's largest lagoon.");
	}

	@Test
	void initialsDoNotEndTheSentence() {
		assertThat(AnswerCaption.of("Dr. B.R. Ambedkar chaired the drafting committee. He was born in Mhow."))
			.isEqualTo("Dr. B.R. Ambedkar chaired the drafting committee.");
	}

	@Test
	void hindiDandaEndsTheSentence() {
		assertThat(AnswerCaption.of("भगवान शिव के गले में वासुकि नाग रहते हैं। समुद्र मंथन में वे रस्सी बने थे।"))
			.isEqualTo("भगवान शिव के गले में वासुकि नाग रहते हैं।");
	}

	@Test
	void longSentencesAreCutAtAWord() {
		String caption = AnswerCaption.of("word ".repeat(40).strip());

		assertThat(caption).endsWith("…").doesNotContain("wor…");
		assertThat(caption.length()).isLessThanOrEqualTo(AnswerCaption.MAX_CHARS + 1);
	}

	@Test
	void noExplanationMeansNoCaption() {
		assertThat(AnswerCaption.of(null)).isNull();
		assertThat(AnswerCaption.of("  ")).isNull();
		assertThat(AnswerCaption.readMs(null)).isZero();
	}

	@Test
	void readingTimeGrowsWithLengthWithinLimits() {
		assertThat(AnswerCaption.readMs("Short.")).isEqualTo(AnswerCaption.MIN_READ_MS);
		assertThat(AnswerCaption.readMs("x".repeat(60))).isEqualTo(1880);
		assertThat(AnswerCaption.readMs("x".repeat(200))).isEqualTo(AnswerCaption.MAX_READ_MS);
	}

}
