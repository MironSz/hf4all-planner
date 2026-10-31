package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Isobank;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A GW rocket (BOT-KONCEPCJA-3, section 8.6, layer 1; Module 1): active while a GW thruster is in the deck and we have an isotope
 * source - the isobank, isotope FTs of ours - or an H Factory (the isotopes' type).
 * <pre>
 *   importance = gwRocket.priority
 *   distance   = vp(gwRocket.stageValue) over the stages not done: card (a GW thruster owned), isotopes (gwRocket.isotopes FTs held)
 * </pre>
 * Boosts: {@code good-rocket[gw=yes]} HIGH, {@code isotopes[n]} MID, {@code factory-network[type=H]} LOW.
 */
public final class GwRocketGoal implements Goal {

    public static final String ID = "gw-rocket";
    public static final List<String> STAGES = List.of("card", "isotopes");

    private final BotParams params;
    private final Currency cur;

    public GwRocketGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public Set<String> boostsTo() { return Set.of(GoodRocketGoal.NAME, IsotopesGoal.NAME, FactoryNetworkGoal.ID); }

    private static boolean hFactory(GameState g, int me) {
        for (String s : FreighterGoal.factories(g, me)) if ("H".equals(GameData.get().map.node(s).spec)) return true;
        return false;
    }

    @Override public boolean active(GameState g, int me) {
        if (!StateOps.hasModule(g, "m1")) return false;
        List<String> deck = g.decks.get("gw");
        boolean inDeck = deck != null && !deck.isEmpty();
        return (inDeck || GoodRocketGoal.ownsGw(g, me)) && (Isobank.on(g) || IsotopesGoal.held(g, me) > 0 || hFactory(g, me));
    }

    @Override public double importance(GameState g, int me) { return params.gwRocket.priority; }

    /** The stages not done ({@link #STAGES}). */
    public List<String> stagesLeft(GameState g, int me) {
        List<String> out = new ArrayList<>();
        if (!GoodRocketGoal.ownsGw(g, me)) out.add("card");
        if (IsotopesGoal.held(g, me) < params.gwRocket.isotopes) out.add("isotopes");
        return out;
    }

    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (String s : stagesLeft(g, me)) d += cur.vp(params.gwRocket.stage(s));
        return d;
    }

    @Override public String status(GameState g, int me) { return "left " + stagesLeft(g, me); }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        out.add(Asks.to(this, params, GoodRocketGoal.NAME, Map.of("gw", "yes"), "a GW thruster"));
        out.add(Asks.to(this, params, IsotopesGoal.NAME, Map.of("n", String.valueOf(params.gwRocket.isotopes)), "isotopes for the GW thruster"));
        if (!hFactory(g, me)) out.add(Asks.to(this, params, FactoryNetworkGoal.ID, Map.of("type", "H"), "an H Factory for the isotopes"));
        return out;
    }
}
