package com.quizapp.game;

import com.quizapp.model.Quiz;
import com.quizapp.model.TrueFalseQuestion;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GameManagerTest {
    private final Quiz quiz = new Quiz(0, "t", List.of(new TrueFalseQuestion(0, "x", 10, 10, true)));

    @Test void createsUniqueSixDigitPins() {
        GameManager m = new GameManager();
        Set<String> pins = new HashSet<>();
        for (int i = 0; i < 300; i++) {
            String pin = m.create(quiz).getPin();
            assertTrue(pin.matches("[1-9]\\d{5}"), pin);
            assertTrue(pins.add(pin));
        }
    }

    @Test void getAndRemove() {
        GameManager m = new GameManager();
        GameSession s = m.create(quiz);
        assertSame(s, m.get(s.getPin()).orElseThrow());
        assertTrue(m.get("000000").isEmpty());
        m.remove(s.getPin());
        assertTrue(m.get(s.getPin()).isEmpty());
    }
}
