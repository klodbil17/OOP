package com.quizapp.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlayerAndQuizTest {
    @Test void playerScoreAndStreak() {
        Player p = new Player("Ann");
        p.recordAnswer(0, "1", true, 900, 1000);
        p.recordAnswer(1, "2", true, 1100, 1000);
        assertEquals(2000, p.getScore());
        assertEquals(2, p.getStreak());
        p.recordAnswer(2, "0", false, 0, 1000);
        assertEquals(0, p.getStreak());
        assertEquals(2000, p.getScore());
        assertTrue(p.hasAnswered(2));
        assertFalse(p.hasAnswered(3));
        assertEquals(3, p.getAnswers().size());
        assertThrows(UnsupportedOperationException.class, () -> p.getAnswers().clear());
    }

    @Test void idAndTokenDiffer() {
        Player p = new Player("Ann");
        assertNotEquals(p.getId(), p.getToken());
        assertNotEquals(p.getId(), new Player("Ann").getId());
        assertTrue(p.isConnected());
        p.setConnected(false);
        assertFalse(p.isConnected());
    }

    @Test void quizValidation() {
        Question q = new TrueFalseQuestion(0, "x", 100, 10, true);
        assertThrows(IllegalArgumentException.class, () -> new Quiz(0, " ", List.of(q)));
        assertThrows(IllegalArgumentException.class, () -> new Quiz(0, "t", List.of()));
        Quiz quiz = new Quiz(0, "t", List.of(q));
        assertThrows(UnsupportedOperationException.class, () -> quiz.getQuestions().add(q));
    }
}
