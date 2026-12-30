package com.justkidding.game;

/** An action was refused. The message is shown to the player. */
public class GameException extends RuntimeException {
    public GameException(String message) {
        super(message);
    }
}
