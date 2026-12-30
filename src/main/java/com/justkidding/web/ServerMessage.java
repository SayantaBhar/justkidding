package com.justkidding.web;

import com.justkidding.game.RoomView;
import java.util.List;

/** Every message to a browser, which tells them apart by the type. */
sealed interface ServerMessage {
    String type();

    record PackInfo(String id, String name, String description, int minPlayers) {}

    record Welcome(String type, List<PackInfo> packs) implements ServerMessage {
        Welcome(List<PackInfo> packs) {
            this("welcome", packs);
        }
    }

    /** The token is a secret that lets a player take their seat again. */
    record Joined(String type, String code, String token) implements ServerMessage {
        Joined(String code, String token) {
            this("joined", code, token);
        }
    }

    record State(String type, RoomView room) implements ServerMessage {
        State(RoomView room) {
            this("state", room);
        }
    }

    record Problem(String type, String message) implements ServerMessage {
        Problem(String message) {
            this("error", message);
        }
    }

    /** left, replaced (by another tab), noSession or pong. */
    record Notice(String type) implements ServerMessage {}
}
