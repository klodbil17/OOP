package com.quizapp.db;

import com.quizapp.game.GameSession;
import com.quizapp.model.Player;
import com.quizapp.model.PlayerAnswer;
import com.quizapp.model.Question;
import com.quizapp.model.QuestionType;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** Stores finished games and exports them as CSV. */
public class ResultDAO {
    private final Connection conn;

    public ResultDAO(Database db) { this.conn = db.getConnection(); }

    /** Saves a game with all players and answers in one transaction; returns the session id. */
    public long saveGame(GameSession session) {
        synchronized (conn) {
            try {
                conn.setAutoCommit(false);
                try {
                    long id = insertGame(session);
                    conn.commit();
                    return id;
                } catch (SQLException | RuntimeException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(true);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("Could not save game: " + e.getMessage(), e);
            }
        }
    }

    private long insertGame(GameSession session) throws SQLException {
        long quizId = session.getQuiz().getId();
        long sessionId;
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO game_session(quiz_id, quiz_title, pin) VALUES (?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
            if (quizId > 0) ps.setLong(1, quizId); else ps.setNull(1, java.sql.Types.INTEGER);
            ps.setString(2, session.getQuiz().getTitle());
            ps.setString(3, session.getPin());
            ps.executeUpdate();
            sessionId = key(ps);
        }
        List<Question> questions = session.getQuiz().getQuestions();
        int played = Math.min(questions.size(), session.getCurrentIndex() + 1);
        int rank = 1;
        for (Player p : session.leaderboard()) {
            long resultId;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO player_result(session_id, nickname, final_score, rank) VALUES (?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, sessionId);
                ps.setString(2, p.getNickname());
                ps.setInt(3, p.getScore());
                ps.setInt(4, rank++);
                ps.executeUpdate();
                resultId = key(ps);
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO player_answer(result_id, question_position, question_text, given_answer, is_correct, points) "
                            + "VALUES (?,?,?,?,?,?)")) {
                for (int i = 0; i < played; i++) {
                    Question q = questions.get(i);
                    PlayerAnswer a = p.getAnswers().get(i);
                    ps.setLong(1, resultId);
                    ps.setInt(2, i);
                    ps.setString(3, q.getText());
                    ps.setString(4, a == null ? null : displayGiven(q, a.given()));
                    ps.setInt(5, a != null && a.correct() ? 1 : 0);
                    ps.setInt(6, a == null ? 0 : a.points());
                    ps.executeUpdate();
                }
            }
        }
        return sessionId;
    }

    /** MCQ/TF answers are stored as the option label ("Chloroplast"), FIB as typed. */
    private static String displayGiven(Question q, String given) {
        if (q.getType() != QuestionType.FIB) {
            int b = q.bucketOf(given);
            if (b >= 0) return q.getDistributionLabels().get(b);
        }
        return given == null ? "" : given;
    }

    private static long key(PreparedStatement ps) throws SQLException {
        try (ResultSet keys = ps.getGeneratedKeys()) {
            if (!keys.next()) throw new SQLException("No generated key returned");
            return keys.getLong(1);
        }
    }

    /** CSV with columns rank,nickname,score,correct,q1..qN. Returns an empty-bodied header for unknown ids. */
    public String exportCsv(long sessionId) {
        synchronized (conn) {
            try {
                int questionCount = 0;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT COALESCE(MAX(a.question_position) + 1, 0) FROM player_answer a "
                                + "JOIN player_result r ON r.id = a.result_id WHERE r.session_id = ?")) {
                    ps.setLong(1, sessionId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) questionCount = rs.getInt(1);
                    }
                }
                StringBuilder sb = new StringBuilder("rank,nickname,score,correct");
                for (int i = 1; i <= questionCount; i++) sb.append(",q").append(i);
                sb.append('\n');

                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT id, nickname, final_score, rank FROM player_result WHERE session_id = ? ORDER BY rank, id")) {
                    ps.setLong(1, sessionId);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) appendRow(sb, rs, questionCount);
                    }
                }
                return sb.toString();
            } catch (SQLException e) {
                throw new IllegalStateException("Could not export results: " + e.getMessage(), e);
            }
        }
    }

    private void appendRow(StringBuilder sb, ResultSet rs, int questionCount) throws SQLException {
        long resultId = rs.getLong(1);
        String[] cells = new String[questionCount];
        java.util.Arrays.fill(cells, "");
        int correct = 0;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT question_position, given_answer, is_correct FROM player_answer WHERE result_id = ?")) {
            ps.setLong(1, resultId);
            try (ResultSet a = ps.executeQuery()) {
                while (a.next()) {
                    String given = a.getString(2);
                    boolean ok = a.getInt(3) != 0;
                    if (ok) correct++;
                    if (given != null) cells[a.getInt(1)] = (ok ? "✓ " : "✗ ") + given;
                }
            }
        }
        sb.append(rs.getInt(4)).append(',')
          .append(csv(rs.getString(2))).append(',')
          .append(rs.getInt(3)).append(',')
          .append(correct);
        for (String c : cells) sb.append(',').append(csv(c));
        sb.append('\n');
    }

    /** Quotes a field if it contains a comma, quote or line break. */
    static String csv(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    public List<SessionSummary> listSessions() {
        synchronized (conn) {
            List<SessionSummary> out = new ArrayList<>();
            String sql = "SELECT s.id, s.quiz_title, s.pin, s.played_at, COUNT(r.id) FROM game_session s "
                    + "LEFT JOIN player_result r ON r.session_id = s.id GROUP BY s.id ORDER BY s.id DESC";
            try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new SessionSummary(rs.getLong(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getInt(5)));
                }
                return out;
            } catch (SQLException e) {
                throw new IllegalStateException("Could not list sessions: " + e.getMessage(), e);
            }
        }
    }
}
