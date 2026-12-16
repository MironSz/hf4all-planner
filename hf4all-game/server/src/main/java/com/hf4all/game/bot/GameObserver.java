package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

import java.util.List;
import java.util.Map;

/**
 * Watches a headless game played through an {@link InProcessChannel} (the history recorder, {@code history.GameRecorder}): told the start
 * position, every accepted command with the typed events the engine emitted for it ({@code engine.GameEvents}), and the end. A refused command
 * is never reported (its events are dropped with its rollback). An observer must not change the state it is shown.
 */
public interface GameObserver {

    /** The position the bots start from. */
    default void started(GameState g) {}

    /** Command {@code cmd} of {@code seat} was accepted; {@code g} is the position after it, {@code events} what it emitted (never null). */
    void accepted(GameState g, int seat, Cmd cmd, List<Map<String, Object>> events);

    /** The game stopped (over, or cut by a limit; {@code error}: the exception that stopped it, else null). */
    default void finished(GameState g, String error) {}
}
