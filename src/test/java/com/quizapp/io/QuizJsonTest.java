package com.quizapp.io;

import com.quizapp.model.*;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class QuizJsonTest {
    private static final String SAMPLE = """
            { "title": "Science Basics",
              "questions": [
                { "type": "MCQ", "text": "Which part?", "options": ["Mito","Chloroplast","Nucleus"], "correctIndex": 1,
                  "points": 500, "timeLimit": 30 },
                { "type": "TF", "text": "Water boils at 100 °C.", "answer": true },
                { "type": "FIB", "text": "Blank ____", "answers": ["photosynthesis", "photo synthesis"], "allowTypos": true }
              ] }
            """;

    @Test void parsesAllTypesWithDefaults() {
        Quiz quiz = QuizJson.parse(SAMPLE);
        assertEquals("Science Basics", quiz.getTitle());
        assertEquals(3, quiz.getQuestions().size());
        var mcq = (MultipleChoiceQuestion) quiz.getQuestions().get(0);
        assertEquals(500, mcq.getPoints());
        assertEquals(30, mcq.getTimeLimitSec());
        assertEquals(1, mcq.getCorrectIndex());
        var tf = (TrueFalseQuestion) quiz.getQuestions().get(1);
        assertEquals(1000, tf.getPoints());
        assertEquals(20, tf.getTimeLimitSec());
        assertTrue(tf.isCorrect());
        var fib = (FillInTheBlankQuestion) quiz.getQuestions().get(2);
        assertTrue(fib.isAllowTypos());
        assertEquals(2, fib.getAcceptedAnswers().size());
    }

    @Test void roundTrip() {
        Quiz first = QuizJson.parse(SAMPLE);
        Quiz second = QuizJson.parse(QuizJson.toJson(first));
        assertEquals(QuizJson.toJson(first), QuizJson.toJson(second));
        assertEquals("Water boils at 100 °C.", second.getQuestions().get(1).getText());
    }

    @Test void bundledSeedsParse() throws Exception {
        for (String f : new String[]{"science-basics.json", "general-trivia.json"}) {
            try (var in = getClass().getResourceAsStream("/quizzes/" + f)) {
                assertNotNull(in, f);
                Quiz q = QuizJson.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                assertTrue(q.getQuestions().size() >= 8, f);
            }
        }
    }

    private String errorFor(String json) {
        return assertThrows(IllegalArgumentException.class, () -> QuizJson.parse(json)).getMessage();
    }

    @Test void errorMessages() {
        assertTrue(errorFor("not json").startsWith("Invalid JSON"));
        assertTrue(errorFor("[]").contains("object"));
        assertTrue(errorFor("{\"questions\":[]}").contains("title"));
        assertTrue(errorFor("{\"title\":\"t\"}").contains("questions"));
        assertTrue(errorFor("{\"title\":\"t\",\"questions\":[{\"type\":\"XYZ\",\"text\":\"a\"}]}")
                .startsWith("Question 1:"));
        String m = errorFor("{\"title\":\"t\",\"questions\":["
                + "{\"type\":\"TF\",\"text\":\"ok\",\"answer\":true},"
                + "{\"type\":\"MCQ\",\"text\":\"b\",\"options\":[\"a\",\"b\"],\"correctIndex\":5}]}");
        assertTrue(m.startsWith("Question 2:"), m);
        assertTrue(m.contains("correctIndex"), m);
        assertTrue(errorFor("{\"title\":\"t\",\"questions\":[{\"type\":\"TF\",\"text\":\"a\"}]}").contains("answer"));
        assertTrue(errorFor("{\"title\":\"t\",\"questions\":[{\"type\":\"FIB\",\"text\":\"a\",\"answers\":[]}]}")
                .contains("answers"));
        assertTrue(errorFor("{\"title\":\"t\",\"questions\":[{\"type\":\"TF\",\"text\":\"a\",\"answer\":true,\"points\":\"x\"}]}")
                .contains("points"));
    }
}
