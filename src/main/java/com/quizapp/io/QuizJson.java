package com.quizapp.io;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.quizapp.model.FillInTheBlankQuestion;
import com.quizapp.model.MultipleChoiceQuestion;
import com.quizapp.model.Question;
import com.quizapp.model.Quiz;
import com.quizapp.model.TrueFalseQuestion;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts between {@link Quiz} objects and the quiz JSON format.
 * Invalid input throws {@link IllegalArgumentException} with a message naming the question and the problem.
 */
public final class QuizJson {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int DEFAULT_POINTS = 1000;
    private static final int DEFAULT_TIME = 20;

    private QuizJson() { }

    public static Quiz parse(String json) {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid JSON: " + e.getOriginalMessage());
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("Quiz JSON must be an object");
        }
        String title = text(root, "title");
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Quiz title is missing");
        }
        JsonNode qs = root.get("questions");
        if (qs == null || !qs.isArray() || qs.isEmpty()) {
            throw new IllegalArgumentException("Quiz needs a non-empty \"questions\" list");
        }
        List<Question> questions = new ArrayList<>();
        int n = 1;
        for (JsonNode q : qs) {
            try {
                questions.add(parseQuestion(q));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Question " + n + ": " + e.getMessage());
            }
            n++;
        }
        long id = root.path("id").asLong(0);
        return new Quiz(Math.max(id, 0), title.trim(), questions);
    }

    private static Question parseQuestion(JsonNode q) {
        if (!q.isObject()) throw new IllegalArgumentException("must be an object");
        String type = text(q, "type");
        if (type == null) throw new IllegalArgumentException("\"type\" is missing (use MCQ, TF or FIB)");
        String text = text(q, "text");
        if (text == null || text.isBlank()) throw new IllegalArgumentException("\"text\" is missing");
        int points = intField(q, "points", DEFAULT_POINTS);
        int time = intField(q, "timeLimit", DEFAULT_TIME);
        switch (type.toUpperCase()) {
            case "MCQ": {
                JsonNode opts = q.get("options");
                if (opts == null || !opts.isArray()) throw new IllegalArgumentException("\"options\" list is missing");
                List<String> options = new ArrayList<>();
                for (JsonNode o : opts) {
                    if (!o.isTextual()) throw new IllegalArgumentException("options must be strings");
                    options.add(o.asText());
                }
                if (!q.has("correctIndex") || !q.get("correctIndex").isInt()) {
                    throw new IllegalArgumentException("\"correctIndex\" is missing or not a number");
                }
                return new MultipleChoiceQuestion(0, text, points, time, options, q.get("correctIndex").asInt());
            }
            case "TF": {
                JsonNode a = q.get("answer");
                if (a == null || !a.isBoolean()) throw new IllegalArgumentException("\"answer\" must be true or false");
                return new TrueFalseQuestion(0, text, points, time, a.asBoolean());
            }
            case "FIB": {
                JsonNode as = q.get("answers");
                if (as == null || !as.isArray() || as.isEmpty()) {
                    throw new IllegalArgumentException("\"answers\" needs at least one accepted answer");
                }
                List<String> answers = new ArrayList<>();
                for (JsonNode a : as) {
                    if (!a.isTextual()) throw new IllegalArgumentException("answers must be strings");
                    answers.add(a.asText());
                }
                return new FillInTheBlankQuestion(0, text, points, time, answers, q.path("allowTypos").asBoolean(false));
            }
            default:
                throw new IllegalArgumentException("unknown type \"" + type + "\" (use MCQ, TF or FIB)");
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v != null && v.isTextual() ? v.asText() : null;
    }

    private static int intField(JsonNode node, String field, int def) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) return def;
        if (!v.isInt()) throw new IllegalArgumentException("\"" + field + "\" must be a whole number");
        return v.asInt();
    }

    /** Serializes a quiz; "id" is included only when the quiz has been saved. */
    public static String toJson(Quiz quiz) {
        ObjectNode root = MAPPER.createObjectNode();
        if (quiz.getId() > 0) root.put("id", quiz.getId());
        root.put("title", quiz.getTitle());
        ArrayNode arr = root.putArray("questions");
        for (Question q : quiz.getQuestions()) {
            ObjectNode o = arr.addObject();
            o.put("type", q.getType().name());
            o.put("text", q.getText());
            if (q instanceof MultipleChoiceQuestion m) {
                ArrayNode opts = o.putArray("options");
                m.getOptions().forEach(opts::add);
                o.put("correctIndex", m.getCorrectIndex());
            } else if (q instanceof TrueFalseQuestion t) {
                o.put("answer", t.isCorrect());
            } else if (q instanceof FillInTheBlankQuestion f) {
                ArrayNode answers = o.putArray("answers");
                f.getAcceptedAnswers().forEach(answers::add);
                o.put("allowTypos", f.isAllowTypos());
            }
            o.put("points", q.getPoints());
            o.put("timeLimit", q.getTimeLimitSec());
        }
        try {
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
