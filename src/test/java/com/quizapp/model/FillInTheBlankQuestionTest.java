package com.quizapp.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FillInTheBlankQuestionTest {
    private FillInTheBlankQuestion make(boolean typos, String... answers) {
        return new FillInTheBlankQuestion(1, "Blank ____", 1000, 20, List.of(answers), typos);
    }

    @Test void exactAndNormalizedMatch() {
        var q = make(false, "photosynthesis");
        assertTrue(q.checkAnswer("photosynthesis"));
        assertTrue(q.checkAnswer("  PhotoSynthesis!  "));
        assertFalse(q.checkAnswer("photosynthesys"));
    }

    @Test void collapsesInternalWhitespaceAndTrailingPunctuation() {
        var q = make(false, "the sun");
        assertTrue(q.checkAnswer("The    SUN."));
        assertTrue(q.checkAnswer("the sun?!"));
        assertFalse(q.checkAnswer("thesun"));
    }

    @Test void anyAcceptedAnswer() {
        var q = make(false, "sun", "the sun");
        assertTrue(q.checkAnswer("sun"));
        assertTrue(q.checkAnswer("The Sun"));
        assertEquals("sun", q.getCorrectAnswerDisplay());
    }

    @Test void typoToleranceOn() {
        var q = make(true, "photosynthesis");
        assertTrue(q.checkAnswer("photosynthesys"));   // substitution
        assertTrue(q.checkAnswer("photosythesis"));    // deletion
        assertTrue(q.checkAnswer("photosynthesiss"));  // insertion
        assertFalse(q.checkAnswer("photosynthesyss")); // two edits
    }

    @Test void typoToleranceNeedsLongTarget() {
        var q = make(true, "sun");
        assertFalse(q.checkAnswer("son"));
        var four = make(true, "moon");
        assertFalse(four.checkAnswer("moen"));
        var five = make(true, "earth");
        assertTrue(five.checkAnswer("eart"));
    }

    @Test void typoToleranceOff() {
        assertFalse(make(false, "gravity").checkAnswer("gravty"));
    }

    @Test void nullAndBlank() {
        var q = make(true, "gravity");
        assertFalse(q.checkAnswer(null));
        assertFalse(q.checkAnswer("   "));
        assertEquals(-1, q.bucketOf(null));
        assertEquals(-1, q.bucketOf(" "));
    }

    @Test void buckets() {
        var q = make(false, "gravity");
        assertEquals(0, q.bucketOf("Gravity"));
        assertEquals(1, q.bucketOf("magnetism"));
        assertEquals(List.of("Correct", "Incorrect"), q.getDistributionLabels());
    }

    @Test void clientViewHidesAnswer() {
        var q = make(true, "secretword");
        var view = q.toClientView();
        assertEquals("FIB", view.get("type"));
        assertFalse(view.toString().contains("secretword"));
    }

    @Test void requiresAnswer() {
        assertThrows(IllegalArgumentException.class, () -> new FillInTheBlankQuestion(0, "x", 1, 20, List.of(), false));
    }
}
