package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.FutureAttemptLeaf;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;

/**
 * Futures (1D): the Purple-Side Future cards in our stacks, attempted by an Epic Hazard Operation for their printed VP. In this
 * stage only Futures whose requirements the engine reports met ({@code Futures.views}: {@code ok}) are attempted; the distance is
 * {@code turns(1)} for the Operation while one is ok and not done, 0 when none is pending, {@link Currency#UNREACHABLE} when the
 * requirements are not met (they are many and card-specific). The attempt always pays FINAO (never roll with a Human at stake);
 * it is proposed only when the purse allows. Importance: {@code futures.priority x printed VP x} a factor rising from 0 at
 * {@code futures.startYear} to 1 when 12 years are left - nothing early, everything late.
 */
public final class FuturesGoal implements Goal {

    public static final String ID = "futures";

    private final BotParams params;
    private final Currency cur;

    public FuturesGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 1 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return STRATEGIC; }

    /** The Future views of player {@code me} (the engine's view is for the current player: a copy when needed); empty without Futures. */
    public static List<Futures.View> views(GameState g, int me) {
        if (!Futures.enabled(g)) return List.of();
        GameState c = g.current == me && g.move == null && g.pending == null ? g : Sim.asCurrent(g, me);
        List<Futures.View> v = Futures.views(c);
        return v == null ? List.of() : v;
    }

    @Override public boolean active(GameState g, int me) {
        for (Futures.View v : views(g, me)) if (!v.done) return true;
        return false;
    }

    @Override public double importance(GameState g, int me) {
        int vp = 0;
        for (Futures.View v : views(g, me)) if (!v.done) vp = Math.max(vp, v.vp);
        int last = g.config.cycles * 12 - 12;
        double f = (g.year - params.futures.startYear) / (double) Math.max(1, last - params.futures.startYear);
        return params.futures.priority * vp * Math.max(0, Math.min(1, f));
    }

    @Override public double distance(GameState g, int me) {
        boolean pending = false;
        for (Futures.View v : views(g, me)) {
            if (v.done) continue;
            pending = true;
            if (v.ok) return cur.turns(1);
        }
        return pending ? Currency.UNREACHABLE : 0;
    }

    @Override public String status(GameState g, int me) {
        List<String> out = new ArrayList<>();
        for (Futures.View v : views(g, me)) if (!v.done) out.add(v.title + (v.ok ? " (ready)" : ""));
        return out.isEmpty() ? null : "Futures " + out;
    }

    /** The Epic Hazard of a ready Future with FINAO, when the Operation is free and the purse pays it. */
    @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(FutureAttemptLeaf.NAME); }

    /** The attempt of every Future the engine reports ready ({@code future-attempt[future=KEY:IDX]}). */
    @Override public List<com.hf4all.game.bot.Boost> boosts(GameState g, int me, GoalContext c) {
        List<com.hf4all.game.bot.Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        for (Futures.View v : views(g, me)) {
            if (v.done || !v.ok || v.units == null || v.units.isEmpty()) continue;
            out.add(Asks.to(this, params, FutureAttemptLeaf.NAME, java.util.Map.of("future", v.key + ":" + v.idx), "attempt the " + v.title + " (Epic Hazard, FINAO)"));
        }
        return out;
    }
}
