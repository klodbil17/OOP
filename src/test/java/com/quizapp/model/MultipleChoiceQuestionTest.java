package com.quizapp.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MultipleChoiceQuestionTest {
    private final MultipleChoiceQuestion q = new MultipleChoiceQuestion(1, "Pick", 1000, 20,
            List.of("Mito", "Chloro", "Nucleus", "Ribo"), 1);

    @Test void acceptsIndex() {
        assertTrue(q.checkAnswer("1"));
        assertFalse(q.checkAnswer("0"));
    }

    @Test void acceptsLetterCaseAndWhitespace() {
        assertTrue(q.checkAnswer("B"));
        assertTrue(q.checkAnswer(" b "));
        assertFalse(q.checkAnswer("A"));
    }

    @Test void rejectsNullBlankAndOutOfRange() {
        assertFalse(q.checkAnswer(null));
        assertFalse(q.checkAnswer("  "));
        assertFalse(q.checkAnswer("4"));
        assertFalse(q.checkAnswer("E"));
        assertFalse(q.checkAnswer("-1"));
        assertFalse(q.checkAnswer("11"));
        assertEquals(-1, q.bucketOf("9"));
    }

    @Test void bucketIsChosenIndex() {
        assertEquals(2, q.bucketOf("2"));
        assertEquals(3, q.bucketOf("d"));
        assertEquals(q.getOptions(), q.getDistributionLabels());
    }

    @Test void clientViewHidesAnswer() {
        var view = q.toClientView();
        assertEquals("MCQ", view.get("type"));
        assertEquals(List.of("Mito", "Chloro", "Nucleus", "Ribo"), view.get("options"));
        assertEquals(20, view.get("timeLimit"));
        assertEquals(1000, view.get("points"));
        assertFalse(view.containsKey("correctIndex"));
        assertFalse(view.containsKey("correct"));
        assertEquals("B: Chloro", q.getCorrectAnswerDisplay());
    }

    @Test void validatesArguments() {
        assertThrows(IllegalArgumentException.class, () -> new MultipleChoiceQuestion(0, "x", 1, 20, List.of("a"), 0));
        assertThrows(IllegalArgumentException.class, () -> new MultipleChoiceQuestion(0, "x", 1, 20, List.of("a", "b"), 2));
        assertThrows(IllegalArgumentException.class, () -> new MultipleChoiceQuestion(0, " ", 1, 20, List.of("a", "b"), 0));
        assertThrows(IllegalArgumentException.class, () -> new MultipleChoiceQuestion(0, "x", 10001, 20, List.of("a", "b"), 0));
        assertThrows(IllegalArgumentException.class, () -> new MultipleChoiceQuestion(0, "x", 1, 4, List.of("a", "b"), 0));
        assertThrows(IllegalArgumentException.class, () -> new MultipleChoiceQuestion(0, "x", 1, 301, List.of("a", "b"), 0));
        assertThrows(IllegalArgumentException.class, () -> new MultipleChoiceQuestion(0, "x", 1, 20,
                List.of("a", "b", "c", "d", "e", "f", "g"), 0));
    }
}
