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
     * The dependency on the Glitch repair: a weighted boost of {@link GlitchRepairGoal} per glitched listed stack,
     * {@code glitch-repair[stack=KEY]} (strength {@code dag.edges} "NAME->glitch-repair", else {@code dag.defaultStrength}), so
     * the repair is worth as much as the goals it unblocks.
     */
    public static List<Boost> boost(GameState g, int me, Goal from, BotParams params, String... keys) {
        List<Boost> out = new ArrayList<>();
        for (String k : keys) {
            if (k == null) continue;
            Stack s = g.players.get(me).stacks.get(k);
            if (s != null && s.glitch) out.add(Boost.of(GoalId.of(from), GlitchRepairGoal.ID, java.util.Map.of("stack", k), params.dag.strength(from.name(), GlitchRepairGoal.ID), "the glitched " + k));
        }
        return out;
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
