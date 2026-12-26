package com.gkvideos.importer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class QuizPasteTests {

	@Test
	void splitsTheMarkerLineFromThePastedQuiz() {
		QuizPaste paste = QuizPaste.of("  ##quiz## 5 questions, hard\n1. Q?\nA) x\n").orElseThrow();
		assertThat(paste.header()).isEqualTo("5 questions, hard");
		assertThat(paste.body()).isEqualTo("1. Q?\nA) x");
	}

	@Test
	void markerIsCaseInsensitiveAndDetailsAreOptional() {
		QuizPaste paste = QuizPaste.of("##QUIZ##\r\nभगवान गणेश पर 10 प्रश्न").orElseThrow();
		assertThat(paste.header()).isEmpty();
		assertThat(paste.body()).isEqualTo("भगवान गणेश पर 10 प्रश्न");
		assertThat(QuizPaste.of("##quiz##").orElseThrow().body()).isEmpty();
	}

	@Test
	void ordinaryMessagesAreNotImports() {
		assertThat(QuizPaste.of("5 questions on rivers ##quiz##")).isEmpty();
		assertThat(QuizPaste.of("#quiz on rivers")).isEmpty();
		assertThat(QuizPaste.of(null)).isEmpty();
	}

}
