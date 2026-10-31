package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

import java.util.List;

/** A bot seat as the runner sees it ({@link BotGame}, the game server's bot seats): the stage-1 {@link Bot} or the {@link GoalBot}. */
public interface BotPlayer {

    int seat();

    /** One unit of work: a decision for this seat, or the next part of its Turn. Returns whether anything was sent. */
    boolean act(GameChannel channel);

    /**
     * What this bot would do now in {@code seat}'s place, best first: the scored candidates of its next decision. Empty when
     * the bot kind does not explain itself (the default); the server stores a non-empty answer beside each human command of
     * a game against this bot, for fitting the weights to the human's play later. Must not change the game.
     */
    default List<Suggestion> suggest(GameState g, int seat) { return List.of(); }
}
