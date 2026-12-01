package com.quizapp.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.quizapp.db.ResultDAO;
import com.quizapp.game.GameSession;
import com.quizapp.game.GameState;
import com.quizapp.model.AnswerResult;
import com.quizapp.model.MultipleChoiceQuestion;
import com.quizapp.model.Player;
import com.quizapp.model.PlayerAnswer;
import com.quizapp.model.Question;
import io.javalin.websocket.WsContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Owns everything live about ONE game: player/host sockets, the auto-reveal timer and all broadcasting.
 *
 * <p>Concurrency: every public state-changing method is {@code synchronized} on this controller, so
 * "last answer arrives" and "timer fires" and "host presses reveal" are serialised. {@link #revealLocked()}
 * checks the session state is still QUESTION before revealing, so a question is revealed (and
 * broadcast) exactly once no matter who gets there first. Sends happen under that same lock, which
 * also keeps message order consistent.</p>
 */
public class GameController {
    static final ObjectMapper MAPPER = new ObjectMapper();

    private final GameSession session;
    private final ResultDAO resultDao;
    private final ScheduledExecutorService timer;
    private final String joinUrl;
    private final Consumer<String> onFinished;

    private final Map<String, WsContext> playerSockets = new HashMap<>();   // playerId -> ctx
    private final Map<String, String> socketToPlayer = new HashMap<>();     // ws sessionId -> playerId
    private final List<WsContext> hosts = new ArrayList<>();
    private ScheduledFuture<?> pending;
    private boolean finalized;
    private volatile Long savedSessionId;

    GameController(GameSession session, ResultDAO resultDao, ScheduledExecutorService timer,
                   String joinUrl, Consumer<String> onFinished) {
        this.session = session;
        this.resultDao = resultDao;
        this.timer = timer;
        this.joinUrl = joinUrl;
        this.onFinished = onFinished;
    }

    public GameSession session() { return session; }
    /** DB id of the saved results, or null if not (yet) saved / nothing to save. */
    public Long savedSessionId() { return savedSessionId; }
    String csvUrl() { return "/api/games/" + session.getPin() + "/results.csv"; }

    // ---------- low level helpers ----------

    static ObjectNode msg(String type) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("type", type);
        return n;
    }

    static void send(WsContext ctx, ObjectNode node) {
        try {
            synchronized (ctx.session) {
                if (ctx.session.isOpen()) ctx.send(MAPPER.writeValueAsString(node));
            }
        } catch (Exception ignored) {
            // a dead socket must never break the game; its close handler cleans up
        }
    }

    static void error(WsContext ctx, String message) {
        ObjectNode n = msg("error");
        n.put("message", message);
        send(ctx, n);
    }

    private void toAllPlayers(ObjectNode node) {
        for (WsContext c : new ArrayList<>(playerSockets.values())) send(c, node);
    }

    private void toHosts(ObjectNode node) {
        for (WsContext c : new ArrayList<>(hosts)) send(c, node);
    }

    // ---------- players ----------

    public synchronized void playerJoin(WsContext ctx, String nickname) {
        if (socketToPlayer.containsKey(ctx.sessionId())) {
            error(ctx, "You already joined this game");
            return;
        }
        Player p;
        try {
            p = session.addPlayer(nickname);
        } catch (IllegalArgumentException e) {
            error(ctx, e.getMessage());
            return;
        }
        attach(ctx, p);
        sendJoined(ctx, p);
        sendPlayerState(ctx, p);
        afterRosterChange();
    }

    public synchronized void playerRejoin(WsContext ctx, String token) {
        Player p = token == null ? null : session.findByToken(token).orElse(null);
        if (p == null) {
            error(ctx, "Could not rejoin: unknown player (you may have been removed)");
            return;
        }
        WsContext old = playerSockets.get(p.getId());
        if (old != null && !old.sessionId().equals(ctx.sessionId())) {
            socketToPlayer.remove(old.sessionId());
            try { old.closeSession(1000, "Replaced by a newer connection"); } catch (Exception ignored) { }
        }
        attach(ctx, p);
        sendJoined(ctx, p);
        sendPlayerState(ctx, p);
        afterRosterChange();
    }

    private void attach(WsContext ctx, Player p) {
        p.setConnected(true);
        playerSockets.put(p.getId(), ctx);
        socketToPlayer.put(ctx.sessionId(), p.getId());
    }

    private void sendJoined(WsContext ctx, Player p) {
        ObjectNode n = msg("joined");
        n.put("playerId", p.getId());
        n.put("token", p.getToken());
        n.put("nickname", p.getNickname());
        send(ctx, n);
    }

    private void afterRosterChange() {
        broadcastHostLobby();
        if (session.getState() == GameState.LOBBY) toAllPlayers(playerLobbyMsg());
        else if (session.getState() == GameState.QUESTION) toHosts(progressMsg());
        autoRevealIfReady();
    }

    private ObjectNode playerLobbyMsg() {
        ObjectNode n = msg("lobby");
        n.put("playerCount", session.getPlayers().size());
        return n;
    }

    /** Current state for a (re)connecting player. */
    private void sendPlayerState(WsContext ctx, Player p) {
        switch (session.getState()) {
            case LOBBY -> send(ctx, playerLobbyMsg());
            case QUESTION -> send(ctx, p.hasAnswered(session.getCurrentIndex()) ? msg("locked") : questionMsg(false));
            case REVEAL -> send(ctx, resultMsg(p, rankMap()));
            case FINISHED -> send(ctx, playerEndMsg(p));
        }
    }

    public synchronized void playerAnswer(WsContext ctx, String value) {
        String pid = socketToPlayer.get(ctx.sessionId());
        if (pid == null) {
            error(ctx, "Join the game first");
            return;
        }
        try {
            AnswerResult ignored = session.submitAnswer(pid, value);
        } catch (IllegalStateException e) {
            error(ctx, e.getMessage());
            return;
        }
        send(ctx, msg("locked"));
        toHosts(progressMsg());
        autoRevealIfReady();
    }

    public synchronized void playerDisconnected(WsContext ctx) {
        String pid = socketToPlayer.remove(ctx.sessionId());
        if (pid == null) return;                       // never joined, or replaced by a newer socket
        playerSockets.remove(pid);
        session.findById(pid).ifPresent(p -> p.setConnected(false));
        broadcastHostLobby();
        if (session.getState() == GameState.QUESTION) toHosts(progressMsg());
        autoRevealIfReady();
    }

    // ---------- host ----------

    public synchronized void hostConnected(WsContext ctx) {
        hosts.add(ctx);
        send(ctx, hostLobbyMsg());
        switch (session.getState()) {
            case QUESTION -> send(ctx, questionMsg(true));
            case REVEAL -> send(ctx, revealMsg());
            case FINISHED -> send(ctx, hostEndMsg());
            default -> { }
        }
    }

    public synchronized void hostDisconnected(WsContext ctx) {
        hosts.removeIf(c -> c.sessionId().equals(ctx.sessionId()));
    }

    public synchronized void hostCommand(WsContext ctx, String type, String playerId) {
        try {
            switch (type) {
                case "start" -> {
                    session.start();
                    broadcastQuestion();
                }
                case "reveal" -> {
                    if (session.getState() == GameState.QUESTION) revealLocked();
                    else if (session.getState() != GameState.REVEAL) throw new IllegalStateException("No question is running");
                }
                case "next" -> {
                    cancelTimer();
                    session.next();
                    if (session.getState() == GameState.FINISHED) finishGame();
                    else broadcastQuestion();
                }
                case "end" -> {
                    cancelTimer();
                    session.finish();
                    finishGame();
                }
                case "kick" -> kick(playerId);
                default -> error(ctx, "Unknown command: " + type);
            }
        } catch (IllegalStateException | IllegalArgumentException e) {
            error(ctx, e.getMessage());
        }
    }

    private void kick(String playerId) {
        if (playerId == null || session.findById(playerId).isEmpty()) throw new IllegalArgumentException("Unknown player");
        session.kick(playerId);
        WsContext c = playerSockets.remove(playerId);
        if (c != null) {
            socketToPlayer.remove(c.sessionId());
            send(c, msg("kicked"));
            try { c.closeSession(1000, "Removed by the teacher"); } catch (Exception ignored) { }
        }
        afterRosterChange();
    }

    // ---------- game flow ----------

    private void autoRevealIfReady() {
        if (session.getState() == GameState.QUESTION && (session.isTimeUp() || session.allConnectedAnswered())) {
            revealLocked();
        }
    }

    private void cancelTimer() {
        if (pending != null) {
            pending.cancel(false);
            pending = null;
        }
    }

    private void broadcastQuestion() {
        cancelTimer();
        final int idx = session.getCurrentIndex();
        long remaining = session.remainingMs();
        pending = timer.schedule(() -> timerFired(idx), remaining, TimeUnit.MILLISECONDS);
        ObjectNode q = questionMsg(false);
        toAllPlayers(q);
        toHosts(questionMsg(true));
    }

    private synchronized void timerFired(int idx) {
        try {
            if (session.getState() == GameState.QUESTION && session.getCurrentIndex() == idx) revealLocked();
        } catch (RuntimeException e) {
            System.err.println("Auto-reveal failed: " + e);
        }
    }

    /** Reveals the running question; a no-op unless the session is still in QUESTION (exactly-once guard). */
    private void revealLocked() {
        cancelTimer();
        if (session.getState() != GameState.QUESTION) return;
        session.reveal();
        Map<String, Integer> ranks = rankMap();
        for (Map.Entry<String, WsContext> e : new ArrayList<>(playerSockets.entrySet())) {
            session.findById(e.getKey()).ifPresent(p -> send(e.getValue(), resultMsg(p, ranks)));
        }
        toHosts(revealMsg());
    }

    private void finishGame() {
        if (finalized) return;
        finalized = true;
        cancelTimer();
        if (session.getCurrentIndex() >= 0) {   // nobody played anything for a cancelled lobby: no row
            try {
                savedSessionId = resultDao.saveGame(session);
            } catch (RuntimeException e) {
                System.err.println("Could not save results for game " + session.getPin() + ": " + e);
                for (WsContext h : new ArrayList<>(hosts)) error(h, "Results could not be saved: " + e.getMessage());
            }
        }
        for (Map.Entry<String, WsContext> e : new ArrayList<>(playerSockets.entrySet())) {
            Player p = session.findById(e.getKey()).orElse(null);
            if (p != null) send(e.getValue(), playerEndMsg(p));
        }
        toHosts(hostEndMsg());
        onFinished.accept(session.getPin());
    }

    // ---------- message builders ----------

    private Map<String, Integer> rankMap() {
        Map<String, Integer> ranks = new HashMap<>();
        int r = 1;
        for (Player p : session.leaderboard()) ranks.put(p.getId(), r++);
        return ranks;
    }

    private ObjectNode questionMsg(boolean forHost) {
        Question q = session.getCurrentQuestion();
        ObjectNode n = msg("question");
        n.put("index", session.getCurrentIndex());
        n.put("total", session.getQuiz().getQuestions().size());
        n.set("question", MAPPER.valueToTree(q.toClientView()));
        n.put("remainingMs", session.remainingMs());
        if (forHost) {
            n.put("answered", session.answeredCount());
            n.put("playerCount", session.getPlayers().size());
        }
        return n;
    }

    private ObjectNode progressMsg() {
        ObjectNode n = msg("progress");
        n.put("answered", session.answeredCount());
        n.put("playerCount", session.getPlayers().size());
        return n;
    }

    private ObjectNode resultMsg(Player p, Map<String, Integer> ranks) {
        int idx = session.getCurrentIndex();
        Question q = session.getCurrentQuestion();
        PlayerAnswer a = p.getAnswers().get(idx);
        ObjectNode n = msg("result");
        n.put("correct", a != null && a.correct());
        n.put("points", a == null ? 0 : a.points());
        n.put("totalScore", p.getScore());
        n.put("streak", p.getStreak());
        n.put("rank", ranks.getOrDefault(p.getId(), 0));
        n.put("correctAnswer", q == null ? "" : q.getCorrectAnswerDisplay());
        return n;
    }

    private ObjectNode revealMsg() {
        Question q = session.getCurrentQuestion();
        ObjectNode n = msg("reveal");
        n.put("correctAnswer", q.getCorrectAnswerDisplay());
        ArrayNode labels = n.putArray("labels");
        q.getDistributionLabels().forEach(labels::add);
        ArrayNode counts = n.putArray("counts");
        for (int c : session.distribution()) counts.add(c);
        int correctBucket = q instanceof MultipleChoiceQuestion m ? m.getCorrectIndex() : q.bucketOf(q.getCorrectAnswerDisplay());
        n.put("correctBucket", correctBucket);
        ArrayNode lb = n.putArray("leaderboard");
        int i = 0;
        for (Player p : session.leaderboard()) {
            if (i++ >= 5) break;
            ObjectNode o = lb.addObject();
            o.put("nickname", p.getNickname());
            o.put("score", p.getScore());
            o.put("streak", p.getStreak());
        }
        return n;
    }

    private ObjectNode playerEndMsg(Player p) {
        List<Player> board = session.leaderboard();
        ObjectNode n = msg("end");
        n.put("rank", session.getCurrentIndex() < 0 ? 0 : board.indexOf(p) + 1);
        n.put("score", p.getScore());
        n.put("playerCount", board.size());
        ArrayNode top = n.putArray("top");
        for (int i = 0; i < Math.min(3, board.size()); i++) {
            ObjectNode o = top.addObject();
            o.put("nickname", board.get(i).getNickname());
            o.put("score", board.get(i).getScore());
        }
        return n;
    }

    private ObjectNode hostEndMsg() {
        ObjectNode n = msg("end");
        ArrayNode lb = n.putArray("leaderboard");
        int r = 1;
        for (Player p : session.leaderboard()) {
            ObjectNode o = lb.addObject();
            o.put("rank", r++);
            o.put("nickname", p.getNickname());
            o.put("score", p.getScore());
        }
        n.put("csvUrl", csvUrl());
        return n;
    }

    private ObjectNode hostLobbyMsg() {
        ObjectNode n = msg("lobby");
        n.put("pin", session.getPin());
        n.put("joinUrl", joinUrl);
        ArrayNode arr = n.putArray("players");
        for (Player p : session.getPlayers()) {
            ObjectNode o = arr.addObject();
            o.put("id", p.getId());
            o.put("nickname", p.getNickname());
            o.put("connected", p.isConnected());
        }
        return n;
    }

    private void broadcastHostLobby() { toHosts(hostLobbyMsg()); }
}
