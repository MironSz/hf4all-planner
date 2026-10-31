package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

/**
 * The Glitch penalty every goal adds to its distance for the stacks it relies on: a glitched stack risks its cards at every
 * transfer, flyby and anchoring (G7), so a repair lowers every goal that uses the stack.
 */
public final class Glitches {

    private Glitches() {}

    /** How many of the listed stacks of ours have a Glitch. */
    public static int count(GameState g, int me, String... keys) {
        int n = 0;
        for (String k : keys) {
            if (k == null) continue;
            Stack s = g.players.get(me).stacks.get(k);
            if (s != null && s.glitch) n++;
        }
        return n;
    }

    /**
     * The dependency on the Glitch repair: {@code importance x glitch.dependencyFactor} per glitched listed stack, as a
     * {@link Boost#fixed} boost of {@link GlitchRepairGoal} from {@code from} (empty without a Glitch), so the repair is worth
     * as much as the goals it unblocks.
     */
    public static List<Boost> boost(GameState g, int me, Goal from, java.util.function.DoubleSupplier importance, BotParams params, String... keys) {
        int n = count(g, me, keys);
        return n == 0 ? List.of() : List.of(Boost.fixed(GoalId.of(from), GlitchRepairGoal.ID, importance.getAsDouble() * params.glitch.dependencyFactor * n, n + " glitched stack(s)"));
    }

    /** Two boost lists one after the other. */
    public static List<Boost> merge(List<Boost> a, List<Boost> b) {
        if (b.isEmpty()) return a;
        if (a.isEmpty()) return b;
        List<Boost> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    /** {@code turns(glitch.penalty)} per listed stack of ours that has a Glitch. */
    public static double penalty(GameState g, int me, Currency cur, BotParams params, String... keys) {
        double d = 0;
        for (String k : keys) {
            if (k == null) continue;
            Stack s = g.players.get(me).stacks.get(k);
            if (s != null && s.glitch) d += cur.turns(params.glitch.penalty);
        }
        return d;
    }
}
