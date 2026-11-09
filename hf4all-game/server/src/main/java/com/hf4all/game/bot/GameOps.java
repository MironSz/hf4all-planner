package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

/**
 * What a {@link MacroAction} runs against: the real game through the bot's channel, or a dry {@link Simulator}. Both
 * check the {@link Invariants} before the engine; a refused command leaves the game unchanged.
 */
public interface GameOps {

    /** The current position (re-read after every command: a refusal may replace the object). */
    GameState state();

    /** The seat this bot plays. */
    int me();

    /** Send one command (invariants, then the engine); false when refused, the reason in {@link #lastRefusal}. */
    boolean exec(Cmd c);

    /** Why the last command was refused, or null. */
    String lastRefusal();

    /** A macro-action that sends no command gives up for this reason ({@link #lastRefusal} in the planner's log; 2026-11-08). */
    default void refuse(String why) {}
}
