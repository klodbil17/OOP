package com.quizapp.model;

import java.util.Collections;
import java.util.List;

/** A quiz definition (its content), as opposed to a live game. Immutable. */
public class Quiz {
    private final long id;
    private final String title;
    private final List<Question> questions;

    /** @param id database id, 0 when not saved yet */
    public Quiz(long id, String title, List<Question> questions) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Quiz title must not be blank");
        }
        if (questions == null || questions.isEmpty()) {
            throw new IllegalArgumentException("A quiz needs at least one question");
        }
        this.id = id;
        this.title = title;
        this.questions = Collections.unmodifiableList(List.copyOf(questions));
    }

    public long getId() { return id; }
    public String getTitle() { return title; }
    public List<Question> getQuestions() { return questions; }
}
