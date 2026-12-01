package com.quizapp.model;

import java.util.List;
import java.util.Map;

/**
 * Abstract base class for every kind of question.
 *
 * <p>OOP ideas: <b>abstraction</b> - the game only talks to {@code Question}, never to a concrete
 * type; <b>polymorphism</b> - each subclass decides for itself how to check an answer and how to
 * show it; <b>encapsulation</b> - fields are private and validated in the constructor.</p>
 */
public abstract class Question {
    private final long id;
    private final String text;
    private final int points;
    private final int timeLimitSec;

    protected Question(long id, String text, int points, int timeLimitSec) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Question text must not be blank");
        }
        if (points < 0 || points > 10000) {
            throw new IllegalArgumentException("Points must be between 0 and 10000");
        }
        if (timeLimitSec < 5 || timeLimitSec > 300) {
            throw new IllegalArgumentException("Time limit must be between 5 and 300 seconds");
        }
        this.id = id;
        this.text = text;
        this.points = points;
        this.timeLimitSec = timeLimitSec;
    }

    public long getId() { return id; }
    public String getText() { return text; }
    public int getPoints() { return points; }
    public int getTimeLimitSec() { return timeLimitSec; }

    public abstract QuestionType getType();

    /** Checks an answer. Null or blank input is simply wrong; this method never throws. */
    public abstract boolean checkAnswer(String rawAnswer);

    /** Human-readable correct answer, e.g. "B: Chloroplast". */
    public abstract String getCorrectAnswerDisplay();

    /** Labels of the bars in the reveal chart. */
    public abstract List<String> getDistributionLabels();

    /** Which bar an answer counts toward, or -1 if it counts toward none. */
    public abstract int bucketOf(String rawAnswer);

    /** Data that browsers may see. Must never contain the correct answer. */
    public abstract Map<String, Object> toClientView();

    /** Shared part of the client view; subclasses add their own entries. */
    protected Map<String, Object> baseClientView() {
        Map<String, Object> view = new java.util.LinkedHashMap<>();
        view.put("type", getType().name());
        view.put("text", text);
        view.put("timeLimit", timeLimitSec);
        view.put("points", points);
        return view;
    }
}
