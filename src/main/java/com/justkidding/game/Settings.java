package com.justkidding.game;

import java.util.List;

/** writingSeconds is 0 when playing without a timer. */
public record Settings(String packId, int rounds, int writingSeconds) {
    static final List<Integer> ROUNDS = List.of(3, 5, 10);
    static final List<Integer> WRITING_SECONDS = List.of(0, 45, 90);
    private static final int VOTING_SECONDS = 45;

    public Settings {
        if (!ROUNDS.contains(rounds) || !WRITING_SECONDS.contains(writingSeconds)) {
            throw new GameException("Those settings are not possible.");
        }
    }

    int votingSeconds() {
        return writingSeconds == 0 ? 0 : VOTING_SECONDS;
    }
}
