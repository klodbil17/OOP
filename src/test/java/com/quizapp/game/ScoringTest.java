package com.quizapp.game;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ScoringTest {
    @Test void wrongIsZero() {
        assertEquals(0, Scoring.pointsFor(false, 1000, 0, 20, 0));
    }

    @Test void instantIsFull() {
        assertEquals(1000, Scoring.pointsFor(true, 1000, 0, 20, 1));
    }

    @Test void atBuzzerIsHalf() {
        assertEquals(500, Scoring.pointsFor(true, 1000, 20000, 20, 1));
    }

    @Test void middleIsThreeQuarters() {
        assertEquals(750, Scoring.pointsFor(true, 1000, 10000, 20, 1));
    }

    @Test void clampsOutOfRangeElapsed() {
        assertEquals(500, Scoring.pointsFor(true, 1000, 99999, 20, 1));
        assertEquals(1000, Scoring.pointsFor(true, 1000, -50, 20, 1));
    }

    @Test void streakBonusAndCap() {
        assertEquals(1100, Scoring.pointsFor(true, 1000, 0, 20, 2));
        assertEquals(1200, Scoring.pointsFor(true, 1000, 0, 20, 3));
        assertEquals(1500, Scoring.pointsFor(true, 1000, 0, 20, 6));
        assertEquals(1500, Scoring.pointsFor(true, 1000, 0, 20, 50));
    }

    @Test void rounds() {
        // 333 * (1 - 0.5 * 0.5) = 249.75 -> 250
        assertEquals(250, Scoring.pointsFor(true, 333, 5000, 10, 1));
    }

    @Test void zeroBasePoints() {
        assertEquals(0, Scoring.pointsFor(true, 0, 0, 10, 1));
    }
}
