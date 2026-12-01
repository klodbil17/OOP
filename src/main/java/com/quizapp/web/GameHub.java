package com.quizapp.web;

import com.quizapp.db.QuizDAO;
import com.quizapp.db.ResultDAO;
import com.quizapp.game.GameManager;
import com.quizapp.game.GameSession;
import com.quizapp.model.Quiz;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * App-wide registry of live games and their {@link GameController}s, plus the shared timer thread.
 *
 * <p>Cleanup policy: a finished game stays in memory for {@link #FINISHED_TTL_MIN} minutes (2 h) so
 * the teacher can still download the CSV, then it is removed. A game that never finishes is removed
 * after {@link #ABANDONED_TTL_MIN} minutes (24 h) so abandoned lobbies cannot leak memory.</p>
 */
public class GameHub {
    static final long FINISHED_TTL_MIN = 120;
    static final long ABANDONED_TTL_MIN = 24 * 60;

    private final GameManager manager = new GameManager();
    private final Map<String, GameController> controllers = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "quiz-timer");
        t.setDaemon(true);
        return t;
    });
    private final QuizDAO quizDao;
    private final ResultDAO resultDao;
    private volatile String lanIp;
    private volatile int port;

    public GameHub(QuizDAO quizDao, ResultDAO resultDao, String lanIp, int port) {
        this.quizDao = quizDao;
        this.resultDao = resultDao;
        this.lanIp = lanIp;
        this.port = port;
    }

    void setPort(int port) { this.port = port; }
    int port() { return port; }
    String lanIp() { return lanIp; }
    QuizDAO quizDao() { return quizDao; }
    ResultDAO resultDao() { return resultDao; }
    GameManager manager() { return manager; }

    GameController create(Quiz quiz) {
        GameSession session = manager.create(quiz);
        String joinUrl = "http://" + lanIp + ":" + port + "/?pin=" + session.getPin();
        GameController c = new GameController(session, resultDao, scheduler, joinUrl, this::scheduleFinishedCleanup);
        controllers.put(session.getPin(), c);
        scheduler.schedule(() -> remove(session.getPin()), ABANDONED_TTL_MIN, TimeUnit.MINUTES);
        return c;
    }

    Optional<GameController> get(String pin) {
        return pin == null ? Optional.empty() : Optional.ofNullable(controllers.get(pin));
    }

    void remove(String pin) {
        controllers.remove(pin);
        manager.remove(pin);
    }

    private void scheduleFinishedCleanup(String pin) {
        scheduler.schedule(() -> remove(pin), FINISHED_TTL_MIN, TimeUnit.MINUTES);
    }

    void shutdown() { scheduler.shutdownNow(); }
}
