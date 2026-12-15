package com.hf4all.game.bot;

import com.hf4all.game.api.Pendings;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.RuleError;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;

import java.util.Set;

/**
 * The engine called directly, with the server's guarantees: the seat must be the one that may act, a refused command
 * rolls the game back to its snapshot (the engine does not promise half-applied commands never happen), and an engine
 * whose card left the Rocket is pruned after every command, as {@code GameService.batch} does.
 */
public final class InProcessChannel implements GameChannel {

    private static final Set<String> AUCTION_CMDS = Set.of("ops.bid", "ops.pass", "ops.chooseWinner", "contracts.bid", "contracts.pass", "contracts.chooseWinner");

    private GameState g;
    private int commands;
    private GameObserver observer;

    public InProcessChannel(GameState g) { this.g = g; }

    @Override public GameState state() { return g; }

    public int commands() { return commands; }

    /** Report every accepted command and its engine events to {@code o} (null: none; the engine then emits nothing). */
    public void observe(GameObserver o) { this.observer = o; }

    @Override public Result send(int seat, Cmd c) {
        int who = AUCTION_CMDS.contains(c.cmd()) || g.pending != null ? Pendings.seat(g) : g.current;
        if (c.cmd().startsWith("negotiation.")) who = seat;
        if (seat != who) throw new IllegalStateException("Bot " + seat + " sends " + c.cmd() + " but it is seat " + who + "'s decision.");
        Rpc.Entry e = Rpc.get(c.cmd());
        if (e == null || e.kind() != Rpc.Kind.COMMAND) throw new IllegalStateException("Unknown command " + c.cmd());
        String snap = Json.write(g);
        commands++;
        java.util.List<java.util.Map<String, Object>> events = observer == null ? null : new java.util.ArrayList<>();
        g.events = events;
        try {
            Rpc.call(g, c.cmd(), c.args());
            Movement.pruneEngines(g);
            g.events = null;
            if (observer != null) observer.accepted(g, seat, c, events);
            return new Result(true, null);
        } catch (RuleError ex) {
            g = Json.read(snap, GameState.class);
            return new Result(false, ex.getMessage());
        } finally {
            g.events = null;
        }
    }
}
