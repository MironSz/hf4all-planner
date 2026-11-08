package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Isotopes, the goal {@code isotopes[n=N]} (BOT-KONCEPCJA-3, section 3, layer 2; 1C1): {@code N} isotope FTs in our stacks. Their
 * source is an isotope refuel at a Factory of our iso-standard - the Black-Side spectral type of the GW/TW thruster we have in
 * space ({@code Player.isoStd}). No booster yet (the GW/TW rocket of the strategic layer).
 * <pre>
 *   distance = aquas(max(0, N - isotope FTs held)); 0 with N
 * </pre>
 * Boosts: without an iso-standard a GW thruster ({@code acquire-card[deck=gw]} MID); with one, a refinery of that type
 * ({@code acquire-card[deck=refinery, feature=spec=TYPE]} MID) for the Factory that refuels isotopes.
 */
public final class IsotopesGoal extends Capability {

    public static final String NAME = "isotopes";

    public IsotopesGoal(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, Set.of(AcquireCardLeaf.NAME), p -> p, p -> new IsotopesGoal(p, params)); }

    @Override public Set<String> boostsTo() { return Set.of(AcquireCardLeaf.NAME); }

    /** The isotope FTs in our stacks. */
    static int held(GameState g, int me) {
        Player p = g.players.get(me);
        int n = 0;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) n += s.isoFtsOr0();
        }
        return n;
    }

    private int wanted(Map<String, String> p) { return Integer.parseInt(p.getOrDefault("n", "1")); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) { return held(g, me) >= wanted(p); }

    @Override public double distance(GameState g, int me) { return cur.fullAquas(Math.max(0, wanted(params()) - held(g, me))); }

    @Override public String status(GameState g, int me) { return held(g, me) + " of " + wanted(params()) + " isotope FTs"; }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (!ourTurn(g, me) || satisfies(g, me, params())) return out;
        String std = g.players.get(me).isoStd;
        if (std == null) out.add(ask(AcquireCardLeaf.NAME, Map.of("deck", "gw"), Boost.Strength.MID, "a GW thruster sets the iso-standard"));
        else out.add(ask(AcquireCardLeaf.NAME, Map.of("deck", "refinery", "feature", "spec=" + std), Boost.Strength.MID, "a " + std + " refinery for isotope refuels"));
        return out;
    }
}
