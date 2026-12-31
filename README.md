# Just Kidding!

A party game of fake answers, played in the browser. Everyone gets the same
strange question and makes up an answer. The fakes are mixed with the real answer,
and you try to find it without falling for the others. Everyone plays on their own
phone or computer.

- 2 to 20 players, who join with a link or a four-letter code
- Question packs with real answers, and packs about your friends, which have no real
  answer and need 3 players
- 2 points for finding the truth, 1 for everyone who falls for your fake
- An optional bot, so you can even play alone
- Music, sound effects and a dramatic reveal, with buttons to turn the sound off
- Everyone sits at a round table, where you see who the game is waiting for
- Upload a "fooled you" face for everyone who falls for your fake
- 3, 5 or 10 rounds, with or without a timer
- Reload the page or lose your connection and you keep your place and points

## Running it

You need Java 21.

```sh
./mvnw spring-boot:run    # http://localhost:8080
./mvnw verify             # run the tests and build target/justkidding.jar
```

Or with Docker: `docker build -t justkidding . && docker run -p 8080:8080 justkidding`.

Set the `PORT` environment variable to use another port. To let phones on the same
Wi-Fi join, open the game at your computer's IP address instead of `localhost`
before sharing the link.

Rooms and photos are kept in memory. Photos are deleted when their player leaves. Restarting the server ends every game, and you can only
run one instance. Players whose page is still open return to a new room with the same
code, so the invite link keeps working.

To try it out by yourself, open the link in several tabs. Each tab is its own player.

## Questions

The repository only has a few
[sample questions](src/main/resources/sample-questions.json), so that players can't
look up the answers. To use your own, copy that file to `questions.json` in the
project folder, which Git ignores, and set `QUESTIONS_FILE`:

```sh
QUESTIONS_FILE=questions.json ./mvnw spring-boot:run
```

`{player}` becomes the name of a random player. `fakes` is an optional list of answers
for bots to write. The server checks the file when it
starts, and doesn't start if the file is missing.

On Render, add `questions.json` as a secret file and set `QUESTIONS_FILE` to
`/etc/secrets/questions.json`.

## How it works

| File | What it does |
| --- | --- |
| [`game/Room.java`](src/main/java/com/justkidding/game/Room.java) | The players and rules of a game |
| [`game/QuestionBank.java`](src/main/java/com/justkidding/game/QuestionBank.java) | Loads and checks the questions |
| [`web/GameSocketHandler.java`](src/main/java/com/justkidding/web/GameSocketHandler.java) | Connects browsers to rooms |
| [`web/PageController.java`](src/main/java/com/justkidding/web/PageController.java) | Serves the page, with its address for link previews |
| [`game/Bots.java`](src/main/java/com/justkidding/game/Bots.java) | What bots are called and write |
| [`static/app.js`](src/main/resources/static/app.js) | Draws the page and handles input |
| [`static/table.js`](src/main/resources/static/table.js) | The table, the people around it and the card in the middle |
| [`static/sound.js`](src/main/resources/static/sound.js) | Makes the music and sound effects |

The browser sends small JSON messages over a WebSocket. After every change, the
server sends each player the complete state of their room.

**That state is different for each player.** `Room.viewFor` leaves out which answer
is true and who wrote what until they are revealed. Send new data through it, or
players can cheat with their browser's developer tools.

## Credits

A fan project based on the party game Psych!, and not affiliated with its publisher.
The questions were written for this project.
