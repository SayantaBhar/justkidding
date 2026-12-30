package com.justkidding.game;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The question packs in the configured file, or the sample questions if there is none. */
@Component
public class QuestionBank {
    private final List<Pack> packs;

    public QuestionBank(JsonMapper mapper, @Value("${justkidding.questions-file:}") String file) throws IOException {
        Resource source = file.isBlank() ? new ClassPathResource("sample-questions.json") : new FileSystemResource(file);
        try (InputStream in = source.getInputStream()) {
            packs = List.copyOf(mapper.readValue(in, new TypeReference<List<Pack>>() {}));
        }
        packs.forEach(QuestionBank::check);
    }

    public List<Pack> packs() {
        return packs;
    }

    static void check(Pack pack) {
        int longestGame = Settings.ROUNDS.getLast();
        Set<String> texts = new HashSet<>();
        for (Question question : pack.questions()) {
            if (pack.hasTruth() == (question.answer() == null)) {
                throw new IllegalStateException("Only packs with hasTruth need answers: " + question.text());
            }
            if (question.answer() != null && question.answer().length() > Answers.MAX_LENGTH) {
                throw new IllegalStateException("Too long for a player to imitate: " + question.answer());
            }
            for (String fake : question.fakes()) {
                boolean real = question.answer() != null && Answers.key(fake).equals(Answers.key(question.answer()));
                if (real || fake.isBlank() || fake.length() > Answers.MAX_LENGTH) {
                    throw new IllegalStateException("A bot can't write this: " + fake);
                }
            }
            if (!texts.add(question.text())) throw new IllegalStateException("Duplicate: " + question.text());
        }
        if (texts.size() < longestGame) {
            throw new IllegalStateException(pack.id() + " needs at least " + longestGame + " questions");
        }
    }
}
