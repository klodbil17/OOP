package com.quizapp.db;

import com.quizapp.io.QuizJson;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Loads the bundled example quizzes the first time the app runs. */
public final class Seeder {
    private static final List<String> FILES = List.of("science-basics.json", "general-trivia.json");

    private Seeder() { }

    public static void seedIfEmpty(QuizDAO dao) {
        if (dao.count() > 0) return;
        for (String file : FILES) {
            try (InputStream in = Seeder.class.getResourceAsStream("/quizzes/" + file)) {
                if (in == null) throw new IllegalStateException("Missing seed file " + file);
                dao.save(QuizJson.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
            } catch (IOException e) {
                throw new IllegalStateException("Could not read seed file " + file, e);
            }
        }
    }
}
