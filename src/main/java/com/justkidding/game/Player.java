package com.justkidding.game;

/** A seat in a room. Only {@link Room} changes it. */
public final class Player {
    final int id;
    final String name;
    final boolean bot;
    int score;
    int gained;              // points from the current round
    String face;             // the id of their photo, or null
    boolean connected = true;
    long disconnectedAt;
    long actsAt;             // when a bot has thought for long enough

    Player(int id, String name, boolean bot) {
        this.id = id;
        this.name = name;
        this.bot = bot;
    }

    public String name() {
        return name;
    }

    public String face() {
        return face;
    }

    public boolean connected() {
        return connected;
    }
}
