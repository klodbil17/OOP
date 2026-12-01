package com.quizapp.web;

import com.fasterxml.jackson.databind.JsonNode;
import io.javalin.Javalin;
import io.javalin.websocket.WsContext;

import java.net.InetSocketAddress;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** WebSocket endpoints: /ws/play/{pin} and /ws/host/{pin}. Every handler is wrapped so nothing can kill the socket. */
final class Sockets {
    private Sockets() {}

    static void register(Javalin app, GameHub hub) {
        app.ws("/ws/play/{pin}", ws -> {
            ws.onConnect(ctx -> {
                try {
                    if (hub.get(ctx.pathParam("pin")).isEmpty()) rejectUnknown(ctx);
                } catch (Exception e) { GameController.error(ctx, "Server error"); }
            });
            ws.onMessage(ctx -> {
                try {
                    GameController c = hub.get(ctx.pathParam("pin")).orElse(null);
                    if (c == null) { rejectUnknown(ctx); return; }
                    JsonNode m = parse(ctx.message());
                    switch (m.path("type").asText("")) {
                        case "join" -> c.playerJoin(ctx, m.path("nickname").asText(""));
                        case "rejoin" -> c.playerRejoin(ctx, m.path("token").asText(""));
                        case "answer" -> c.playerAnswer(ctx, m.path("value").asText(""));
                        default -> GameController.error(ctx, "Unknown message type");
                    }
                } catch (Exception e) {
                    GameController.error(ctx, e instanceof IllegalArgumentException ? e.getMessage() : "Bad message");
                }
            });
            ws.onClose(ctx -> {
                try { hub.get(ctx.pathParam("pin")).ifPresent(c -> c.playerDisconnected(ctx)); }
                catch (Exception ignored) { }
            });
            ws.onError(ctx -> { });
        });

        app.ws("/ws/host/{pin}", ws -> {
            ws.onConnect(ctx -> {
                try {
                    GameController c = hub.get(ctx.pathParam("pin")).orElse(null);
                    if (c == null) { rejectUnknown(ctx); return; }
                    if (!isTeacher(ctx)) { refuse(ctx, "Only the teacher's computer can host"); return; }
                    String token = ctx.queryParam("token");
                    if (token == null || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                            c.session().getHostToken().getBytes(StandardCharsets.UTF_8))) {
                        refuse(ctx, "Invalid host token");
                        return;
                    }
                    ctx.attribute("host", true);
                    c.hostConnected(ctx);
                } catch (Exception e) { GameController.error(ctx, "Server error"); }
            });
            ws.onMessage(ctx -> {
                try {
                    if (!Boolean.TRUE.equals(ctx.attribute("host"))) { refuse(ctx, "Not authorised"); return; }
                    GameController c = hub.get(ctx.pathParam("pin")).orElse(null);
                    if (c == null) { rejectUnknown(ctx); return; }
                    JsonNode m = parse(ctx.message());
                    c.hostCommand(ctx, m.path("type").asText(""), m.path("playerId").asText(null));
                } catch (Exception e) {
                    GameController.error(ctx, e instanceof IllegalArgumentException ? e.getMessage() : "Bad message");
                }
            });
            ws.onClose(ctx -> {
                try { hub.get(ctx.pathParam("pin")).ifPresent(c -> c.hostDisconnected(ctx)); }
                catch (Exception ignored) { }
            });
            ws.onError(ctx -> { });
        });
    }

    private static JsonNode parse(String text) {
        try {
            JsonNode n = GameController.MAPPER.readTree(text);
            if (n == null || !n.isObject()) throw new IllegalArgumentException("Message must be a JSON object");
            return n;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("Malformed JSON message");
        }
    }

    private static boolean isTeacher(WsContext ctx) {
        return ctx.session.getRemoteAddress() instanceof InetSocketAddress a && NetworkUtil.isTeacher(a.getAddress());
    }

    private static void rejectUnknown(WsContext ctx) { refuse(ctx, "Unknown game PIN"); }

    private static void refuse(WsContext ctx, String message) {
        GameController.error(ctx, message);
        try { ctx.closeSession(1008, message); } catch (Exception ignored) { }
    }
}
