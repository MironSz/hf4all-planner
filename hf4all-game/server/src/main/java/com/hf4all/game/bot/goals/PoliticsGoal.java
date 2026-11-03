package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.goals.leaf.CubesLeaf;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Politics in the Assembly (BOT-KONCEPCJA-3, section 3, layer 1; Module 0): the decisions outside the Turn stay with the decision
 * tables ({@code OutOfTurn}); this goal wants our faction's ideology among the leaders, so its Law can be moved there.
 * <pre>
 *   importance = politics.priority (0 by default: off)
 *   distance   = turns(1) x max(0, the leaders' delegates - our ideology's delegates)
 * </pre>
 * Boosts: one delegate more ({@code cubes[n]}) while the ideology trails and {@code politics.minFreeCubesForDelegate} cubes are free
 * (the Factories keep theirs). No vote needs money in the model yet, so it asks no Aquas.
 */
public final class PoliticsGoal implements Goal {

    public static final String ID = "politics";

    private final BotParams params;
    private final Currency cur;

    public PoliticsGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public Set<String> boostsTo() { return Set.of(CubesLeaf.NAME); }

    @Override public boolean active(GameState g, int me) { return params.politics.priority > 0 && Politics.active(g); }

    @Override public double importance(GameState g, int me) { return params.politics.priority; }

    /** How many delegates our faction's ideology trails the leading ideology by (0 when it leads or without Module 0: the planner reads every goal's distance). */
    int behind(GameState g, int me) {
        if (!Politics.active(g)) return 0;
        int best = 0;
        for (String id : Politics.ids()) best = Math.max(best, Politics.count(g, id));
        return Math.max(0, best - Politics.count(g, Politics.factionIdeology(g.players.get(me))));
    }

    @Override public double distance(GameState g, int me) { return cur.turns(behind(g, me)); }

    @Override public String status(GameState g, int me) { return "our ideology trails by " + behind(g, me); }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (behind(g, me) > 0 && Politics.cubesFree(g, me) >= params.politics.minFreeCubesForDelegate)
            out.add(Asks.to(this, params, CubesLeaf.NAME, Map.of("n", String.valueOf(Politics.delegates(g, me) + 1)), "a delegate for our ideology"));
        return out;
    }
}
