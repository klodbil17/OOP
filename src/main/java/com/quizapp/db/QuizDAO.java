package com.quizapp.db;

import com.quizapp.model.FillInTheBlankQuestion;
import com.quizapp.model.MultipleChoiceQuestion;
import com.quizapp.model.Question;
import com.quizapp.model.Quiz;
import com.quizapp.model.TrueFalseQuestion;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Data access object for quizzes. It hides all SQL: the rest of the app works with
 * {@link Quiz} objects. Loading uses a factory {@code switch} on the question type.
 */
public class QuizDAO {
    private final Connection conn;

    public QuizDAO(Database db) { this.conn = db.getConnection(); }

    /** Saves the quiz in one transaction and returns the new id. */
    public long save(Quiz quiz) {
        synchronized (conn) {
            try {
                conn.setAutoCommit(false);
                try {
                    long quizId = insertQuiz(quiz);
                    int pos = 0;
                    for (Question q : quiz.getQuestions()) insertQuestion(quizId, pos++, q);
                    conn.commit();
                    return quizId;
                } catch (SQLException | RuntimeException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(true);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("Could not save quiz: " + e.getMessage(), e);
            }
        }
    }

    private long insertQuiz(Quiz quiz) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO quiz(title) VALUES (?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, quiz.getTitle());
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    private void insertQuestion(long quizId, int position, Question q) throws SQLException {
        String correct;
        boolean typos = false;
        List<String> choices = List.of();
        List<String> accepted = List.of();
        if (q instanceof MultipleChoiceQuestion m) {
            correct = String.valueOf(m.getCorrectIndex());
            choices = m.getOptions();
        } else if (q instanceof TrueFalseQuestion t) {
            correct = String.valueOf(t.isCorrect());
        } else if (q instanceof FillInTheBlankQuestion f) {
            correct = f.getAcceptedAnswers().get(0);
            typos = f.isAllowTypos();
            accepted = f.getAcceptedAnswers();
        } else {
            throw new IllegalArgumentException("Unsupported question type: " + q.getType());
        }
        long questionId;
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO question(quiz_id, position, type, text, points, time_limit, correct_answer, allow_typos) "
                        + "VALUES (?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, quizId);
            ps.setInt(2, position);
            ps.setString(3, q.getType().name());
            ps.setString(4, q.getText());
            ps.setInt(5, q.getPoints());
            ps.setInt(6, q.getTimeLimitSec());
            ps.setString(7, correct);
            ps.setInt(8, typos ? 1 : 0);
            ps.executeUpdate();
            questionId = generatedKey(ps);
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO choice(question_id, position, text) VALUES (?,?,?)")) {
            int i = 0;
            for (String c : choices) {
                ps.setLong(1, questionId);
                ps.setInt(2, i++);
                ps.setString(3, c);
                ps.executeUpdate();
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO accepted_answer(question_id, answer) VALUES (?,?)")) {
            for (String a : accepted) {
                ps.setLong(1, questionId);
                ps.setString(2, a);
                ps.executeUpdate();
            }
        }
    }

    private static long generatedKey(PreparedStatement ps) throws SQLException {
        try (ResultSet keys = ps.getGeneratedKeys()) {
            if (!keys.next()) throw new SQLException("No generated key returned");
            return keys.getLong(1);
        }
    }

    public Optional<Quiz> findById(long id) {
        synchronized (conn) {
            try {
                String title;
                try (PreparedStatement ps = conn.prepareStatement("SELECT title FROM quiz WHERE id = ?")) {
                    ps.setLong(1, id);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) return Optional.empty();
                        title = rs.getString(1);
                    }
                }
                List<Question> questions = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT id, type, text, points, time_limit, correct_answer, allow_typos "
                                + "FROM question WHERE quiz_id = ? ORDER BY position")) {
                    ps.setLong(1, id);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) questions.add(readQuestion(rs));
                    }
                }
                return Optional.of(new Quiz(id, title, questions));
            } catch (SQLException e) {
                throw new IllegalStateException("Could not load quiz: " + e.getMessage(), e);
            }
        }
    }

    /** Factory: builds the right Question subclass from the stored type. */
    private Question readQuestion(ResultSet rs) throws SQLException {
        long qid = rs.getLong("id");
        String text = rs.getString("text");
        int points = rs.getInt("points");
        int limit = rs.getInt("time_limit");
        String correct = rs.getString("correct_answer");
        return switch (rs.getString("type")) {
            case "MCQ" -> new MultipleChoiceQuestion(qid, text, points, limit,
                    stringList("SELECT text FROM choice WHERE question_id = ? ORDER BY position", qid),
                    Integer.parseInt(correct));
            case "TF" -> new TrueFalseQuestion(qid, text, points, limit, Boolean.parseBoolean(correct));
            case "FIB" -> new FillInTheBlankQuestion(qid, text, points, limit,
                    stringList("SELECT answer FROM accepted_answer WHERE question_id = ? ORDER BY id", qid),
                    rs.getInt("allow_typos") != 0);
            default -> throw new IllegalStateException("Unknown question type in database");
        };
    }

    private List<String> stringList(String sql, long questionId) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, questionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString(1));
            }
        }
        return out;
    }

    public List<QuizSummary> listAll() {
        synchronized (conn) {
            List<QuizSummary> out = new ArrayList<>();
            String sql = "SELECT q.id, q.title, COUNT(qu.id) FROM quiz q "
                    + "LEFT JOIN question qu ON qu.quiz_id = q.id GROUP BY q.id, q.title ORDER BY q.id";
            try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new QuizSummary(rs.getLong(1), rs.getString(2), rs.getInt(3)));
                return out;
            } catch (SQLException e) {
                throw new IllegalStateException("Could not list quizzes: " + e.getMessage(), e);
            }
        }
    }

    public boolean delete(long id) {
        synchronized (conn) {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM quiz WHERE id = ?")) {
                ps.setLong(1, id);
                return ps.executeUpdate() > 0;
            } catch (SQLException e) {
                throw new IllegalStateException("Could not delete quiz: " + e.getMessage(), e);
            }
        }
    }

    public int count() {
        synchronized (conn) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM quiz");
                 ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            } catch (SQLException e) {
                throw new IllegalStateException("Could not count quizzes: " + e.getMessage(), e);
            }
        }
    }
}
