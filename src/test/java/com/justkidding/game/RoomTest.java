package com.justkidding.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class RoomTest {
    private static final Pack FACTS = new Pack("facts", "", "", true,
        IntStream.range(0, 10).mapToObj(i -> new Question("Question " + i, "the truth", List.of("bot fake"))).toList());
    private static final Pack FRIENDS = new Pack("friends", "", "", false,
        IntStream.range(0, 10).mapToObj(i -> new Question(i + " about {player}", null, null)).toList());

    private long now = 1_000_000;
    private final Room room = new Room("ABCD", List.of(FACTS, FRIENDS), () -> now, new Random(1));
    private static final Settings TIMED = new Settings("facts", 5, 90);

    private final Player ann = room.join("Ann");
    private final Player bob = room.join("Bob");
    private final Player cat = room.join("Cat");

    private RoomView view(Player player) {
        return room.viewFor(player);
    }

    private Phase phase() {
        return view(ann).phase();
    }

    private void vote(Player player, String text) {
        room.vote(player, view(player).options().stream()
            .filter(option -> option.text().equals(text)).findFirst().orElseThrow().id());
    }

    private void writeAll(String a, String b, String c) {
        room.answer(ann, a);
        room.answer(bob, b);
        room.answer(cat, c);
    }

    @Test
    void scoresTheTruthAndFoolingOthers() {
        room.start(ann);
        writeAll("one", "two", "three");
        vote(ann, "The truth");
        vote(bob, "One");
        vote(cat, "One");

        assertThat(phase()).isEqualTo(Phase.REVEAL);
        assertThat(List.of(ann.score, bob.score, cat.score)).containsExactly(4, 0, 0);
    }

    @Test
    void hidesTheTruthAndTheAuthorsWhileVoting() {
        room.start(ann);
        writeAll("one", "two", "three");

        assertThat(view(ann).options()).hasSize(4).allSatisfy(option -> {
            assertThat(option.truth()).isNull();
            assertThat(option.authors()).isNull();
            assertThat(option.voters()).isNull();
        });
        assertThat(view(ann).options()).filteredOn(RoomView.OptionView::mine)
            .extracting(RoomView.OptionView::text).containsExactly("One");
    }

    @Test
    void refusesTheRealAnswerHoweverItIsWritten() {
        room.start(ann);
        assertThatThrownBy(() -> room.answer(ann, " TRUTH! ")).isInstanceOf(GameException.class);
        assertThat(view(ann).myAnswer()).isNull();
    }

    @Test
    void playersWithTheSameAnswerShareItAndItsPoints() {
        room.start(ann);
        writeAll("A dog", "dog.", "cat");
        assertThat(view(ann).options()).hasSize(3);
        assertThatThrownBy(() -> vote(bob, "A dog")).isInstanceOf(GameException.class);
        vote(cat, "A dog");
        vote(ann, "Cat");
        vote(bob, "Cat");
        assertThat(List.of(ann.score, bob.score, cat.score)).containsExactly(1, 1, 2);
    }

    @Test
    void votesForFavouritesWhenNothingIsTrue() {
        room.changeSettings(ann, new Settings("friends", 3, 0));
        room.start(ann);
        assertThat(view(ann).question()).containsPattern("about (Ann|Bob|Cat)");
        writeAll("one", "two", "three");
        assertThat(view(ann).options()).hasSize(3);
        vote(ann, "Two");
        vote(bob, "One");
        vote(cat, "Two");
        assertThat(List.of(ann.score, bob.score, cat.score)).containsExactly(1, 2, 0);
    }

    @Test
    void needsEnoughPlayers() {
        room.changeSettings(ann, new Settings("friends", 3, 0));
        room.leave(cat);
        assertThatThrownBy(() -> room.start(ann)).hasMessageContaining("at least 3");
    }

    @Test
    void movesOnWhenTimeIsUp() {
        room.changeSettings(ann, TIMED);
        room.start(ann);
        room.answer(ann, "one");
        now += 89_000;
        assertThat(room.tick()).isFalse();
        now += 1_000;
        assertThat(room.tick()).isTrue();
        assertThat(phase()).isEqualTo(Phase.VOTING);
        now += 45_000;
        room.tick();
        assertThat(phase()).isEqualTo(Phase.REVEAL);
    }

    @Test
    void skipsTheVoteWhenNobodyWroteAnything() {
        room.changeSettings(ann, TIMED);
        room.start(ann);
        now += 90_000;
        room.tick();
        assertThat(phase()).isEqualTo(Phase.REVEAL);
        assertThat(view(ann).options()).singleElement().satisfies(option -> assertThat(option.truth()).isTrue());
    }

    @Test
    void waitsShortlyForPlayersWhoLostTheirConnection() {
        room.start(ann);
        room.answer(ann, "one");
        room.answer(bob, "two");
        room.disconnect(cat);
        room.tick();
        assertThat(phase()).isEqualTo(Phase.WRITING);
        now += Room.WAIT_FOR_RETURN;
        assertThat(room.tick()).isTrue();
        assertThat(phase()).isEqualTo(Phase.VOTING);
    }

    @Test
    void passesOnTheHostRole() {
        room.disconnect(ann);
        now += Room.WAIT_FOR_RETURN;
        room.tick();
        assertThat(view(bob).host()).isTrue();
        room.leave(bob);
        assertThat(view(cat).host()).isTrue();
    }

    @Test
    void onlyTheHostControlsTheGame() {
        assertThatThrownBy(() -> room.start(bob)).isInstanceOf(GameException.class);
        room.start(ann);
        assertThatThrownBy(() -> room.advance(bob, 1, Phase.WRITING)).isInstanceOf(GameException.class);
    }

    @Test
    void ignoresASecondClick() {
        room.changeSettings(ann, TIMED);
        room.start(ann);
        assertThatThrownBy(() -> room.advance(ann, 1, Phase.WRITING)).hasMessageContaining("Wait");
        now += 90_000;
        room.tick();
        room.advance(ann, 1, Phase.REVEAL);
        room.advance(ann, 1, Phase.REVEAL);
        assertThat(view(ann).round()).isEqualTo(2);
        assertThat(phase()).isEqualTo(Phase.WRITING);
    }

    @Test
    void endsAfterTheLastRoundAndCanStartAgain() {
        room.changeSettings(ann, new Settings("facts", 3, 0));
        room.start(ann);
        for (int round = 1; round <= 3; round++) {
            writeAll("one", "two", "three");
            vote(ann, "The truth");
            vote(bob, "Three");
            vote(cat, "Two");
            room.advance(ann, round, Phase.REVEAL);
        }
        assertThat(phase()).isEqualTo(Phase.FINISHED);
        assertThat(ann.score).isEqualTo(6);
        room.advance(ann, 3, Phase.FINISHED);
        assertThat(phase()).isEqualTo(Phase.LOBBY);
        assertThat(ann.score).isZero();
    }

    @Test
    void botsWriteAndVote() {
        room.leave(cat);
        room.leave(bob);
        room.addBot(ann);
        room.start(ann);
        assertThat(room.tick()).isFalse();
        now += Room.BOT_MAX_THINKING;
        room.tick();
        room.answer(ann, "one");
        assertThat(view(ann).options()).extracting(RoomView.OptionView::text)
            .containsExactlyInAnyOrder("One", "Bot fake", "The truth");
        vote(ann, "Bot fake");
        assertThat(phase()).isEqualTo(Phase.VOTING);
        now += Room.BOT_MAX_THINKING;
        room.tick();
        assertThat(phase()).isEqualTo(Phase.REVEAL);
        assertThat(view(ann).players()).filteredOn(RoomView.PlayerView::bot)
            .singleElement().satisfies(bot -> assertThat(bot.gained()).isPositive());
    }

    @Test
    void botsDontKeepARoomOpenOrBecomeHost() {
        room.addBot(ann);
        List.of(ann, bob, cat).forEach(room::disconnect);
        now += Room.KEEP_EMPTY_ROOM + 1;
        room.tick();
        assertThat(room.isAbandoned()).isTrue();
        room.leave(ann);
        assertThat(view(bob).host()).isTrue();
        room.leave(bob);
        room.leave(cat);
        assertThat(room.players()).isEmpty();
    }

    @Test
    void onlyTheHostAddsAndRemovesTheBot() {
        assertThatThrownBy(() -> room.addBot(bob)).isInstanceOf(GameException.class);
        room.addBot(ann);
        assertThatThrownBy(() -> room.addBot(ann)).hasMessageContaining("already a bot");
        assertThat(room.players()).hasSize(4);
        room.removeBot(ann);
        assertThat(room.players()).containsExactly(ann, bob, cat);
    }

    @Test
    void givesNoPointsWithoutAChoice() {
        room.changeSettings(ann, TIMED);
        room.leave(cat);
        room.start(ann);
        room.answer(ann, "same");
        room.answer(bob, "Same!");
        assertThat(phase()).isEqualTo(Phase.REVEAL);

        room.advance(ann, 1, Phase.REVEAL);
        room.answer(ann, "one");
        now += 90_000;
        room.tick();
        assertThat(view(ann).canVote()).isFalse();
        assertThatThrownBy(() -> vote(ann, "The truth")).isInstanceOf(GameException.class);
        vote(bob, "One");
        assertThat(phase()).isEqualTo(Phase.REVEAL);
        assertThat(List.of(ann.score, bob.score)).containsExactly(1, 0);
    }

    @Test
    void remembersTheWinnerWhoLeft() {
        room.changeSettings(ann, new Settings("facts", 3, 0));
        room.start(ann);
        for (int round = 1; round <= 3; round++) {
            writeAll("one", "two", "three");
            vote(ann, "Two");
            vote(bob, "The truth");
            vote(cat, "Two");
            room.advance(ann, round, Phase.REVEAL);
        }
        room.leave(bob);
        assertThat(view(ann).ranking()).first().satisfies(best -> {
            assertThat(best.name()).isEqualTo("Bob");
            assertThat(best.score()).isEqualTo(12);
        });
    }

    @Test
    void tellsAnswersApart() {
        assertThat(Answers.key("\"A pig\"")).isEqualTo(Answers.key("the Pig!"));
        assertThat(Answers.key("1,000")).isEqualTo(Answers.key("1000"));
        assertThat(List.of("C++", "C#", "C", "5", "-5", "15", "1.5", "50%", "$50", "50").stream().map(Answers::key))
            .doesNotHaveDuplicates();
    }

    @Test
    void refusesWhatNobodyCanSee() {
        assertThatThrownBy(() -> room.join("\u200B")).isInstanceOf(GameException.class);
        assertThat(room.join("\u202EDan").name()).isEqualTo("Dan");
        assertThat(Answers.tidy("\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67")).hasSize(8);
        room.start(ann);
        assertThatThrownBy(() -> room.answer(ann, "\u200B")).isInstanceOf(GameException.class);
    }

    @Test
    void checksNames() {
        assertThatThrownBy(() -> room.join(" ")).isInstanceOf(GameException.class);
        assertThatThrownBy(() -> room.join("ann")).isInstanceOf(GameException.class);
        assertThatThrownBy(() -> room.join("x".repeat(17))).isInstanceOf(GameException.class);
    }

    @Test
    void isAbandonedOnceEveryoneIsGoneForLong() {
        room.players().forEach(room::disconnect);
        assertThat(room.isAbandoned()).isFalse();
        now += Room.KEEP_EMPTY_ROOM + 1;
        room.tick();
        assertThat(room.isAbandoned()).isTrue();
    }
}
