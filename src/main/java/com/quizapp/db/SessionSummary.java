package com.quizapp.db;

/** Short description of a finished game, for lists. */
public record SessionSummary(long id, String quizTitle, String pin, String playedAt, int playerCount) { }
