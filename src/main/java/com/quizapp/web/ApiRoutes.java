package com.quizapp.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.quizapp.db.QuizSummary;
import com.quizapp.io.QuizJson;
import com.quizapp.model.Quiz;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.util.Optional;

/** REST endpoints (see SPEC section 4). */
final class ApiRoutes {
    private ApiRoutes() {}

    /** Thrown to produce a {"error": message} JSON response with the given status. */
    static final class ApiException extends RuntimeException {
        final int status;
        ApiException(int status, String message) { super(message); this.status = status; }
    }

    private static void teacherOnly(Context ctx) {
        // The socket's own remote address; X-Forwarded-For is deliberately ignored.
        if (!NetworkUtil.isTeacher(ctx.req().getRemoteAddr())) {
            throw new ApiException(403, "Only the teacher's computer can do this");
        }
    }

    private static long idParam(Context ctx, String name) {
        try { return Long.parseLong(ctx.pathParam(name)); }
        catch (NumberFormatException e) { throw new ApiException(404, "Not found"); }
    }

    static void register(Javalin app, GameHub hub) {
        app.exception(ApiException.class, (e, ctx) -> {
            ObjectNode n = GameController.MAPPER.createObjectNode();
            n.put("error", e.getMessage());
            ctx.status(e.status).contentType("application/json").result(n.toString());
        });
        app.exception(Exception.class, (e, ctx) -> {
            ObjectNode n = GameController.MAPPER.createObjectNode();
            n.put("error", "Server error: " + e.getMessage());
            ctx.status(500).contentType("application/json").result(n.toString());
        });

        app.get("/api/quizzes", ctx -> {
            teacherOnly(ctx);
            ArrayNode arr = GameController.MAPPER.createArrayNode();
            for (QuizSummary s : hub.quizDao().listAll()) {
                ObjectNode o = arr.addObject();
                o.put("id", s.id());
                o.put("title", s.title());
                o.put("questionCount", s.questionCount());
            }
            ctx.contentType("application/json").result(arr.toString());
        });

        app.get("/api/quizzes/{id}", ctx -> {
            teacherOnly(ctx);
            Quiz q = hub.quizDao().findById(idParam(ctx, "id")).orElseThrow(() -> new ApiException(404, "Quiz not found"));
            ctx.contentType("application/json").result(QuizJson.toJson(q));
        });

        app.post("/api/quizzes", ctx -> {
            teacherOnly(ctx);
            Quiz parsed;
            try {
                parsed = QuizJson.parse(ctx.body());
            } catch (IllegalArgumentException e) {
                throw new ApiException(400, e.getMessage());
            }
            long id = hub.quizDao().save(parsed);
            ctx.status(201).contentType("application/json").result("{\"id\":" + id + "}");
        });

        app.delete("/api/quizzes/{id}", ctx -> {
            teacherOnly(ctx);
            if (!hub.quizDao().delete(idParam(ctx, "id"))) throw new ApiException(404, "Quiz not found");
            ctx.status(204);
        });

        app.post("/api/games", ctx -> {
            teacherOnly(ctx);
            JsonNode body;
            try { body = GameController.MAPPER.readTree(ctx.body()); }
            catch (Exception e) { throw new ApiException(400, "Body must be JSON like {\"quizId\": 1}"); }
            if (body == null || !body.path("quizId").canConvertToLong() || !body.path("quizId").isNumber()) {
                throw new ApiException(400, "quizId is required");
            }
            Quiz quiz = hub.quizDao().findById(body.get("quizId").asLong())
                    .orElseThrow(() -> new ApiException(404, "Quiz not found"));
            GameController c = hub.create(quiz);
            ObjectNode o = GameController.MAPPER.createObjectNode();
            o.put("pin", c.session().getPin());
            o.put("hostToken", c.session().getHostToken());
            o.put("joinUrl", "http://" + hub.lanIp() + ":" + hub.port() + "/?pin=" + c.session().getPin());
            ctx.status(201).contentType("application/json").result(o.toString());
        });

        app.get("/api/games/{pin}/results.csv", ctx -> {
            teacherOnly(ctx);
            GameController c = hub.get(ctx.pathParam("pin")).orElseThrow(() -> new ApiException(404, "Game not found"));
            if (c.session().getState() != com.quizapp.game.GameState.FINISHED) {
                throw new ApiException(409, "Results are available after the game has finished");
            }
            Long id = c.savedSessionId();
            if (id == null) throw new ApiException(404, "No results were saved for this game");
            ctx.contentType("text/csv; charset=utf-8");
            ctx.header("Content-Disposition", "attachment; filename=\"quiz-results-" + c.session().getPin() + ".csv\"");
            ctx.result("﻿" + hub.resultDao().exportCsv(id));
        });

        app.get("/api/games/{pin}", ctx -> {
            Optional<GameController> c = hub.get(ctx.pathParam("pin"));
            ctx.contentType("application/json");
            if (c.isEmpty()) {
                ctx.status(404).result("{\"exists\":false}");
            } else {
                ObjectNode o = GameController.MAPPER.createObjectNode();
                o.put("exists", true);
                o.put("state", c.get().session().getState().name());
                ctx.result(o.toString());
            }
        });

        app.get("/api/qr", ctx -> {
            String text = ctx.queryParam("text");
            if (text == null || text.isBlank() || text.length() > QrService.MAX_TEXT) {
                throw new ApiException(400, "text is required (max " + QrService.MAX_TEXT + " characters)");
            }
            ctx.header("Cache-Control", "public, max-age=3600");
            ctx.contentType("image/png").result(QrService.png(text));
        });
    }

}
