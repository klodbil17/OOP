package com.quizapp.db;

/** Short description of a stored quiz, for lists. */
public record QuizSummary(long id, String title, int questionCount) { }
