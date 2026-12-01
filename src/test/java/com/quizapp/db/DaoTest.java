package com.quizapp.db;

import com.quizapp.game.GameSession;
import com.quizapp.game.GameState;
import com.quizapp.model.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class DaoTest {
    @TempDir Path dir;
    private Database db;
    private QuizDAO quizDao;
    private ResultDAO resultDao;

    @BeforeEach void open() {
        db = new Database(dir.resolve("test.db").toString());
        quizDao = new QuizDAO(db);
        resultDao = new ResultDAO(db);
    }

    @AfterEach void close() { db.close(); }

    private Quiz sampleQuiz() {
        return new Quiz(0, "Sample", List.of(
                new MultipleChoiceQuestion(0, "Pick one, please", 800, 25, List.of("a", "b \"quoted\"", "c"), 1),
                new TrueFalseQuestion(0, "True?", 1000, 15, false),
                new FillInTheBlankQuestion(0, "Blank", 500, 30, List.of("first", "second"), true)));
    }

    @Test void quizRoundTrip() {
        long id = quizDao.save(sampleQuiz());
        assertTrue(id > 0);
        Quiz loaded = quizDao.findById(id).orElseThrow();
        assertEquals(id, loaded.getId());
        assertEquals("Sample", loaded.getTitle());
        var mcq = (MultipleChoiceQuestion) loaded.getQuestions().get(0);
        assertEquals(List.of("a", "b \"quoted\"", "c"), mcq.getOptions());
        assertEquals(1, mcq.getCorrectIndex());
        assertEquals(800, mcq.getPoints());
        assertEquals(25, mcq.getTimeLimitSec());
        var tf = (TrueFalseQuestion) loaded.getQuestions().get(1);
        assertFalse(tf.isCorrect());
        var fib = (FillInTheBlankQuestion) loaded.getQuestions().get(2);
        assertEquals(List.of("first", "second"), fib.getAcceptedAnswers());
        assertTrue(fib.isAllowTypos());
    }

    @Test void listCountDelete() {
        assertEquals(0, quizDao.count());
        assertTrue(quizDao.findById(99).isEmpty());
        long a = quizDao.save(sampleQuiz());
        quizDao.save(new Quiz(0, "Second", List.of(new TrueFalseQuestion(0, "x", 10, 10, true))));
        assertEquals(2, quizDao.count());
        List<QuizSummary> list = quizDao.listAll();
        assertEquals(new QuizSummary(a, "Sample", 3), list.get(0));
        assertEquals(1, list.get(1).questionCount());
        assertTrue(quizDao.delete(a));
        assertFalse(quizDao.delete(a));
        assertEquals(1, quizDao.count());
        assertTrue(quizDao.findById(a).isEmpty());
    }

    @Test void seederLoadsOnlyWhenEmpty() {
        Seeder.seedIfEmpty(quizDao);
        assertEquals(2, quizDao.count());
        Seeder.seedIfEmpty(quizDao);
        assertEquals(2, quizDao.count());
    }

    @Test void saveGameAndCsv() {
        long quizId = quizDao.save(sampleQuiz());
        Quiz quiz = quizDao.findById(quizId).orElseThrow();
        AtomicLong now = new AtomicLong(0);
        GameSession game = new GameSession("111111", quiz, now::get);
        Player ann = game.addPlayer("Ann, the \"Great\"");
        Player bob = game.addPlayer("Bob");
        game.start();
        game.submitAnswer(ann.getId(), "1");
        game.submitAnswer(bob.getId(), "0");
        game.reveal(); game.next();
        game.submitAnswer(ann.getId(), "true"); // wrong
        game.reveal(); game.next();
        game.submitAnswer(ann.getId(), "frist, ok"); // wrong, contains comma
        game.reveal(); game.next();
        assertEquals(GameState.FINISHED, game.getState());

        long sid = resultDao.saveGame(game);
        List<SessionSummary> sessions = resultDao.listSessions();
        assertEquals(1, sessions.size());
        assertEquals(sid, sessions.get(0).id());
        assertEquals("Sample", sessions.get(0).quizTitle());
        assertEquals("111111", sessions.get(0).pin());
        assertEquals(2, sessions.get(0).playerCount());

        String[] lines = resultDao.exportCsv(sid).split("\n");
        assertEquals("rank,nickname,score,correct,q1,q2,q3", lines[0]);
        assertTrue(lines[1].startsWith("1,\"Ann, the \"\"Great\"\"\",800,1,"), lines[1]);
        assertTrue(lines[1].contains("\"✓ b \"\"quoted\"\"\""), lines[1]);
        assertTrue(lines[1].contains(",✗ True,"), lines[1]);
        assertTrue(lines[1].endsWith(",\"✗ frist, ok\""), lines[1]);
        assertEquals("2,Bob,0,0,✗ a,,", lines[2]);
        assertEquals(3, lines.length);
    }

    @Test void csvQuoting() {
        assertEquals("plain", ResultDAO.csv("plain"));
        assertEquals("\"a,b\"", ResultDAO.csv("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", ResultDAO.csv("say \"hi\""));
        assertEquals("\"line1\nline2\"", ResultDAO.csv("line1\nline2"));
        assertEquals("", ResultDAO.csv(null));
    }
}
