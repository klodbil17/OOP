package com.quizapp.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TrueFalseQuestionTest {
    private final TrueFalseQuestion isTrue = new TrueFalseQuestion(1, "Water boils at 100C", 1000, 15, true);
    private final TrueFalseQuestion isFalse = new TrueFalseQuestion(2, "Sound travels in space", 1000, 15, false);

    @Test void acceptsAllSynonyms() {
        for (String s : List.of("true", "T", " Yes ", "y", "TRUE")) assertTrue(isTrue.checkAnswer(s), s);
        for (String s : List.of("false", "F", "no", "N", " False ")) assertFalse(isTrue.checkAnswer(s), s);
        for (String s : List.of("false", "F", "no", "N")) assertTrue(isFalse.checkAnswer(s), s);
    }

    @Test void rejectsGarbage() {
        assertFalse(isTrue.checkAnswer(null));
        assertFalse(isTrue.checkAnswer(""));
        assertFalse(isFalse.checkAnswer("maybe"));
        assertEquals(-1, isTrue.bucketOf("maybe"));
        assertEquals(-1, isTrue.bucketOf(null));
    }

    @Test void buckets() {
        assertEquals(0, isTrue.bucketOf("t"));
        assertEquals(1, isTrue.bucketOf("n"));
        assertEquals(List.of("True", "False"), isTrue.getDistributionLabels());
    }

    @Test void clientViewHidesAnswer() {
        var view = isTrue.toClientView();
        assertEquals("TF", view.get("type"));
        assertFalse(view.containsKey("answer"));
        assertFalse(view.containsKey("correct"));
        assertFalse(view.values().contains(Boolean.TRUE));
        assertEquals("True", isTrue.getCorrectAnswerDisplay());
        assertEquals("False", isFalse.getCorrectAnswerDisplay());
    }
}
