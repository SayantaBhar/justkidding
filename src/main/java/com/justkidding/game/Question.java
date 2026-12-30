package com.justkidding.game;

import java.util.List;

/**
 * The answer is null in packs about the players, where nothing is true. The fakes are what bots
 * write, and can be left out.
 */
public record Question(String text, String answer, List<String> fakes) {
    public static final String PLAYER = "{player}";

    public Question {
        fakes = fakes == null ? List.of() : List.copyOf(fakes);
    }
}
