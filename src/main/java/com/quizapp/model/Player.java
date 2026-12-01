package com.quizapp.model;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A participant in a game. Encapsulation: score and streak can only change through
 * {@link #recordAnswer}, so they always stay consistent with the answers.
 */
public class Player {
    private final String id = UUID.randomUUID().toString();
    private final String token = UUID.randomUUID().toString();
    private final String nickname;
    private final Map<Integer, PlayerAnswer> answers = new HashMap<>();
    private int score;
    private int streak;
    private volatile boolean connected = false; // the web layer sets true when the socket attaches

    public Player(String nickname) { this.nickname = nickname; }

    public String getId() { return id; }
    /** Secret used to rejoin after a reconnect; never shown to other players. */
    public String getToken() { return token; }
    public String getNickname() { return nickname; }
    public int getScore() { return score; }
    public int getStreak() { return streak; }
    public boolean isConnected() { return connected; }
    public void setConnected(boolean connected) { this.connected = connected; }

    public boolean hasAnswered(int questionIndex) { return answers.containsKey(questionIndex); }

    public void recordAnswer(int questionIndex, String given, boolean correct, int points, long elapsedMs) {
        answers.put(questionIndex, new PlayerAnswer(given, correct, points, elapsedMs));
        score += points;
        streak = correct ? streak + 1 : 0;
    }

    /** Called when a question ended without an answer from this player: the streak is lost. */
    public void resetStreak() { streak = 0; }

    public Map<Integer, PlayerAnswer> getAnswers() { return Collections.unmodifiableMap(answers); }
}
