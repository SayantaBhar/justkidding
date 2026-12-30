package com.justkidding.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

/**
 * The players and rules of one game. Not thread-safe: callers synchronize on the room.
 *
 * <p>Actions that aren't allowed throw a {@link GameException}. Call {@link #tick()} every second
 * for everything that depends on time.
 */
public final class Room {
    public static final int MAX_PLAYERS = 20;
    static final int MAX_NAME_LENGTH = 16;
    static final int TRUTH_POINTS = 2;
    static final int FOOLED_POINTS = 1;

    // Reloading the page or a short loss of connection shouldn't have consequences.
    static final long WAIT_FOR_RETURN = 15_000;
    static final long KEEP_LOBBY_SEAT = 60_000;
    static final long KEEP_EMPTY_ROOM = 600_000;

    private static final int BOT_MIN_THINKING = 2_000;
    static final int BOT_MAX_THINKING = 8_000;

    private static final class Option {
        final String text;
        final boolean truth;
        final List<Player> authors = new ArrayList<>();

        Option(String text, boolean truth) {
            this.text = text;
            this.truth = truth;
        }
    }

    private final String code;
    private final List<Pack> packs;
    private final LongSupplier clock;
    private final RandomGenerator random;

    private final List<Player> players = new ArrayList<>();
    private final Set<Question> used = new HashSet<>();
    private int nextPlayerId = 1;
    private Player host;
    private Settings settings;

    private Phase phase = Phase.LOBBY;
    private int round;
    private Question question;
    private String questionText;
    private Long deadline;
    private final Map<Player, String> answers = new LinkedHashMap<>();
    private final Map<Player, Option> votes = new LinkedHashMap<>();
    private List<Option> options = List.of();
    private List<RoomView.RankView> ranking;     // null until the game is finished

    public Room(String code, List<Pack> packs, LongSupplier clock, RandomGenerator random) {
        this.code = code;
        this.packs = packs;
        this.clock = clock;
        this.random = random;
        this.settings = new Settings(packs.getFirst().id(), 5, 0);
    }

    public String code() {
        return code;
    }

    public List<Player> players() {
        return List.copyOf(players);
    }

    // Players

    public Player join(String requestedName) {
        String name = Answers.clean(requestedName);
        if (name.isEmpty()) throw new GameException("Enter your name.");
        if (name.length() > MAX_NAME_LENGTH) throw new GameException("That name is too long.");
        if (players.stream().anyMatch(player -> player.name.equalsIgnoreCase(name))) {
            throw new GameException("Somebody here already has that name.");
        }
        if (players.size() >= MAX_PLAYERS) throw new GameException("This room is full.");
        Player player = new Player(nextPlayerId++, name, false);
        players.add(player);
        if (host == null) host = player;
        return player;
    }

    public void addBot(Player player) {
        requireHost(player);
        requirePhase(Phase.LOBBY);
        if (players.stream().anyMatch(each -> each.bot)) throw new GameException("There is already a bot.");
        if (players.size() >= MAX_PLAYERS) throw new GameException("This room is full.");
        String name = Bots.NAMES.stream()
            .filter(each -> players.stream().noneMatch(other -> other.name.equalsIgnoreCase(each)))
            .findFirst().orElseThrow(() -> new GameException("You took all the bots' names."));
        players.add(new Player(nextPlayerId++, name, true));
    }

    public void removeBot(Player player) {
        requireHost(player);
        requirePhase(Phase.LOBBY);
        players.removeIf(each -> each.bot);
    }

    public void setFace(Player player, String face) {
        player.face = face;
    }

    public void leave(Player player) {
        players.remove(player);
        if (players.stream().allMatch(each -> each.bot)) players.clear();
        if (phase == Phase.VOTING) votes.remove(player);
        if (player == host) host = findHost();
        advanceIfEveryoneIsDone();
    }

    public void disconnect(Player player) {
        player.connected = false;
        player.disconnectedAt = clock.getAsLong();
    }

    public void reconnect(Player player) {
        player.connected = true;
    }

    /** Nobody is waited for once they have been away for a while. */
    private boolean isPresent(Player player) {
        return player.connected || awayFor(player) < WAIT_FOR_RETURN;
    }

    private long awayFor(Player player) {
        return player.connected ? 0 : clock.getAsLong() - player.disconnectedAt;
    }

    private Player findHost() {
        List<Player> people = players.stream().filter(player -> !player.bot).toList();
        return people.stream().filter(player -> player.connected).findFirst()
            .orElse(people.isEmpty() ? null : people.getFirst());
    }

    public boolean isAbandoned() {
        return players.stream().allMatch(player -> player.bot || awayFor(player) > KEEP_EMPTY_ROOM);
    }

    // Playing

    public void changeSettings(Player player, Settings changed) {
        requireHost(player);
        requirePhase(Phase.LOBBY);
        findPack(changed.packId());
        settings = changed;
    }

    public void start(Player player) {
        requireHost(player);
        requirePhase(Phase.LOBBY);
        int needed = pack().minPlayers();
        if (players.stream().filter(this::isPresent).count() < needed) {
            throw new GameException("You need at least " + needed + " players for this pack.");
        }
        startRound(1);
    }

    public void answer(Player player, String text) {
        requirePhase(Phase.WRITING);
        String answer = Answers.tidy(text);
        if (answer.isEmpty()) throw new GameException("Write an answer first.");
        if (answer.length() > Answers.MAX_LENGTH) throw new GameException("That answer is too long.");
        if (pack().hasTruth() && Answers.key(answer).equals(Answers.key(question.answer()))) {
            throw new GameException("That's the real answer! Keep it to yourself and make up a fake one.");
        }
        answers.put(player, answer);
        advanceIfEveryoneIsDone();
    }

    public void vote(Player player, int optionId) {
        requirePhase(Phase.VOTING);
        if (optionId < 0 || optionId >= options.size()) throw new GameException("That answer doesn't exist.");
        Option option = options.get(optionId);
        if (option.authors.contains(player)) throw new GameException("You can't vote for your own answer.");
        if (!canVote(player)) throw new GameException("You only have one answer to choose from.");
        votes.put(player, option);
        advanceIfEveryoneIsDone();
    }

    /**
     * The host moves on once the answers are revealed. The round and phase are what the host was
     * looking at, so that a second click or a late one is ignored.
     */
    public void advance(Player player, int seenRound, Phase seenPhase) {
        requireHost(player);
        if (seenRound != round || seenPhase != phase) return;
        switch (phase) {
            case WRITING, VOTING -> throw new GameException("Wait for the others.");
            case REVEAL -> {
                if (round < settings.rounds()) startRound(round + 1);
                else finish();
            }
            case FINISHED -> {
                round = 0;
                ranking = null;
                players.forEach(each -> each.score = each.gained = 0);
                enter(Phase.LOBBY, 0);
            }
            case LOBBY -> throw new GameException("The game hasn't started.");
        }
    }

    private void finish() {
        ranking = players.stream().sorted(Comparator.comparingInt((Player player) -> -player.score))
            .map(player -> new RoomView.RankView(player.id, player.name, player.score, player.bot)).toList();
        enter(Phase.FINISHED, 0);
    }

    /** Returns whether anything changed. */
    public boolean tick() {
        boolean changed = false;
        if (host != null && !isPresent(host)) {
            Player next = findHost();
            changed = next != host;
            host = next;
        }
        if (phase == Phase.LOBBY && players.stream().anyMatch(player -> player.connected && !player.bot)) {
            changed |= players.removeIf(player -> awayFor(player) > KEEP_LOBBY_SEAT);
        }
        changed |= moveBots();
        if (deadline != null && clock.getAsLong() >= deadline) {
            endPhase();
            return true;
        }
        return advanceIfEveryoneIsDone() || changed;
    }

    private boolean moveBots() {
        if (phase != Phase.WRITING && phase != Phase.VOTING) return false;
        boolean moved = false;
        for (Player bot : players) {
            if (!bot.bot || isDone(bot) || clock.getAsLong() < bot.actsAt) continue;
            if (phase == Phase.WRITING) {
                answers.put(bot, Bots.answer(question, answers.values(), random));
            } else {
                List<Option> others = options.stream().filter(option -> !option.authors.contains(bot)).toList();
                votes.put(bot, others.get(random.nextInt(others.size())));
            }
            moved = true;
        }
        return moved;
    }

    private void startRound(int number) {
        round = number;
        question = drawQuestion();
        List<Player> present = players.stream().filter(this::isPresent).toList();
        questionText = question.text().replace(Question.PLAYER, present.get(random.nextInt(present.size())).name);
        answers.clear();
        votes.clear();
        options = List.of();
        players.forEach(player -> player.gained = 0);
        enter(Phase.WRITING, settings.writingSeconds());
    }

    private Question drawQuestion() {
        List<Question> all = pack().questions();
        List<Question> unused = all.stream().filter(each -> !used.contains(each)).toList();
        if (unused.isEmpty()) {
            all.forEach(used::remove);
            unused = all;
        }
        Question drawn = unused.get(random.nextInt(unused.size()));
        used.add(drawn);
        return drawn;
    }

    private void enter(Phase next, int seconds) {
        phase = next;
        deadline = seconds == 0 ? null : clock.getAsLong() + seconds * 1000L;
        players.stream().filter(player -> player.bot).forEach(bot ->
            bot.actsAt = clock.getAsLong() + random.nextInt(BOT_MIN_THINKING, BOT_MAX_THINKING));
    }

    private boolean advanceIfEveryoneIsDone() {
        if (phase != Phase.WRITING && phase != Phase.VOTING) return false;
        List<Player> present = players.stream().filter(this::isPresent).toList();
        if (present.stream().allMatch(player -> player.bot) || !present.stream().allMatch(this::isDone)) return false;
        endPhase();
        return true;
    }

    private boolean isDone(Player player) {
        return switch (phase) {
            case WRITING -> answers.containsKey(player);
            case VOTING -> votes.containsKey(player) || !canVote(player);
            default -> false;
        };
    }

    /** Whoever could only pick the truth would get its points for nothing. */
    private boolean canVote(Player player) {
        long choices = options.stream().filter(option -> !option.authors.contains(player)).count();
        return choices >= (pack().hasTruth() ? 2 : 1);
    }

    private void endPhase() {
        if (phase == Phase.WRITING) {
            collectOptions();
            // Without a choice, there is nothing to vote about.
            if (options.size() > 1 && players.stream().anyMatch(this::canVote)) enter(Phase.VOTING, settings.votingSeconds());
            else enter(Phase.REVEAL, 0);
        } else {
            countVotes();
            enter(Phase.REVEAL, 0);
        }
    }

    /** Players who wrote the same answer share one option. */
    private void collectOptions() {
        Map<String, Option> byKey = new HashMap<>();
        List<Option> collected = new ArrayList<>();
        answers.forEach((player, text) -> byKey.computeIfAbsent(Answers.key(text), key -> {
            Option option = new Option(text, false);
            collected.add(option);
            return option;
        }).authors.add(player));
        if (pack().hasTruth()) collected.add(new Option(Answers.tidy(question.answer()), true));
        Collections.shuffle(collected, java.util.Random.from(random));
        options = collected;
    }

    private void countVotes() {
        votes.forEach((voter, option) -> {
            if (option.truth) voter.gained += TRUTH_POINTS;
            option.authors.forEach(author -> author.gained += FOOLED_POINTS);
        });
        players.forEach(player -> player.score += player.gained);
    }

    private Pack pack() {
        return findPack(settings.packId());
    }

    private Pack findPack(String id) {
        return packs.stream().filter(pack -> pack.id().equals(id)).findFirst()
            .orElseThrow(() -> new GameException("There is no such question pack."));
    }

    private void requireHost(Player player) {
        if (player != host) throw new GameException("Only the host can do that.");
    }

    private void requirePhase(Phase required) {
        if (phase != required) throw new GameException("Too late, the game has moved on.");
    }

    // What players see

    /** Send room data to clients only through here, or they can cheat with their developer tools. */
    public RoomView viewFor(Player viewer) {
        boolean playing = phase != Phase.LOBBY && phase != Phase.FINISHED;
        List<RoomView.PlayerView> playerViews = players.stream().map(player -> new RoomView.PlayerView(
            player.id, player.name, player.score, player.gained, player.connected, player == host, isDone(player), player.bot, player.face
        )).toList();
        Option vote = votes.get(viewer);
        return new RoomView(
            code, phase, settings, playerViews, viewer.id, viewer == host,
            round, playing ? questionText : null, pack().hasTruth(),
            playing ? answers.get(viewer) : null,
            playing && vote != null ? options.indexOf(vote) : null,
            phase == Phase.VOTING && canVote(viewer),
            playing ? options.stream().map(option -> viewOption(option, viewer)).toList() : List.of(),
            deadline == null ? null : Math.max(0, deadline - clock.getAsLong()), ranking);
    }

    private RoomView.OptionView viewOption(Option option, Player viewer) {
        boolean revealed = phase == Phase.REVEAL;
        return new RoomView.OptionView(
            options.indexOf(option), option.text, option.authors.contains(viewer),
            revealed ? option.truth : null,
            revealed ? option.authors.stream().map(Player::name).toList() : null,
            revealed ? votes.entrySet().stream().filter(entry -> entry.getValue() == option)
                .map(entry -> entry.getKey().name).toList() : null);
    }
}
