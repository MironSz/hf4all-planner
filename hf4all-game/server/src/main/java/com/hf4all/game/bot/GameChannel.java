package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

/**
 * How the bot reaches the game (layer 6): in process ({@link InProcessChannel}) or, later, through the HTTP API with a
 * thin adapter. A refused command leaves the game unchanged and comes back as {@link Result#refusal}.
 */
public interface GameChannel {

    record Result(boolean ok, String refusal) {}

    /** The current position (always re-read: a refusal may replace the object behind it). */
    GameState state();

    /** Send one command on behalf of {@code seat}; it must be the seat that may act now. */
    Result send(int seat, Cmd cmd);
}
