package com.quizapp.model;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A true/false question. */
public class TrueFalseQuestion extends Question {
    private final boolean correct;

    public TrueFalseQuestion(long id, String text, int points, int timeLimitSec, boolean correct) {
        super(id, text, points, timeLimitSec);
        this.correct = correct;
    }

    public boolean isCorrect() { return correct; }

    @Override
    public QuestionType getType() { return QuestionType.TF; }

    @Override
    public boolean checkAnswer(String rawAnswer) {
        int b = bucketOf(rawAnswer);
        return b >= 0 && (b == 0) == correct;
    }

    @Override
    public String getCorrectAnswerDisplay() { return correct ? "True" : "False"; }

    @Override
    public List<String> getDistributionLabels() { return List.of("True", "False"); }

    /** true/t/yes/y gives 0, false/f/no/n gives 1, anything else -1. */
    @Override
    public int bucketOf(String rawAnswer) {
        if (rawAnswer == null) return -1;
        switch (rawAnswer.trim().toLowerCase(Locale.ROOT)) {
            case "true": case "t": case "yes": case "y": return 0;
            case "false": case "f": case "no": case "n": return 1;
            default: return -1;
        }
    }

    @Override
    public Map<String, Object> toClientView() { return baseClientView(); }
}
