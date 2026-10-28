package com.hf4all.game.bot;

/** A bot seat as the runner sees it ({@link BotGame}): the stage-1 {@link Bot} or the {@link GoalBot}. */
public interface BotPlayer {

    int seat();

    /** One unit of work: a decision for this seat, or the next part of its Turn. Returns whether anything was sent. */
    boolean act(GameChannel channel);
}
