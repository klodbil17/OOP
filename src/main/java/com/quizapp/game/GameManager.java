package com.quizapp.game;

import com.quizapp.model.Quiz;

import java.security.SecureRandom;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps all live games, looked up by their 6-digit PIN. */
public class GameManager {
    private final Map<String, GameSession> sessions = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public GameSession create(Quiz quiz) {
        while (true) {
            String pin = String.valueOf(100000 + random.nextInt(900000));
            GameSession session = new GameSession(pin, quiz, System::currentTimeMillis);
            if (sessions.putIfAbsent(pin, session) == null) return session;
        }
    }

    public Optional<GameSession> get(String pin) {
        return pin == null ? Optional.empty() : Optional.ofNullable(sessions.get(pin));
    }

    public void remove(String pin) {
        if (pin != null) sessions.remove(pin);
    }
}
