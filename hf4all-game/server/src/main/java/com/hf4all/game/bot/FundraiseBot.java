package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

/**
 * A dummy seat for scenario tests (the user's request of 2026-11-13): on its own Turn it only Fundraises and ends the Turn; every decision
 * outside its Turn (an auction, a Budget Cut, an election...) goes to {@code delegate}, a normal bot, so the game never stalls. It keeps the
 * other seat's game fast and free of a rival's moves.
 */
public final class FundraiseBot implements BotPlayer {
    private final int seat;
    private final BotPlayer delegate;

    public FundraiseBot(int seat, BotPlayer delegate) { this.seat = seat; this.delegate = delegate; }

    @Override public int seat() { return seat; }

    @Override public boolean act(GameChannel channel) {
        GameState g = channel.state();
        if (g.pending != null || g.move != null || g.current != seat) return delegate.act(channel);
        if (g.turn.op == null) {
            GameChannel.Result r = channel.send(seat, Cmd.of("ops.fundraise", (Object) null));
            if (r.ok() && channel.state().pending != null) return true; // an election or the like: the delegate answers it next
        }
        return channel.send(seat, Cmd.of("events.endTurn")).ok();
    }
}
