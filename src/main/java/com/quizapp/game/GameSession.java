package com.quizapp.game;

import com.quizapp.model.AnswerResult;
import com.quizapp.model.Player;
import com.quizapp.model.Question;
import com.quizapp.model.Quiz;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * One live game: a state machine (LOBBY, QUESTION, REVEAL, FINISHED) plus its players.
 *
 * <p>OOP ideas: <b>encapsulation</b> - state changes only through the public methods, which
 * enforce the rules; and the clock is injected ({@link LongSupplier}) so tests can control time.
 * Every public method is {@code synchronized} because WebSocket threads and the timer thread
 * all touch the same session.</p>
 */
public class GameSession {
    private static final int MAX_PLAYERS = 200;
    private static final int MAX_NAME = 20;
    private static final int MAX_ANSWER = 200;

    private final String pin;
    private final Quiz quiz;
    private final LongSupplier clockMs;
    private final String hostToken = UUID.randomUUID().toString();
    private final List<Player> players = new ArrayList<>();

    private GameState state = GameState.LOBBY;
    private int currentIndex = -1;
    private long questionStartMs;

    public GameSession(String pin, Quiz quiz, LongSupplier clockMs) {
        this.pin = pin;
        this.quiz = quiz;
        this.clockMs = clockMs;
    }

    public String getPin() { return pin; }
    public Quiz getQuiz() { return quiz; }
    public synchronized GameState getState() { return state; }
    public synchronized int getCurrentIndex() { return currentIndex; }
    public String getHostToken() { return hostToken; }

    public synchronized Question getCurrentQuestion() {
        if (state == GameState.QUESTION || state == GameState.REVEAL) {
            return quiz.getQuestions().get(currentIndex);
        }
        return null;
    }

    public synchronized Player addPlayer(String nickname) {
        if (state == GameState.FINISHED) {
            throw new IllegalArgumentException("This game has already finished");
        }
        String name = nickname == null ? "" : nickname.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Please enter a nickname");
        }
        if (name.length() > MAX_NAME) {
            throw new IllegalArgumentException("Nickname can be at most " + MAX_NAME + " characters");
        }
        if (players.size() >= MAX_PLAYERS) {
            throw new IllegalArgumentException("This game is full");
        }
        for (Player p : players) {
            if (p.getNickname().equalsIgnoreCase(name)) {
                throw new IllegalArgumentException("That nickname is already taken");
            }
        }
        Player player = new Player(name);
        players.add(player);
        return player;
    }

    public synchronized Optional<Player> findByToken(String token) {
        return players.stream().filter(p -> p.getToken().equals(token)).findFirst();
    }

    public synchronized Optional<Player> findById(String id) {
        return players.stream().filter(p -> p.getId().equals(id)).findFirst();
    }

    public synchronized void kick(String playerId) {
        players.removeIf(p -> p.getId().equals(playerId));
    }

    public synchronized List<Player> getPlayers() { return new ArrayList<>(players); }

    public synchronized void start() {
        if (state != GameState.LOBBY) throw new IllegalStateException("Game already started");
        if (players.isEmpty()) throw new IllegalStateException("Cannot start without players");
        beginQuestion(0);
    }

    public synchronized void reveal() {
        if (state == GameState.REVEAL) return;
        if (state != GameState.QUESTION) throw new IllegalStateException("No question is running");
        endQuestion();
        state = GameState.REVEAL;
    }

    /** Players who skipped the current question lose their streak (no fake answer is recorded). */
    private void endQuestion() {
        for (Player p : players) {
            if (!p.hasAnswered(currentIndex)) p.resetStreak();
        }
    }

    public synchronized void next() {
        if (state != GameState.REVEAL) throw new IllegalStateException("Reveal the answer first");
        if (currentIndex + 1 >= quiz.getQuestions().size()) {
            state = GameState.FINISHED;
        } else {
            beginQuestion(currentIndex + 1);
        }
    }

    public synchronized void finish() {
        if (state == GameState.QUESTION) endQuestion();
        state = GameState.FINISHED;
    }

    private void beginQuestion(int index) {
        currentIndex = index;
        state = GameState.QUESTION;
        questionStartMs = clockMs.getAsLong();
    }

    public synchronized AnswerResult submitAnswer(String playerId, String raw) {
        if (state != GameState.QUESTION) throw new IllegalStateException("No question is open");
        if (raw == null) raw = "";
        if (raw.length() > MAX_ANSWER) throw new IllegalStateException("Answer is too long");
        Player player = findById(playerId).orElseThrow(() -> new IllegalStateException("Unknown player"));
        if (isTimeUp()) throw new IllegalStateException("Time is up");
        if (player.hasAnswered(currentIndex)) throw new IllegalStateException("You already answered");

        Question q = quiz.getQuestions().get(currentIndex);
        long elapsed = clockMs.getAsLong() - questionStartMs;
        boolean correct = q.checkAnswer(raw);
        int streakAfter = correct ? player.getStreak() + 1 : 0;
        int points = Scoring.pointsFor(correct, q.getPoints(), elapsed, q.getTimeLimitSec(), streakAfter);
        player.recordAnswer(currentIndex, raw, correct, points, elapsed);
        return new AnswerResult(correct, points, player.getScore(), player.getStreak(), q.getCorrectAnswerDisplay());
    }

    public synchronized long remainingMs() {
        if (state != GameState.QUESTION) return 0;
        long limit = quiz.getQuestions().get(currentIndex).getTimeLimitSec() * 1000L;
        return Math.max(0, limit - (clockMs.getAsLong() - questionStartMs));
    }

    public synchronized boolean isTimeUp() {
        return state == GameState.QUESTION && remainingMs() <= 0;
    }

    public synchronized int answeredCount() {
        if (currentIndex < 0) return 0;
        int n = 0;
        for (Player p : players) if (p.hasAnswered(currentIndex)) n++;
        return n;
    }

    public synchronized boolean allConnectedAnswered() {
        if (currentIndex < 0) return false;
        boolean any = false;
        for (Player p : players) {
            if (!p.isConnected()) continue;
            any = true;
            if (!p.hasAnswered(currentIndex)) return false;
        }
        return any;
    }

    public synchronized int[] distribution() {
        Question q = getCurrentQuestion();
        if (q == null) return new int[0];
        int[] counts = new int[q.getDistributionLabels().size()];
        for (Player p : players) {
            var a = p.getAnswers().get(currentIndex);
            if (a == null) continue;
            int b = q.bucketOf(a.given());
            if (b >= 0 && b < counts.length) counts[b]++;
        }
        return counts;
    }

    /** Score descending; ties keep join order (the sort is stable). */
    public synchronized List<Player> leaderboard() {
        List<Player> sorted = new ArrayList<>(players);
        sorted.sort(Comparator.comparingInt(Player::getScore).reversed());
        return sorted;
    }
}
