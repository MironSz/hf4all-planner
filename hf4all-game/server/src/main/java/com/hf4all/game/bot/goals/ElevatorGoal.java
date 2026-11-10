package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.goals.leaf.CubesLeaf;
import com.hf4all.game.bot.goals.leaf.ElevatorLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.Rules;
import com.hf4all.game.engine.Elevators;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A Space Elevator at a Factory of ours (BOT-KONCEPCJA-3, section 8.6, layer 1; Module 1, 1B9): a Factory at an end of an elevator
 * not built yet; once built its stock counts double (1B9d).
 * <pre>
 *   importance = elevator.priority x the number of such Factories
 *   distance   = vp(the Factory's stock price) per such Factory      (the one stage: built)
 * </pre>
 * Boosts: the Epic Hazard ({@code elevator[site]} HIGH), a delegate cube ({@code cubes[n=1]} LOW).
 */
public final class ElevatorGoal implements Goal {

    public static final String ID = "elevator-goal";

    private final BotParams params;
    private final Currency cur;

    public ElevatorGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public Set<String> boostsTo() { return Set.of(ElevatorLeaf.NAME, CubesLeaf.NAME, com.hf4all.game.bot.goals.leaf.AquasLeaf.NAME); }

    /** Our Factories at an end of an elevator not built yet. */
    List<String> sites(GameState g, int me) {
        List<String> out = new ArrayList<>();
        for (String f : FreighterGoal.factories(g, me))
            for (Rules.Elevator e : Elevators.all())
                if (e.module() == null && !Elevators.built(g, e.id()) && (e.a().equals(f) || e.b().equals(f)) && !out.contains(f)) out.add(f);
        return out;
    }

    @Override public boolean active(GameState g, int me) { return StateOps.hasModule(g, "m1") && !sites(g, me).isEmpty(); }

    @Override public double importance(GameState g, int me) { return params.elevator.priority * sites(g, me).size(); }

    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (String s : sites(g, me)) d += cur.vp(StateOps.stockPrice(g, GameData.get().map.node(s).spec));
        return d;
    }

    @Override public String status(GameState g, int me) { return "elevator ends at our Factories: " + sites(g, me); }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        for (String s : sites(g, me)) out.add(Asks.to(this, params, ElevatorLeaf.NAME, Map.of("site", s), "a Space Elevator at " + GameData.get().map.name(s)));
        if (!out.isEmpty()) out.add(Asks.to(this, params, CubesLeaf.NAME, Map.of("n", "1"), "a cube for the elevator"));
        // Change 202: the build pays FINAO (EpicHazards); short of it, its money is asked.
        if (!out.isEmpty() && com.hf4all.game.bot.EpicHazards.choose(g, me, 0) == com.hf4all.game.bot.EpicHazards.Choice.WAIT)
            out.add(Asks.aquas(this, params, com.hf4all.game.bot.EpicHazards.cost(g, g.players.get(me), 0), g.year, "the FINAO of the elevator's Epic Hazard"));
        return out;
    }
}
