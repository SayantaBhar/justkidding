package com.justkidding.web;

import com.justkidding.game.GameException;
import com.justkidding.game.Player;
import com.justkidding.game.QuestionBank;
import com.justkidding.game.Room;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Connects browsers to rooms. After every change, each player is sent the complete state of their
 * room. Everything that touches a room, including sending its state, synchronizes on it.
 */
@Component
class GameSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(GameSocketHandler.class);
    private static final int MAX_ROOMS = 1000;
    private static final int MAX_MESSAGE_BYTES = 4096;
    private static final int SEND_TIMEOUT = 5000;
    private static final int SEND_BUFFER = 256 * 1024;
    private static final long SILENCE_LIMIT = 150_000;    // browsers slow down pings in the background
    private static final String CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final int CODE_LENGTH = 4;
    private static final int MAX_FACES = 1000;    // 50 MB

    private record Seat(Room room, Player player, String token) {}

    private record Face(Seat seat, byte[] image) {}

    private static final class Connection {
        final WebSocketSession session;
        volatile Seat seat;
        volatile long lastHeardAt = System.currentTimeMillis();

        Connection(WebSocketSession session) {
            this.session = session;
        }
    }

    private final QuestionBank questions;
    private final JsonMapper mapper;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final Map<String, Seat> seats = new ConcurrentHashMap<>();                 // by token
    private final Map<String, Face> faces = new ConcurrentHashMap<>();                 // by the id players know
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();     // by session id
    private final Map<Player, Connection> playing = new ConcurrentHashMap<>();

    GameSocketHandler(QuestionBank questions, JsonMapper mapper) {
        this.questions = questions;
        this.mapper = mapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(MAX_MESSAGE_BYTES);
        Connection connection = new Connection(
            new ConcurrentWebSocketSessionDecorator(session, SEND_TIMEOUT, SEND_BUFFER));
        connections.put(session.getId(), connection);
        send(connection, new ServerMessage.Welcome(questions.packs().stream().map(pack ->
            new ServerMessage.PackInfo(pack.id(), pack.name(), pack.description(), pack.minPlayers())).toList()));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage text) {
        Connection connection = connections.get(session.getId());
        if (connection == null) return;
        connection.lastHeardAt = System.currentTimeMillis();
        try {
            handle(connection, mapper.readValue(text.getPayload(), ClientMessage.class));
        } catch (GameException e) {
            send(connection, new ServerMessage.Problem(e.getMessage()));
        } catch (JacksonException e) {
            send(connection, new ServerMessage.Problem("The server didn't understand that."));
        } catch (RuntimeException e) {
            log.error("Could not handle a message", e);
            send(connection, new ServerMessage.Problem("Something went wrong on the server."));
        }
    }

    private void handle(Connection connection, ClientMessage message) {
        switch (message == null || message.type() == null ? "" : message.type()) {
            case "ping" -> send(connection, new ServerMessage.Notice("pong"));
            case "create" -> create(connection, null, message.name());
            case "reopen" -> reopen(connection, message.code(), message.name());
            case "join" -> join(connection, message.code(), message.name());
            case "resume" -> resume(connection, message.token(), Boolean.TRUE.equals(message.onlyIfFree()));
            case "leave" -> leave(connection);
            case "settings" -> act(connection, (room, player) -> room.changeSettings(player, required(message.settings())));
            case "addBot" -> act(connection, Room::addBot);
            case "removeBot" -> act(connection, Room::removeBot);
            case "start" -> act(connection, Room::start);
            case "answer" -> act(connection, (room, player) -> room.answer(player, message.text()));
            case "vote" -> act(connection, (room, player) -> room.vote(player, required(message.option())));
            case "advance" -> act(connection, (room, player) ->
                room.advance(player, required(message.round()), required(message.phase())));
            default -> throw new GameException("The server didn't understand that.");
        }
    }

    private static <T> T required(T value) {
        if (value == null) throw new GameException("The server didn't understand that.");
        return value;
    }

    private interface Action {
        void perform(Room room, Player player);
    }

    private void act(Connection connection, Action action) {
        Seat seat = connection.seat;
        if (seat == null) throw new GameException("You are not in a room.");
        synchronized (seat.room) {
            if (connection.seat != seat) return;    // another tab took over just now
            action.perform(seat.room, seat.player);
            sendState(seat.room);
        }
    }

    // Rooms

    /**
     * For players whose room is gone because the server restarted. The first one back opens it
     * again with the same code, so that the invite link still works, and the others join.
     */
    private void reopen(Connection connection, String code, String name) {
        if (code == null || !code.matches("[" + CODE_LETTERS + "]{" + CODE_LENGTH + "}")) {
            throw new GameException("There is no room with that code.");
        }
        if (rooms.containsKey(code)) join(connection, code, name);
        else create(connection, code, name);
    }

    /** With a code that was just taken by somebody else, the player joins them. */
    private void create(Connection connection, String wantedCode, String name) {
        requireNoSeat(connection);
        if (rooms.size() >= MAX_ROOMS) throw new GameException("The server is full. Try again later.");
        Room room;
        do {
            room = new Room(wantedCode == null ? randomCode() : wantedCode, questions.packs(), System::currentTimeMillis, random);
            // Joined before anyone can find it, so that an invalid name doesn't leave an empty room.
            Player player = room.join(name);
            synchronized (room) {
                if (rooms.putIfAbsent(room.code(), room) == null) {
                    sit(connection, new Seat(room, player, UUID.randomUUID().toString()));
                    return;
                }
            }
        } while (wantedCode == null);
        join(connection, wantedCode, name);
    }

    private String randomCode() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < CODE_LENGTH; i++) code.append(CODE_LETTERS.charAt(random.nextInt(CODE_LETTERS.length())));
        return code.toString();
    }

    private void join(Connection connection, String code, String name) {
        requireNoSeat(connection);
        Room room = rooms.get(code == null ? "" : code.strip().toUpperCase(Locale.ROOT));
        if (room == null) throw new GameException("There is no room with that code. Check it, or ask for a new link.");
        synchronized (room) {
            if (rooms.get(room.code()) != room) throw new GameException("That room was just closed.");
            sit(connection, new Seat(room, room.join(name), UUID.randomUUID().toString()));
        }
    }

    /** With onlyIfFree, a player who is still connected in another tab stays there. */
    private void resume(Connection connection, String token, boolean onlyIfFree) {
        requireNoSeat(connection);
        Seat seat = token == null ? null : seats.get(token);
        if (seat == null) {
            send(connection, new ServerMessage.Notice("noSession"));
            return;
        }
        synchronized (seat.room) {
            boolean gone = rooms.get(seat.room.code()) != seat.room || !seat.room.players().contains(seat.player);
            if (gone || onlyIfFree && playing.containsKey(seat.player)) {
                send(connection, new ServerMessage.Notice("noSession"));
                return;
            }
            Connection previous = playing.get(seat.player);
            if (previous != null) {
                previous.seat = null;
                send(previous, new ServerMessage.Notice("replaced"));
            }
            seat.room.reconnect(seat.player);
            sit(connection, seat);
        }
    }

    private void sit(Connection connection, Seat seat) {
        seats.put(seat.token, seat);
        connection.seat = seat;
        playing.put(seat.player, connection);
        send(connection, new ServerMessage.Joined(seat.room.code(), seat.token));
        sendState(seat.room);
    }

    private void leave(Connection connection) {
        Seat seat = connection.seat;
        if (seat != null) {
            synchronized (seat.room) {
                if (connection.seat == seat) {
                    connection.seat = null;
                    playing.remove(seat.player, connection);
                    seats.remove(seat.token);
                    seat.room.leave(seat.player);
                    if (seat.room.players().isEmpty()) rooms.remove(seat.room.code(), seat.room);
                    else sendState(seat.room);
                }
            }
        }
        send(connection, new ServerMessage.Notice("left"));
    }

    /** Without an image, the player has no face anymore. */
    void setFace(String token, byte[] image) {
        Seat seat = seats.get(token);
        if (seat == null) throw new GameException("You are not in a room.");
        synchronized (seat.room) {
            if (!seat.room.players().contains(seat.player)) throw new GameException("You are not in a room.");
            String previous = seat.player.face();
            if (previous != null) faces.remove(previous);
            String id = null;
            if (image != null) {
                if (faces.size() >= MAX_FACES) throw new GameException("The server has no room for more photos.");
                id = UUID.randomUUID().toString();
                faces.put(id, new Face(seat, image));
            }
            seat.room.setFace(seat.player, id);
            sendState(seat.room);
        }
    }

    byte[] face(String id) {
        Face face = faces.get(id);
        return face == null ? null : face.image;
    }

    private static void requireNoSeat(Connection connection) {
        if (connection.seat != null) throw new GameException("You are already in a room.");
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Connection connection = connections.remove(session.getId());
        Seat seat = connection == null ? null : connection.seat;
        if (seat == null) return;
        synchronized (seat.room) {
            if (!playing.remove(seat.player, connection)) return;
            seat.room.disconnect(seat.player);
            sendState(seat.room);
        }
    }

    // Housekeeping

    @Scheduled(fixedRate = 1000)
    void tick() {
        for (Room room : rooms.values()) {
            synchronized (room) {
                if (room.tick()) sendState(room);
                if (room.isAbandoned()) rooms.remove(room.code(), room);
            }
        }
        seats.values().removeIf(seat -> {
            synchronized (seat.room) {
                return rooms.get(seat.room.code()) != seat.room || !seat.room.players().contains(seat.player);
            }
        });
        faces.values().removeIf(face -> !seats.containsKey(face.seat.token));
        long now = System.currentTimeMillis();
        for (Connection connection : List.copyOf(connections.values())) {
            if (now - connection.lastHeardAt > SILENCE_LIMIT) close(connection);
        }
    }

    private void sendState(Room room) {
        for (Player player : room.players()) {
            Connection connection = playing.get(player);
            if (connection != null) send(connection, new ServerMessage.State(room.viewFor(player)));
        }
    }

    private void send(Connection connection, ServerMessage message) {
        if (!connection.session.isOpen()) return;
        try {
            connection.session.sendMessage(new TextMessage(mapper.writeValueAsString(message)));
        } catch (IOException | RuntimeException e) {
            log.debug("Could not reach a browser", e);
            close(connection);
        }
    }

    private void close(Connection connection) {
        try {
            connection.session.close(CloseStatus.SESSION_NOT_RELIABLE);
        } catch (IOException | RuntimeException e) {
            log.debug("Could not close a connection", e);
        }
    }
}
