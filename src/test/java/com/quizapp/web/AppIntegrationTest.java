package com.quizapp.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.file.Path;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AppIntegrationTest {
    static final ObjectMapper M = new ObjectMapper();
    @TempDir static Path tmp;
    App app;
    int port;
    HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    void up() {
        app = App.start(0, tmp.resolve("t.db").toString());
        port = app.port();
    }

    @AfterAll
    void down() { app.close(); }

    // ---------- helpers ----------
    String base() { return "http://127.0.0.1:" + port; }

    HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base() + path)).build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> send(String method, String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base() + path))
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    static class Client implements WebSocket.Listener {
        final BlockingQueue<JsonNode> in = new LinkedBlockingQueue<>();
        final CountDownLatch closed = new CountDownLatch(1);
        WebSocket ws;
        private final StringBuilder buf = new StringBuilder();

        @Override public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean last) {
            buf.append(d);
            if (last) {
                try { in.add(M.readTree(buf.toString())); } catch (Exception e) { throw new RuntimeException(e); }
                buf.setLength(0);
            }
            w.request(1);
            return null;
        }
        @Override public CompletionStage<?> onClose(WebSocket w, int code, String reason) { closed.countDown(); return null; }
        @Override public void onError(WebSocket w, Throwable t) { closed.countDown(); }
        @Override public void onOpen(WebSocket w) { w.request(1); }

        void send(String json) { ws.sendText(json, true).join(); }

        /** Waits for the next message of the given type, skipping others. */
        JsonNode await(String type) throws Exception {
            long end = System.currentTimeMillis() + 8000;
            while (System.currentTimeMillis() < end) {
                JsonNode n = in.poll(200, TimeUnit.MILLISECONDS);
                if (n != null && type.equals(n.path("type").asText())) return n;
            }
            fail("Timed out waiting for " + type);
            return null;
        }
        JsonNode next() throws Exception {
            JsonNode n = in.poll(8, TimeUnit.SECONDS);
            assertNotNull(n, "no message");
            return n;
        }
    }

    Client connect(String path) throws Exception {
        Client c = new Client();
        c.ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + path), c).get(5, TimeUnit.SECONDS);
        return c;
    }

    JsonNode createGame(long quizId) throws Exception {
        HttpResponse<String> r = send("POST", "/api/games", "{\"quizId\":" + quizId + "}");
        assertEquals(201, r.statusCode(), r.body());
        return M.readTree(r.body());
    }

    long quizId(String body) throws Exception { return M.readTree(body).get("id").asLong(); }

    static final String QUIZ = """
        {"title":"Mini","questions":[
          {"type":"MCQ","text":"Pick B","options":["a","b","c"],"correctIndex":1,"timeLimit":30},
          {"type":"TF","text":"Sky is blue","answer":true,"timeLimit":30}]}""";

    // ---------- REST ----------
    @Test
    void restCrud() throws Exception {
        JsonNode list = M.readTree(get("/api/quizzes").body());
        assertTrue(list.size() >= 2, "seeded quizzes");
        assertTrue(list.get(0).has("questionCount"));

        HttpResponse<String> bad = send("POST", "/api/quizzes", "{not json");
        assertEquals(400, bad.statusCode());
        assertFalse(M.readTree(bad.body()).path("error").asText().isBlank());
        assertEquals(400, send("POST", "/api/quizzes", "{\"title\":\"x\",\"questions\":[]}").statusCode());

        HttpResponse<String> ok = send("POST", "/api/quizzes", QUIZ);
        assertEquals(201, ok.statusCode());
        long id = quizId(ok.body());
        JsonNode full = M.readTree(get("/api/quizzes/" + id).body());
        assertEquals("Mini", full.get("title").asText());
        assertEquals(id, full.get("id").asLong());

        assertEquals(204, send("DELETE", "/api/quizzes/" + id, "").statusCode());
        assertEquals(404, send("DELETE", "/api/quizzes/" + id, "").statusCode());
        assertEquals(404, get("/api/quizzes/" + id).statusCode());
    }

    @Test
    void gamesAndQr() throws Exception {
        long id = quizId(send("POST", "/api/quizzes", QUIZ).body());
        JsonNode g = createGame(id);
        assertEquals(6, g.get("pin").asText().length());
        assertFalse(g.get("hostToken").asText().isBlank());
        assertTrue(g.get("joinUrl").asText().endsWith(":" + port + "/?pin=" + g.get("pin").asText()));

        JsonNode st = M.readTree(get("/api/games/" + g.get("pin").asText()).body());
        assertTrue(st.get("exists").asBoolean());
        assertEquals("LOBBY", st.get("state").asText());
        HttpResponse<String> missing = get("/api/games/000000");
        assertEquals(404, missing.statusCode());
        assertFalse(M.readTree(missing.body()).get("exists").asBoolean());
        assertEquals(409, get("/api/games/" + g.get("pin").asText() + "/results.csv").statusCode());
        assertEquals(404, send("POST", "/api/games", "{\"quizId\":99999}").statusCode());

        HttpResponse<byte[]> qr = http.send(HttpRequest.newBuilder(URI.create(base() + "/api/qr?text=hello")).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, qr.statusCode());
        byte[] b = qr.body();
        assertEquals((byte) 0x89, b[0]);
        assertEquals('P', b[1]);
        assertEquals(400, get("/api/qr").statusCode());
        assertEquals(400, get("/api/qr?text=" + "x".repeat(600)).statusCode());
    }

    @Test
    void rootPageServed() throws Exception {
        assertEquals(200, get("/").statusCode());
    }

    // ---------- WebSocket ----------
    @Test
    void wrongHostTokenAndUnknownPinRefused() throws Exception {
        JsonNode g = createGame(quizId(send("POST", "/api/quizzes", QUIZ).body()));
        Client h = connect("/ws/host/" + g.get("pin").asText() + "?token=nope");
        assertEquals("error", h.next().get("type").asText());
        assertTrue(h.closed.await(5, TimeUnit.SECONDS));

        Client p = connect("/ws/play/999999");
        assertEquals("error", p.next().get("type").asText());
        assertTrue(p.closed.await(5, TimeUnit.SECONDS));
    }

    @Test
    void malformedMessagesDoNotKillSocket() throws Exception {
        JsonNode g = createGame(quizId(send("POST", "/api/quizzes", QUIZ).body()));
        Client p = connect("/ws/play/" + g.get("pin").asText());
        p.send("garbage{");
        assertEquals("error", p.await("error").get("type").asText());
        p.send("[1,2]");
        p.await("error");
        p.send("{\"type\":\"answer\",\"value\":\"0\"}");
        p.await("error");
        p.send("{\"type\":\"join\",\"nickname\":\"Ok\"}");
        p.await("joined");
        p.ws.sendClose(1000, "bye");
    }

    @Test
    void fullGameAndRejoin() throws Exception {
        long id = quizId(send("POST", "/api/quizzes", QUIZ).body());
        JsonNode g = createGame(id);
        String pin = g.get("pin").asText();

        Client host = connect("/ws/host/" + pin + "?token=" + g.get("hostToken").asText());
        JsonNode lobby = host.await("lobby");
        assertEquals(pin, lobby.get("pin").asText());
        assertEquals(0, lobby.get("players").size());

        Client alice = connect("/ws/play/" + pin);
        alice.send("{\"type\":\"join\",\"nickname\":\"Alice\"}");
        JsonNode aj = alice.await("joined");
        assertEquals("Alice", aj.get("nickname").asText());
        Client bob = connect("/ws/play/" + pin);
        bob.send("{\"type\":\"join\",\"nickname\":\"Bob\"}");
        JsonNode bj = bob.await("joined");

        Client dup = connect("/ws/play/" + pin);
        dup.send("{\"type\":\"join\",\"nickname\":\"alice\"}");
        assertTrue(dup.await("error").get("message").asText().toLowerCase().contains("taken"));

        // host lobby shows both connected
        JsonNode l;
        do { l = host.await("lobby"); } while (l.get("players").size() < 2);
        assertTrue(l.get("players").get(0).get("connected").asBoolean());

        host.send("{\"type\":\"start\"}");
        JsonNode q = alice.await("question");
        assertEquals(0, q.get("index").asInt());
        assertEquals(2, q.get("total").asInt());
        assertFalse(q.get("question").has("correctIndex"));
        bob.await("question");
        assertEquals(2, host.await("question").get("playerCount").asInt());

        alice.send("{\"type\":\"answer\",\"value\":\"1\"}");   // correct
        alice.await("locked");
        assertEquals(1, host.await("progress").get("answered").asInt());
        bob.send("{\"type\":\"answer\",\"value\":\"0\"}");     // wrong
        bob.await("locked");

        // auto reveal, exactly once
        JsonNode ar = alice.await("result");
        assertTrue(ar.get("correct").asBoolean());
        assertTrue(ar.get("points").asInt() > 0);
        assertEquals(1, ar.get("rank").asInt());
        JsonNode br = bob.await("result");
        assertFalse(br.get("correct").asBoolean());
        assertEquals(0, br.get("points").asInt());
        assertEquals(2, br.get("rank").asInt());
        assertEquals("B: b", br.get("correctAnswer").asText());
        JsonNode rev = host.await("reveal");
        assertEquals(1, rev.get("counts").get(0).asInt());
        assertEquals(1, rev.get("counts").get(1).asInt());
        assertEquals(1, rev.get("correctBucket").asInt());
        assertEquals("Alice", rev.get("leaderboard").get(0).get("nickname").asText());
        host.send("{\"type\":\"reveal\"}");   // manual reveal after auto: no second broadcast
        Thread.sleep(300);
        assertNull(find(host, "reveal"), "reveal must be broadcast once");
        assertNull(find(alice, "result"));

        // Bob drops and rejoins mid-game (REVEAL state): gets joined + result
        bob.ws.sendClose(1000, "lock").join();
        assertTrue(bob.closed.await(5, TimeUnit.SECONDS));
        JsonNode dl;
        do { dl = host.await("lobby"); } while (dl.get("players").get(1).get("connected").asBoolean());
        Client bob2 = connect("/ws/play/" + pin);
        bob2.send("{\"type\":\"rejoin\",\"token\":\"" + bj.get("token").asText() + "\"}");
        assertEquals(bj.get("playerId").asText(), bob2.await("joined").get("playerId").asText());
        assertEquals(2, bob2.await("result").get("rank").asInt());
        do { dl = host.await("lobby"); } while (!dl.get("players").get(1).get("connected").asBoolean());

        host.send("{\"type\":\"next\"}");
        bob2.await("question");
        alice.await("question");
        JsonNode hq = host.await("question");
        assertEquals(1, hq.get("index").asInt());
        alice.send("{\"type\":\"answer\",\"value\":\"true\"}");
        bob2.send("{\"type\":\"answer\",\"value\":\"true\"}");
        alice.await("result");
        host.await("reveal");
        host.send("{\"type\":\"next\"}");

        JsonNode ae = alice.await("end");
        assertEquals(1, ae.get("rank").asInt());
        assertEquals(2, ae.get("playerCount").asInt());
        assertEquals(2, ae.get("top").size());
        bob2.await("end");
        JsonNode he = host.await("end");
        assertEquals(2, he.get("leaderboard").size());
        assertEquals(1, he.get("leaderboard").get(0).get("rank").asInt());
        assertEquals("/api/games/" + pin + "/results.csv", he.get("csvUrl").asText());

        HttpResponse<String> csv = get(he.get("csvUrl").asText());
        assertEquals(200, csv.statusCode());
        assertTrue(csv.headers().firstValue("Content-Disposition").orElse("").startsWith("attachment"));
        assertTrue(csv.body().contains("Alice"));
        assertTrue(csv.body().contains("Bob"));
        assertEquals(3, csv.body().strip().split("\n").length);
        assertEquals("FINISHED", M.readTree(get("/api/games/" + pin).body()).get("state").asText());

        // host reconnect after the end gets lobby + end
        Client host2 = connect("/ws/host/" + pin + "?token=" + g.get("hostToken").asText());
        host2.await("lobby");
        host2.await("end");
        // player rejoin after the end gets end
        Client late = connect("/ws/play/" + pin);
        late.send("{\"type\":\"rejoin\",\"token\":\"" + aj.get("token").asText() + "\"}");
        late.await("joined");
        late.await("end");
    }

    JsonNode find(Client c, String type) {
        for (JsonNode n : c.in) if (type.equals(n.path("type").asText())) return n;
        return null;
    }

    @Test
    void disconnectOfLastUnansweredTriggersReveal_andKick_andLobbyCancel() throws Exception {
        long id = quizId(send("POST", "/api/quizzes", QUIZ).body());
        JsonNode g = createGame(id);
        String pin = g.get("pin").asText();
        Client host = connect("/ws/host/" + pin + "?token=" + g.get("hostToken").asText());
        host.await("lobby");
        Client a = connect("/ws/play/" + pin);
        a.send("{\"type\":\"join\",\"nickname\":\"A\"}");
        a.await("joined");
        Client b = connect("/ws/play/" + pin);
        b.send("{\"type\":\"join\",\"nickname\":\"B\"}");
        JsonNode bj = b.await("joined");
        Client c = connect("/ws/play/" + pin);
        c.send("{\"type\":\"join\",\"nickname\":\"C\"}");
        JsonNode cj = c.await("joined");

        // kick C
        host.send("{\"type\":\"kick\",\"playerId\":\"" + cj.get("playerId").asText() + "\"}");
        c.await("kicked");
        assertTrue(c.closed.await(5, TimeUnit.SECONDS));

        host.send("{\"type\":\"start\"}");
        a.await("question");
        a.send("{\"type\":\"answer\",\"value\":\"1\"}");
        a.await("locked");
        assertNull(find(a, "result"));
        b.ws.sendClose(1000, "gone").join();   // B never answers and leaves -> everyone connected answered
        JsonNode r = a.await("result");
        assertTrue(r.get("correct").asBoolean());
        host.await("reveal");

        // end mid-game saves results
        host.send("{\"type\":\"end\"}");
        a.await("end");
        host.await("end");

        // lobby cancel: no results saved
        JsonNode g2 = createGame(id);
        String pin2 = g2.get("pin").asText();
        Client h2 = connect("/ws/host/" + pin2 + "?token=" + g2.get("hostToken").asText());
        h2.await("lobby");
        Client p2 = connect("/ws/play/" + pin2);
        p2.send("{\"type\":\"join\",\"nickname\":\"Z\"}");
        p2.await("joined");
        h2.send("{\"type\":\"end\"}");
        JsonNode pe = p2.await("end");
        assertEquals(0, pe.get("rank").asInt());
        h2.await("end");
        assertEquals(404, get("/api/games/" + pin2 + "/results.csv").statusCode());
        assertEquals("FINISHED", M.readTree(get("/api/games/" + pin2).body()).get("state").asText());
    }

    @Test
    void timerAutoRevealsWhenTimeIsUp() throws Exception {
        String quiz = "{\"title\":\"Fast\",\"questions\":[{\"type\":\"TF\",\"text\":\"t\",\"answer\":true,\"timeLimit\":5}]}";
        JsonNode g = createGame(quizId(send("POST", "/api/quizzes", quiz).body()));
        String pin = g.get("pin").asText();
        Client host = connect("/ws/host/" + pin + "?token=" + g.get("hostToken").asText());
        Client a = connect("/ws/play/" + pin);
        a.send("{\"type\":\"join\",\"nickname\":\"A\"}");
        Client b = connect("/ws/play/" + pin);
        b.send("{\"type\":\"join\",\"nickname\":\"B\"}");
        b.await("joined");
        a.await("joined");
        host.send("{\"type\":\"start\"}");
        a.await("question");
        a.send("{\"type\":\"answer\",\"value\":\"true\"}");
        // B stays silent; timer (5 s) must reveal
        long t0 = System.currentTimeMillis();
        JsonNode r = b.await("result");
        assertFalse(r.get("correct").asBoolean());
        assertEquals(0, r.get("points").asInt());
        assertTrue(System.currentTimeMillis() - t0 > 2000);
    }
}
