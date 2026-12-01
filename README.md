# Quiz App

A Kahoot-style classroom quiz game written in Java 21 with Javalin and SQLite.

## 1. What it is

The teacher runs the app on their laptop. Students join from their phones on the same Wi-Fi. They open a link or scan a QR code, type a nickname and play. Nobody needs an account, and nothing goes through the internet.

## 2. Requirements

- To build: Java 21 (a JDK, not only a JRE) and Maven 3.9 or newer.
- To only run the finished jar: Java 21 is enough.

Check what you have:

```
java -version
mvn -version
```

Both should report version 21 (Java) and 3.9 or higher (Maven).

## 3. Build and run

```
mvn package
java -jar target/quiz-app.jar
```

The tests run during `mvn package`. To skip them, use `mvn package -DskipTests`.

The server uses port 7070. To change it, use either of these:

```
java -jar target/quiz-app.jar --port 8080
PORT=8080 java -jar target/quiz-app.jar
```

(The `--port` option wins if you give both. On Windows PowerShell, set the variable first: `$env:PORT=8080`.)

When the server starts, it prints:

```
Quiz server running.
  Teacher (this laptop):  http://localhost:7070/host.html
  Students join at:       http://192.168.1.23:7070/
```

The second address is the laptop's Wi-Fi address, so yours will differ. If no network is found, it prints `localhost` instead.

- The teacher opens the first link in a browser on the same laptop.
- Students open the second link, or scan the QR code on the teacher's screen.

## 4. Running a game (teacher view)

1. Open `http://localhost:7070/host.html`.
2. Pick a quiz and press "Start game". Two sample quizzes are included.
3. The lobby shows a 6-digit PIN, a QR code and the join link. Students appear in the list as they join. You can remove a student with the x button next to their name.
4. Press "Start game" when everyone is in. At least one player is needed.
5. Each question is shown on your screen. Students answer on their phones.
6. The answer is revealed automatically when the time is up or when every connected player has answered. Press "Skip timer" to reveal early.
7. The reveal shows the correct answer, a bar chart of the answers and the top 5.
8. Press "Next question". After the last question you get the final podium and the full ranking.
9. Press "Download results (CSV)" to save the results. The game is also saved in the database.

Students who lock their phone or refresh the page can rejoin without losing their score.

## 5. Classroom network tips

- The laptop and all phones must be on the same Wi-Fi.
- The first time you run it, the firewall may ask about Java. Allow it. On Windows, tick "Private networks".
- Many school Wi-Fi networks block devices from talking to each other. If phones cannot open the link, turn on the teacher's phone hotspot, connect the laptop and the students' phones to it, then restart the app so it prints the new address.
- The teacher page and quiz management only work from the laptop itself (localhost). A request from any other device gets a 403 error. So students cannot see the correct answers or change quizzes.

## 6. Creating your own quiz

A quiz is a JSON file with a `title` and a list of `questions`. Each question has a `type`: `MCQ`, `TF` or `FIB`.

```json
{
  "title": "Science Basics",
  "questions": [
    {
      "type": "MCQ",
      "text": "Which part of a plant cell makes food from sunlight?",
      "options": ["Mitochondria", "Chloroplast", "Nucleus", "Ribosome"],
      "correctIndex": 1,
      "points": 1000,
      "timeLimit": 20
    },
    {
      "type": "TF",
      "text": "Water boils at 100 °C at sea level.",
      "answer": true
    },
    {
      "type": "FIB",
      "text": "Plants make food through ________.",
      "answers": ["photosynthesis"],
      "allowTypos": true
    }
  ]
}
```

- `MCQ`: `options` (2 to 6 texts) and `correctIndex` (counting from 0, so 1 means the second option).
- `TF`: `answer` is `true` or `false` (a real boolean, not a string).
- `FIB`: `answers` is a list with at least one accepted answer. `allowTypos` is optional and defaults to `false`.
- `points` is optional (default 1000, allowed 0 to 10000).
- `timeLimit` is optional, in seconds (default 20, allowed 5 to 300).
- A quiz needs a title and at least one question. `points` and `timeLimit` must be whole numbers.

To add the quiz, open the teacher page and press "Import quiz". Choose the `.json` file or paste the text, then press "Upload quiz". If something is wrong, the error message names the question number and the problem.

## 7. How the OOP design works

```mermaid
classDiagram
    class Question {
        <<abstract>>
        -long id
        -String text
        -int points
        -int timeLimitSec
        +getType() QuestionType
        +checkAnswer(String) boolean
        +getCorrectAnswerDisplay() String
        +getDistributionLabels() List
        +bucketOf(String) int
        +toClientView() Map
    }
    class MultipleChoiceQuestion
    class TrueFalseQuestion
    class FillInTheBlankQuestion
    Question <|-- MultipleChoiceQuestion
    Question <|-- TrueFalseQuestion
    Question <|-- FillInTheBlankQuestion
    Quiz "1" o-- "1..*" Question
    GameSession --> Quiz
    GameSession "1" o-- "*" Player
    GameSession ..> Scoring
    QuizDAO ..> Question : builds
```

### Abstraction and inheritance

`Question` is an abstract class in `com.quizapp.model`. It keeps the shared data (`id`, `text`, `points`, `timeLimitSec`) as private fields and validates them in the constructor. It declares the abstract methods every question type must provide. There are three subclasses:

| Class | `checkAnswer` accepts |
|---|---|
| `MultipleChoiceQuestion` | An option index (`"0"` to `"5"`) or a letter (`"A"` to `"F"`), trimmed and case-insensitive. It must be the correct option. |
| `TrueFalseQuestion` | `true`, `t`, `yes`, `y` mean true. `false`, `f`, `no`, `n` mean false. Trimmed and case-insensitive. Anything else is wrong. |
| `FillInTheBlankQuestion` | Text that matches any accepted answer after normalising: trim, lowercase, collapse spaces, drop trailing `.` `!` `?`. If `allowTypos` is on and the accepted answer has 5 or more characters, one wrong, missing or extra letter is also accepted (Levenshtein distance 1). |

For all types, null or blank input is wrong. `checkAnswer` never throws.

### Polymorphism

- `GameSession.submitAnswer` calls `question.checkAnswer(raw)` and `question.getCorrectAnswerDisplay()` without knowing which subclass it has. Adding a new question type does not change this method.
- `bucketOf` and `getDistributionLabels` give the bars of the reveal chart. Multiple choice has one bar per option, true/false has `True` and `False`, and fill-in-the-blank has `Correct` and `Incorrect`.
- `toClientView` builds what is sent to the phones. Every subclass leaves out the correct answer.
- `QuizDAO` is a factory. Questions are stored in one `question` table (single-table inheritance), with a `type` column of `MCQ`, `TF` or `FIB`. When loading, a `switch` on `type` creates the right subclass. MCQ options live in the `choice` table and FIB answers in `accepted_answer`.
- `QuizJson.parse` does the same job for JSON files.

### Encapsulation

- `Question` fields are private and final. The constructors check their arguments and throw `IllegalArgumentException`.
- `Player` keeps `score` and `streak` private. They change only through `recordAnswer(...)`, so they always match the recorded answers. The one other writer is `resetStreak()`, which `GameSession` calls for players who skipped a question. `getAnswers()` returns an unmodifiable map.
- `Quiz.getQuestions()` returns an unmodifiable list.

### Quiz and GameSession are separate

`Quiz` is only the content: a title and questions. It has no state and can be played many times. `GameSession` is one live game. It holds the PIN, the players, the state (`LOBBY`, `QUESTION`, `REVEAL`, `FINISHED`) and the current question index. `GameSession` takes a clock as a `LongSupplier`, so tests can control time. `Scoring` is a small static utility with the point rules. `GameManager` keeps the live sessions by PIN.

## 8. Scoring rules

Taken from `Scoring.pointsFor`:

- A wrong answer scores 0.
- A correct answer scores a speed part plus a streak bonus.
- Speed part: `base points x (1 - 0.5 x fraction)`, rounded. The fraction is the time used divided by the time limit, kept between 0 and 1. An instant answer gets 100% of the base points. An answer at the buzzer gets 50%.
- Streak bonus: `(streak - 1) x 100`, never below 0 and capped at +500. The streak counts correct answers in a row, including this one. The first correct answer gets no bonus, the second gets +100, and so on up to +500 from the sixth in a row.
- A wrong answer or no answer resets the streak to 0.

Example: base 1000, limit 20 s, correct after 10 s, third correct in a row: speed 750 + streak 200 = 950 points.

## 9. Project structure

```
pom.xml
docs/SPEC.md                   design notes
src/main/java/com/quizapp/
  model/    Question + 3 subclasses, QuestionType, Quiz, Player, PlayerAnswer, AnswerResult
  game/     GameSession, GameState, GameManager, Scoring
  db/       Database, QuizDAO, ResultDAO, Seeder, QuizSummary, SessionSummary
  io/       QuizJson (JSON <-> Quiz)
  web/      App (main), ApiRoutes (REST), Sockets, GameHub, GameController, NetworkUtil, QrService
src/main/resources/
  schema.sql                   database tables
  quizzes/                     sample quizzes (science-basics.json, general-trivia.json)
  public/                      web pages: index.html (students), host.html (teacher), css/, js/
src/test/java/com/quizapp/     JUnit tests
```

## 10. Running the tests

```
mvn test
```

The unit tests cover the three question types, `Player`, `Quiz`, `Scoring`, `GameSession` and `GameManager` (with a fake clock), the quiz JSON parser and the DAOs (saving, loading and CSV export). `AppIntegrationTest` starts the real server and plays a full game over WebSockets, including rejoining, kicking and the localhost-only rule.

## 11. Data

The app creates `quiz.db` (a SQLite file) in the folder where you run the jar. Run it from the same folder each time, or it will start a new database.

- On first run, if there are no quizzes, the two sample quizzes are loaded.
- Quizzes you import and finished games are stored in the same file.
- To back up, stop the app and copy `quiz.db`. You may also see `quiz.db-wal` and `quiz.db-shm` files while it runs. They are removed when the app closes cleanly.
- To reset to the sample quizzes, stop the app and delete `quiz.db` (and any `-wal` and `-shm` files next to it).
