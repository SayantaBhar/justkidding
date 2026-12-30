package com.justkidding.game;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/** What the computer player is called and what it writes. A room can have one. */
final class Bots {
    static final List<String> NAMES = List.of("Robo Rita", "Sir Beeps", "Captain Chip", "Toaster Tom", "Disco Droid");

    /** For questions without their own fakes. */
    private static final List<String> ANYTHING = List.of(
        "A very small horse", "Cheese", "Somebody's grandmother", "Nothing at all", "A haunted trumpet",
        "Seventeen ducks", "An angry goose", "Soup");

    private Bots() {}

    static String answer(Question question, Collection<String> taken, RandomGenerator random) {
        List<String> all = question.fakes().isEmpty() ? ANYTHING : question.fakes();
        Set<String> takenKeys = taken.stream().map(Answers::key).collect(Collectors.toSet());
        List<String> free = all.stream().filter(each -> !takenKeys.contains(Answers.key(each))).toList();
        List<String> choice = free.isEmpty() ? all : free;
        return Answers.tidy(choice.get(random.nextInt(choice.size())));
    }
}
