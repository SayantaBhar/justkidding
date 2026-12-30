package com.justkidding.game;

import java.util.List;

/** With hasTruth, players look for the real answer. Without it, they vote for their favourite. */
public record Pack(String id, String name, String description, boolean hasTruth, List<Question> questions) {
    public int minPlayers() {
        return hasTruth ? 2 : 3;
    }
}
