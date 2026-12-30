package com.justkidding.game;

import java.util.List;

/** What one player may know about a room. */
public record RoomView(
    String code, Phase phase, Settings settings, List<PlayerView> players, int you, boolean host,
    int round, String question, boolean hasTruth, String myAnswer, Integer myVote, boolean canVote,
    List<OptionView> options, Long remainingMillis, List<RankView> ranking) {

    public record PlayerView(
        int id, String name, int score, int gained, boolean connected, boolean host, boolean done, boolean bot, String face) {}

    /** The final score of everyone who was there at the end, even if they left since. The best comes first. */
    public record RankView(int id, String name, int score, boolean bot) {}

    /** truth, authors and voters are null until the answers are revealed. */
    public record OptionView(int id, String text, boolean mine, Boolean truth, List<String> authors, List<String> voters) {}
}
