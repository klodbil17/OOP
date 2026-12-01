package com.quizapp.model;

import java.util.List;
import java.util.Map;

/** A question with 2-6 options and exactly one correct option. */
public class MultipleChoiceQuestion extends Question {
    private final List<String> options;
    private final int correctIndex;

    public MultipleChoiceQuestion(long id, String text, int points, int timeLimitSec,
                                  List<String> options, int correctIndex) {
        super(id, text, points, timeLimitSec);
        if (options == null || options.size() < 2 || options.size() > 6) {
            throw new IllegalArgumentException("A multiple choice question needs 2 to 6 options");
        }
        for (String o : options) {
            if (o == null || o.isBlank()) {
                throw new IllegalArgumentException("Options must not be blank");
            }
        }
        if (correctIndex < 0 || correctIndex >= options.size()) {
            throw new IllegalArgumentException("correctIndex is out of range");
        }
        this.options = List.copyOf(options);
        this.correctIndex = correctIndex;
    }

    public List<String> getOptions() { return options; }
    public int getCorrectIndex() { return correctIndex; }

    @Override
    public QuestionType getType() { return QuestionType.MCQ; }

    @Override
    public boolean checkAnswer(String rawAnswer) {
        return bucketOf(rawAnswer) == correctIndex;
    }

    @Override
    public String getCorrectAnswerDisplay() {
        return (char) ('A' + correctIndex) + ": " + options.get(correctIndex);
    }

    @Override
    public List<String> getDistributionLabels() { return options; }

    /** Accepts an index ("0".."n-1") or a letter ("A".."F"), case-insensitive. */
    @Override
    public int bucketOf(String rawAnswer) {
        if (rawAnswer == null) return -1;
        String s = rawAnswer.trim();
        if (s.isEmpty()) return -1;
        int idx = -1;
        if (s.length() == 1) {
            char c = Character.toUpperCase(s.charAt(0));
            if (c >= '0' && c <= '9') idx = c - '0';
            else if (c >= 'A' && c <= 'F') idx = c - 'A';
        }
        return idx >= 0 && idx < options.size() ? idx : -1;
    }

    @Override
    public Map<String, Object> toClientView() {
        Map<String, Object> view = baseClientView();
        view.put("options", options);
        return view;
    }
}
