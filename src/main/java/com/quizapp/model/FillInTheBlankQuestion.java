package com.quizapp.model;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A typed-answer question. Several spellings can be accepted and small typos can be forgiven. */
public class FillInTheBlankQuestion extends Question {
    private final List<String> acceptedAnswers;
    private final boolean allowTypos;

    public FillInTheBlankQuestion(long id, String text, int points, int timeLimitSec,
                                  List<String> acceptedAnswers, boolean allowTypos) {
        super(id, text, points, timeLimitSec);
        if (acceptedAnswers == null || acceptedAnswers.isEmpty()) {
            throw new IllegalArgumentException("At least one accepted answer is required");
        }
        for (String a : acceptedAnswers) {
            if (a == null || a.isBlank()) {
                throw new IllegalArgumentException("Accepted answers must not be blank");
            }
        }
        this.acceptedAnswers = List.copyOf(acceptedAnswers);
        this.allowTypos = allowTypos;
    }

    public List<String> getAcceptedAnswers() { return acceptedAnswers; }
    public boolean isAllowTypos() { return allowTypos; }

    @Override
    public QuestionType getType() { return QuestionType.FIB; }

    @Override
    public boolean checkAnswer(String rawAnswer) {
        if (rawAnswer == null || rawAnswer.isBlank()) return false;
        String given = normalize(rawAnswer);
        for (String accepted : acceptedAnswers) {
            String target = normalize(accepted);
            if (given.equals(target)) return true;
            if (allowTypos && target.length() >= 5 && levenshtein(given, target) <= 1) return true;
        }
        return false;
    }

    @Override
    public String getCorrectAnswerDisplay() { return acceptedAnswers.get(0); }

    @Override
    public List<String> getDistributionLabels() { return List.of("Correct", "Incorrect"); }

    @Override
    public int bucketOf(String rawAnswer) {
        if (rawAnswer == null || rawAnswer.isBlank()) return -1;
        return checkAnswer(rawAnswer) ? 0 : 1;
    }

    @Override
    public Map<String, Object> toClientView() { return baseClientView(); }

    /** Trim, lowercase, collapse whitespace, drop trailing . ! ? */
    static String normalize(String s) {
        String t = s.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        int end = t.length();
        while (end > 0 && ".!?".indexOf(t.charAt(end - 1)) >= 0) end--;
        return t.substring(0, end).trim();
    }

    /** Classic edit distance (insert, delete, replace). */
    static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = cur; cur = tmp;
        }
        return prev[b.length()];
    }
}
