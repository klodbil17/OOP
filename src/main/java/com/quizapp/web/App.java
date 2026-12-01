package com.quizapp.web;

import com.quizapp.db.Database;
import com.quizapp.db.QuizDAO;
import com.quizapp.db.ResultDAO;
import com.quizapp.db.Seeder;
import io.javalin.Javalin;
import io.javalin.http.staticfiles.Location;

import java.time.Duration;

/** Entry point: wires database, REST routes, WebSockets and static files. */
public class App implements AutoCloseable {
    private final Javalin javalin;
    private final Database db;
    private final GameHub hub;

    private App(Javalin javalin, Database db, GameHub hub) {
        this.javalin = javalin;
        this.db = db;
        this.hub = hub;
    }

    public int port() { return javalin.port(); }
    public String lanIp() { return hub.lanIp(); }

    /** Starts the server; port 0 picks a free port. */
    public static App start(int port, String dbPath) {
        Database db = new Database(dbPath);
        try {
            QuizDAO quizDao = new QuizDAO(db);
            Seeder.seedIfEmpty(quizDao);
            GameHub hub = new GameHub(quizDao, new ResultDAO(db), NetworkUtil.findLanIp(), port);
            Javalin app = Javalin.create(cfg -> {
                cfg.staticFiles.add("/public", Location.CLASSPATH);
                cfg.showJavalinBanner = false;
                // generous idle timeout so phones waiting on a slow question do not get dropped
                cfg.jetty.modifyWebSocketServletFactory(f -> f.setIdleTimeout(Duration.ofMinutes(30)));
            });
            ApiRoutes.register(app, hub);
            Sockets.register(app, hub);
            app.start("0.0.0.0", port);
            hub.setPort(app.port());
            return new App(app, db, hub);
        } catch (RuntimeException e) {
            db.close();
            throw e;
        }
    }

    @Override
    public void close() {
        try { javalin.stop(); } finally {
            hub.shutdown();
            db.close();
        }
    }

    static int resolvePort(String[] args, String envPort) {
        for (int i = 0; i < args.length - 1; i++) {
            if (args[i].equals("--port")) return Integer.parseInt(args[i + 1]);
        }
        if (envPort != null && !envPort.isBlank()) return Integer.parseInt(envPort.trim());
        return 7070;
    }

    public static void main(String[] args) {
        int port;
        try {
            port = resolvePort(args, System.getenv("PORT"));
        } catch (NumberFormatException e) {
            System.err.println("Invalid port. Usage: java -jar quiz-app.jar [--port N]");
            System.exit(2);
            return;
        }
        App app = start(port, "quiz.db");
        Runtime.getRuntime().addShutdownHook(new Thread(app::close));
        int p = app.port();
        System.out.println("Quiz server running.");
        System.out.println("  Teacher (this laptop):  http://localhost:" + p + "/host.html");
        System.out.println("  Students join at:       http://" + app.lanIp() + ":" + p + "/");
    }
}
