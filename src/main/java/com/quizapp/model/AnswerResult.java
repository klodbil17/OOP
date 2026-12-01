package com.quizapp.model;

/** What a player learns after answering. */
public record AnswerResult(boolean correct, int pointsEarned, int totalScore, int streak,
                           String correctAnswerDisplay) { }
