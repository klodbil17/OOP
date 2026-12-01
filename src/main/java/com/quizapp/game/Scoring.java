package com.quizapp.game;

/** Pure scoring rules, kept in one static utility so they are easy to test. */
public final class Scoring {
    private Scoring() { }

    /**
     * Points for an answer: the base points scaled from 100% (instant) down to 50% (at the buzzer),
     * plus +100 per correct answer in a row after the first, capped at +500.
     */
    public static int pointsFor(boolean correct, int basePoints, long elapsedMs, int timeLimitSec, int streakAfter) {
        if (!correct) return 0;
        double fraction = elapsedMs / (timeLimitSec * 1000.0);
        fraction = Math.max(0.0, Math.min(1.0, fraction));
        int speedPart = (int) Math.round(basePoints * (1 - 0.5 * fraction));
        int streakBonus = Math.min(Math.max(streakAfter - 1, 0), 5) * 100;
        return speedPart + streakBonus;
    }
}
