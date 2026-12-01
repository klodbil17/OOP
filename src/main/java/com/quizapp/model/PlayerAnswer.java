package com.quizapp.model;

/** One recorded answer of one player. */
public record PlayerAnswer(String given, boolean correct, int points, long elapsedMs) { }
