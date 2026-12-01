# Quiz & Trivia App — Build Spec

A Kahoot-style quiz app for classrooms, run locally on the teacher's laptop.
Students join from a phone browser using only a link (or QR code) on the same Wi-Fi.

- Java 21, Maven, single runnable jar: `java -jar quiz-app.jar` (port 7070 default, `--port N` or env `PORT` overrides).
- Web server: **Javalin 6.3.0** (REST + WebSockets). JSON: **Jackson 2.17.2**. DB: **sqlite-jdbc 3.46.1.0**.
  Logging: slf4j-simple 2.0.13. QR codes: **com.google.zxing:core 3.5.3** (server-side PNG; the app must work with no internet).
  Tests: JUnit Jupiter 5.10.3. Packaging: maven-shade-plugin 3.6.0, main class `com.quizapp.web.App`, final jar name `quiz-app.jar`.
- Base package: `com.quizapp`.
- Plain JDBC with `PreparedStatement` only. No JPA/Hibernate, no Spring.

## 1. Domain model — `com.quizapp.model`

### `QuestionType` enum
`MCQ`, `TF`, `FIB`

### `Question` (abstract) — the polymorphism centrepiece
```java
public abstract class Question {
    protected Question(long id, String text, int points, int timeLimitSec)
    public long getId(); public String getText(); public int getPoints(); public int getTimeLimitSec();
    public abstract QuestionType getType();
    public abstract boolean checkAnswer(String rawAnswer);     // null/blank -> false, never throws
    public abstract String getCorrectAnswerDisplay();          // human-readable correct answer
    public abstract List<String> getDistributionLabels();      // bar labels for the reveal chart
    public abstract int bucketOf(String rawAnswer);            // which bar this answer counts toward, -1 if none
    public abstract Map<String, Object> toClientView();        // what browsers may see: NEVER the correct answer
}
```
Validation of constructor args: text non-blank, points 0..10000, timeLimitSec 5..300 → `IllegalArgumentException`.

`toClientView()` always contains `"type"` (enum name), `"text"`, `"timeLimit"`, `"points"`; MCQ also `"options"`.

| Subclass | Fields | `checkAnswer` accepts | buckets / labels |
|---|---|---|---|
| `MultipleChoiceQuestion` | `List<String> options` (2–6), `int correctIndex` | index string `"0".."n-1"` **or** letter `"A".."F"` (case-insensitive, trimmed) | bucket = chosen index; labels = options |
| `TrueFalseQuestion` | `boolean correct` | `true/false/t/f/yes/no/y/n` (case-insensitive, trimmed) | `["True","False"]`, true→0, false→1, unrecognised→-1 |
| `FillInTheBlankQuestion` | `List<String> acceptedAnswers` (≥1), `boolean allowTypos` | normalized match against any accepted answer. normalize = trim, lowercase, collapse internal whitespace to one space, strip trailing `.!?`. If `allowTypos` and normalized target length ≥ 5, Levenshtein distance ≤ 1 also counts | `["Correct","Incorrect"]`, correct→0, else→1 (blank→-1) |

### `Quiz`
The quiz *definition* (content), not a live game.
`Quiz(long id, String title, List<Question> questions)` — getters; `id` 0 = not yet saved. Title non-blank, ≥1 question. `getQuestions()` returns an unmodifiable list.

### `Player`
```java
public class Player {
    Player(String nickname)                 // generates id (UUID) and a separate secret rejoin token (UUID)
    String getId(); String getToken(); String getNickname();
    int getScore(); int getStreak(); boolean isConnected(); void setConnected(boolean);
    boolean hasAnswered(int questionIndex);
    void recordAnswer(int questionIndex, String given, boolean correct, int points, long elapsedMs);
    Map<Integer, PlayerAnswer> getAnswers();   // unmodifiable
}
```
`PlayerAnswer` is a record: `(String given, boolean correct, int points, long elapsedMs)`.
`recordAnswer` updates score, and streak (+1 on correct, reset to 0 on wrong).

### `AnswerResult` record
`(boolean correct, int pointsEarned, int totalScore, int streak, String correctAnswerDisplay)`

## 2. Live game — `com.quizapp.game`

### `Scoring` (static utility)
```java
static int pointsFor(boolean correct, int basePoints, long elapsedMs, int timeLimitSec, int streakAfter)
```
- wrong → 0
- speed part = `round(basePoints * (1 - 0.5 * clamp(elapsedMs / (timeLimitSec*1000.0), 0, 1)))` (instant = 100 %, at the buzzer = 50 %)
- streak bonus = `min(max(streakAfter - 1, 0), 5) * 100` (2nd correct in a row +100 … capped at +500)

### `GameState` enum
`LOBBY`, `QUESTION`, `REVEAL`, `FINISHED`

### `GameSession` — all public methods `synchronized`
```java
GameSession(String pin, Quiz quiz, LongSupplier clockMs)   // clock injected for tests; prod uses System::currentTimeMillis
String getPin(); Quiz getQuiz(); GameState getState(); int getCurrentIndex(); /* -1 in lobby */
String getHostToken();                                       // random UUID, required for host websocket
Question getCurrentQuestion();                               // null unless QUESTION/REVEAL
Player addPlayer(String nickname)     // trims; 1..20 chars; unique case-insensitive; rejects when FINISHED; max 200 players. IllegalArgumentException with a user-friendly message on violation
Optional<Player> findByToken(String token);
Optional<Player> findById(String id);
void kick(String playerId);
List<Player> getPlayers();            // join order
void start();                         // LOBBY -> QUESTION index 0 (IllegalStateException otherwise, or if no players)
void reveal();                        // QUESTION -> REVEAL (no-op if already REVEAL)
void next();                          // REVEAL -> QUESTION index+1, or FINISHED after the last question
void finish();                        // any -> FINISHED
AnswerResult submitAnswer(String playerId, String raw)  // IllegalStateException if not QUESTION, time is up, already answered, or unknown player
long remainingMs();                   // 0 when not in QUESTION
boolean isTimeUp();
int answeredCount();                  // answers to current question
boolean allConnectedAnswered();       // true when every connected player has answered (and at least one player connected)
int[] distribution();                 // counts per label of current question (via Question.bucketOf)
List<Player> leaderboard();           // score desc, ties by earliest join
```
Elapsed time per answer = now − question start. Answers at or after the time limit are rejected.

### `GameManager`
Holds live sessions: `GameSession create(Quiz quiz)` (unique random 6-digit PIN, not starting with 0), `Optional<GameSession> get(String pin)`, `void remove(String pin)`.

## 3. Persistence — `com.quizapp.db`

`Database(String path)`: opens `jdbc:sqlite:<path>`, runs `PRAGMA foreign_keys=ON; PRAGMA journal_mode=WAL;`, executes `src/main/resources/schema.sql` (all `CREATE TABLE IF NOT EXISTS`). Exposes `Connection getConnection()`; one shared connection, DAO methods synchronized on it.

Schema (single-table inheritance for questions):
```sql
quiz(id INTEGER PK AUTOINCREMENT, title TEXT NOT NULL, created_at TEXT DEFAULT CURRENT_TIMESTAMP)
question(id PK, quiz_id FK→quiz ON DELETE CASCADE, position INT, type TEXT CHECK(type IN('MCQ','TF','FIB')),
         text TEXT, points INT, time_limit INT, correct_answer TEXT, allow_typos INT DEFAULT 0)
choice(id PK, question_id FK ON DELETE CASCADE, position INT, text TEXT)          -- MCQ options
accepted_answer(id PK, question_id FK ON DELETE CASCADE, answer TEXT)              -- FIB answers (all of them)
game_session(id PK, quiz_id FK→quiz ON DELETE SET NULL, quiz_title TEXT, pin TEXT, played_at TEXT DEFAULT CURRENT_TIMESTAMP)
player_result(id PK, session_id FK ON DELETE CASCADE, nickname TEXT, final_score INT, rank INT)
player_answer(id PK, result_id FK ON DELETE CASCADE, question_position INT, question_text TEXT,
              given_answer TEXT, is_correct INT, points INT)
```
`correct_answer`: MCQ = index as text, TF = `"true"`/`"false"`, FIB = first accepted answer.

- `QuizDAO`: `long save(Quiz)` (transaction; returns new id), `Optional<Quiz> findById(long)` (factory `switch` on `type` builds the right subclass), `List<QuizSummary> listAll()`, `boolean delete(long)`, `int count()`. `QuizSummary` record `(long id, String title, int questionCount)`.
- `ResultDAO`: `long saveGame(GameSession)` (transaction), `String exportCsv(long sessionId)`, `List<SessionSummary> listSessions()`. CSV columns: `rank,nickname,score,correct,q1,q2,…` where qN is `"✓ answer"`/`"✗ answer"`/empty; properly quote fields containing commas, quotes or newlines.

### Quiz JSON format — `com.quizapp.io.QuizJson`
`static Quiz parse(String json)` / `static String toJson(Quiz)`; invalid input → `IllegalArgumentException` with a clear message (which question, what's wrong).
```json
{ "title": "Science Basics",
  "questions": [
    { "type": "MCQ", "text": "Which part of a plant cell makes food from sunlight?",
      "options": ["Mitochondria","Chloroplast","Nucleus","Ribosome"], "correctIndex": 1,
      "points": 1000, "timeLimit": 20 },
    { "type": "TF",  "text": "Water boils at 100 °C at sea level.", "answer": true },
    { "type": "FIB", "text": "Plants make food through ________.", "answers": ["photosynthesis"], "allowTypos": true }
  ] }
```
`points` default 1000, `timeLimit` default 20.

Seed: on startup, if `QuizDAO.count()==0`, load every `src/main/resources/quizzes/*.json` (ship `science-basics.json` with 8–10 mixed questions and `general-trivia.json`).

## 4. Web server — `com.quizapp.web`

`App.main`: db file `quiz.db` in the working directory; static files from classpath `/public`; prints on startup:
```
Quiz server running.
  Teacher (this laptop):  http://localhost:7070/host.html
  Students join at:       http://<LAN-IP>:7070/
```
LAN IP: first site-local IPv4 of an up, non-loopback, non-virtual interface; fallback `localhost`.

**Security rule:** quiz management and host actions are **teacher-only = request from loopback** (`127.0.0.1` / `::1`). Students reach the server via the LAN IP, so they can never fetch answers. Non-loopback → 403 JSON `{error}`.

REST (all JSON; errors as `{ "error": "message" }` with 4xx):
| Method & path | Who | Result |
|---|---|---|
| `GET /api/quizzes` | teacher | `[{id,title,questionCount}]` |
| `GET /api/quizzes/{id}` | teacher | full quiz JSON (QuizJson format + id) |
| `POST /api/quizzes` | teacher | body = quiz JSON → `{id}`; 400 on invalid |
| `DELETE /api/quizzes/{id}` | teacher | 204 / 404 |
| `POST /api/games` | teacher | `{quizId}` → `{pin, hostToken, joinUrl}` where `joinUrl = http://<LAN-IP>:<port>/?pin=<pin>` |
| `GET /api/games/{pin}/results.csv` | teacher | CSV download (`Content-Disposition: attachment`), only after FINISHED |
| `GET /api/games/{pin}` | anyone | `{exists:true, state}` or 404 `{exists:false}` |
| `GET /api/qr?text=...` | anyone | PNG QR code (zxing), max 512 chars |

### WebSockets
All messages are JSON objects with a `type` field. Malformed messages → `{type:"error", message}` (never crash the socket).

**Player socket** `/ws/play/{pin}`

Client → server:
- `{type:"join", nickname}` → `{type:"joined", playerId, token, nickname}` or `{type:"error", message}`
- `{type:"rejoin", token}` → `{type:"joined", ...}` then current state message (reconnect after phone lock/refresh)
- `{type:"answer", value}` → `{type:"locked"}` (no correctness yet). value: MCQ index `"0".."n-1"`, TF `"true"/"false"`, FIB the typed text.

Server → client:
- `{type:"lobby", playerCount}`
- `{type:"question", index, total, question:<toClientView>, remainingMs}`
- `{type:"result", correct, points, totalScore, streak, rank, correctAnswer}` (sent to each player at reveal; a player who did not answer gets `correct:false, points:0`)
- `{type:"end", rank, score, playerCount, top:[{nickname,score}] (top 3)}`
- `{type:"kicked"}` then close
- `{type:"error", message}`

**Host socket** `/ws/host/{pin}?token=<hostToken>` (loopback only, token must match, else close with error)

Client → server: `{type:"start"}`, `{type:"reveal"}` (skip the rest of the timer), `{type:"next"}`, `{type:"kick", playerId}`, `{type:"end"}`

Server → client:
- `{type:"lobby", pin, joinUrl, players:[{id,nickname,connected}]}` (sent on connect and on every join/leave/kick)
- `{type:"question", index, total, question:<toClientView>, remainingMs, answered, playerCount}`
- `{type:"progress", answered, playerCount}` (on each answer)
- `{type:"reveal", correctAnswer, labels:[...], counts:[...], correctBucket, leaderboard:[{nickname,score,streak}] (top 5)}`
- `{type:"end", leaderboard:[{rank,nickname,score}] (all), csvUrl}`

Flow: when the timer expires **or** every connected player has answered, the server reveals automatically (use a `ScheduledExecutorService`; cancel the pending timer on manual reveal/next). On FINISHED the server saves results through `ResultDAO.saveGame` exactly once.

## 5. Front end — `src/main/resources/public` (vanilla HTML/CSS/JS, no build step, no CDN JS)

Pages: `index.html` (student join + play, one page with views), `host.html` (teacher), `css/app.css`, `js/play.js`, `js/host.js`.

### Visual direction: "Game Show" layout with the Chalkboard palette
Layout of the Game Show option: dark stage, a light question card with a dotted "marquee" outline that blinks gently, a big round gold timer, chunky 2×2 answer tiles each with a letter badge, PIN strip with QR on the lobby/question screen.

Colours (CSS custom properties in `:root`):
```
--board-1: #2d4739;  --board-2: #213429;  --board-3: #1a2a21;   /* stage gradient (radial) */
--chalk:   #ece9df;                                              /* main text on the board, question card fill */
--ink:     #1a2a21;                                              /* text on chalk card and on tiles */
--yellow:  #f2d46b;  /* marquee dots, timer, PIN, highlights; tile A */
--pink:    #ef9aa8;  /* tile B */
--blue:    #8ec5e6;  /* tile C */
--green:   #a8d99a;  /* tile D, correct */
--wood:    #7a4f2e;  /* projector frame / footer accents */
--wrong:   #e8796b;  /* incorrect feedback */
```
Tiles are pastel, so tile text uses `--ink`. True = green tile, False = pink tile. Every tile always shows its letter (A–D / T–F) so colour is never the only cue.
Fonts: `"Bungee"` for numbers, timer, PIN, letters, scores; `"Rubik"` 500/700 for text. Load from Google Fonts with system fallbacks (`system-ui, sans-serif`) so the app still looks fine offline.
Respect `prefers-reduced-motion`. Buttons ≥ 48 px tall on phones; host screen readable from the back of a classroom (question ≥ 3vw).
