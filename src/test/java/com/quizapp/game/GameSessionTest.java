package com.quizapp.game;

import com.quizapp.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class GameSessionTest {
    private AtomicLong now;
    private GameSession game;

    @BeforeEach void setUp() {
        now = new AtomicLong(1_000_000);
        Quiz quiz = new Quiz(1, "Test", List.of(
                new MultipleChoiceQuestion(1, "Q1", 1000, 20, List.of("a", "b", "c"), 1),
                new TrueFalseQuestion(2, "Q2", 1000, 10, true)));
        game = new GameSession("123456", quiz, now::get);
    }

    @Test void joinRules() {
        Player p = game.addPlayer("  Ann  ");
        assertEquals("Ann", p.getNickname());
        assertThrows(IllegalArgumentException.class, () -> game.addPlayer("ann"));
        assertThrows(IllegalArgumentException.class, () -> game.addPlayer("   "));
        assertThrows(IllegalArgumentException.class, () -> game.addPlayer(null));
        assertThrows(IllegalArgumentException.class, () -> game.addPlayer("x".repeat(21)));
        assertEquals(20, game.addPlayer("y".repeat(20)).getNickname().length());
        assertEquals(2, game.getPlayers().size());
        assertTrue(game.findByToken(p.getToken()).isPresent());
        assertTrue(game.findById(p.getId()).isPresent());
        assertTrue(game.findByToken("nope").isEmpty());
    }

    @Test void maxPlayers() {
        for (int i = 0; i < 200; i++) game.addPlayer("p" + i);
        assertThrows(IllegalArgumentException.class, () -> game.addPlayer("one more"));
    }

    @Test void kickRemovesPlayer() {
        Player p = game.addPlayer("Ann");
        game.kick(p.getId());
        assertTrue(game.getPlayers().isEmpty());
        game.addPlayer("Ann"); // name free again
    }

    @Test void startNeedsPlayersAndLobby() {
        assertThrows(IllegalStateException.class, () -> game.start());
        game.addPlayer("Ann");
        assertNull(game.getCurrentQuestion());
        assertEquals(-1, game.getCurrentIndex());
        game.start();
        assertEquals(GameState.QUESTION, game.getState());
        assertEquals(0, game.getCurrentIndex());
        assertEquals("Q1", game.getCurrentQuestion().getText());
        assertThrows(IllegalStateException.class, () -> game.start());
    }

    @Test void answerScoringUsesClock() {
        Player p = game.addPlayer("Ann");
        game.start();
        now.addAndGet(10_000);
        AnswerResult r = game.submitAnswer(p.getId(), "B");
        assertTrue(r.correct());
        assertEquals(750, r.pointsEarned());
        assertEquals(750, r.totalScore());
        assertEquals(1, r.streak());
        assertEquals("B: b", r.correctAnswerDisplay());
    }

    @Test void wrongAnswerResetsStreak() {
        Player p = game.addPlayer("Ann");
        game.start();
        AnswerResult r = game.submitAnswer(p.getId(), "0");
        assertFalse(r.correct());
        assertEquals(0, r.pointsEarned());
        assertEquals(0, r.streak());
    }

    @Test void rejectsLateDoubleAndUnknown() {
        Player p = game.addPlayer("Ann");
        Player q = game.addPlayer("Bob");
        assertThrows(IllegalStateException.class, () -> game.submitAnswer(p.getId(), "1")); // lobby
        game.start();
        game.submitAnswer(p.getId(), "1");
        assertThrows(IllegalStateException.class, () -> game.submitAnswer(p.getId(), "1")); // double
        assertThrows(IllegalStateException.class, () -> game.submitAnswer("ghost", "1"));
        now.addAndGet(19_999);
        assertFalse(game.isTimeUp());
        assertEquals(1, game.remainingMs());
        now.addAndGet(1);
        assertTrue(game.isTimeUp());
        assertEquals(0, game.remainingMs());
        assertThrows(IllegalStateException.class, () -> game.submitAnswer(q.getId(), "1")); // exactly at limit
        game.reveal();
        assertThrows(IllegalStateException.class, () -> game.submitAnswer(q.getId(), "1")); // after reveal
    }

    @Test void fullFlow() {
        Player p = game.addPlayer("Ann");
        game.start();
        assertEquals(20_000, game.remainingMs());
        game.reveal();
        assertEquals(GameState.REVEAL, game.getState());
        assertEquals(0, game.remainingMs());
        game.reveal(); // no-op
        assertEquals(GameState.REVEAL, game.getState());
        assertNotNull(game.getCurrentQuestion());
        game.next();
        assertEquals(1, game.getCurrentIndex());
        assertEquals(GameState.QUESTION, game.getState());
        assertThrows(IllegalStateException.class, () -> game.next());
        game.submitAnswer(p.getId(), "true");
        game.reveal();
        game.next();
        assertEquals(GameState.FINISHED, game.getState());
        assertNull(game.getCurrentQuestion());
        assertThrows(IllegalArgumentException.class, () -> game.addPlayer("Late"));
    }

    @Test void finishFromAnywhere() {
        game.finish();
        assertEquals(GameState.FINISHED, game.getState());
    }

    @Test void revealOutsideQuestionFails() {
        assertThrows(IllegalStateException.class, () -> game.reveal());
    }

    @Test void answersResetPerQuestion() {
        Player p = game.addPlayer("Ann");
        game.start();
        game.submitAnswer(p.getId(), "1");
        assertEquals(1, game.answeredCount());
        game.reveal();
        game.next();
        assertEquals(0, game.answeredCount());
        AnswerResult r = game.submitAnswer(p.getId(), "t");
        assertEquals(2, r.streak());
        assertEquals(1100, r.pointsEarned());
    }

    @Test void allConnectedAnswered() {
        Player a = game.addPlayer("Ann");
        Player b = game.addPlayer("Bob");
        assertFalse(game.allConnectedAnswered());
        a.setConnected(true);
        b.setConnected(true);
        game.start();
        game.submitAnswer(a.getId(), "1");
        assertFalse(game.allConnectedAnswered());
        b.setConnected(false);
        assertTrue(game.allConnectedAnswered());
        a.setConnected(false);
        assertFalse(game.allConnectedAnswered()); // nobody connected
    }

    @Test void distributionCountsBuckets() {
        Player a = game.addPlayer("Ann");
        Player b = game.addPlayer("Bob");
        Player c = game.addPlayer("Cy");
        game.addPlayer("Dee"); // never answers
        game.start();
        game.submitAnswer(a.getId(), "1");
        game.submitAnswer(b.getId(), "B");
        game.submitAnswer(c.getId(), "0");
        assertArrayEquals(new int[]{1, 2, 0}, game.distribution());
    }

    @Test void leaderboardOrderAndTies() {
        Player a = game.addPlayer("Ann");
        Player b = game.addPlayer("Bob");
        Player c = game.addPlayer("Cy");
        game.start();
        game.submitAnswer(b.getId(), "1");   // 1000
        game.submitAnswer(c.getId(), "1");   // 1000 (tie with Bob, joined later)
        game.submitAnswer(a.getId(), "0");   // 0
        List<Player> lb = game.leaderboard();
        assertEquals(List.of("Bob", "Cy", "Ann"), lb.stream().map(Player::getNickname).toList());
    }

    @Test void playersDefaultToDisconnected() {
        assertFalse(game.addPlayer("Ann").isConnected());
    }

    @Test void missedQuestionResetsStreakOnReveal() {
        Player a = game.addPlayer("Ann");
        Player b = game.addPlayer("Bob");
        game.start();
        game.submitAnswer(a.getId(), "1");
        game.submitAnswer(b.getId(), "1");
        game.reveal();
        game.next();
        game.submitAnswer(a.getId(), "true");
        game.reveal(); // Bob skipped question 2
        assertEquals(2, a.getStreak());
        assertEquals(0, b.getStreak());
        assertEquals(1, b.getAnswers().size()); // no fake answer recorded
    }

    @Test void finishDuringQuestionResetsStreaksAndFinishes() {
        Player a = game.addPlayer("Ann");
        game.start();
        game.submitAnswer(a.getId(), "1");
        game.reveal();
        game.next();
        game.finish();
        assertEquals(GameState.FINISHED, game.getState());
        assertEquals(0, a.getStreak());
        assertEquals(1000, a.getScore());
    }

    @Test void answerTooLongRejectedNullCountsWrong() {
        Player a = game.addPlayer("Ann");
        Player b = game.addPlayer("Bob");
        game.start();
        var ex = assertThrows(IllegalStateException.class, () -> game.submitAnswer(a.getId(), "x".repeat(201)));
        assertEquals("Answer is too long", ex.getMessage());
        assertFalse(a.hasAnswered(0));
        assertFalse(game.submitAnswer(a.getId(), "x".repeat(200)).correct());
        AnswerResult r = game.submitAnswer(b.getId(), null);
        assertFalse(r.correct());
        assertEquals(0, r.pointsEarned());
    }
}
