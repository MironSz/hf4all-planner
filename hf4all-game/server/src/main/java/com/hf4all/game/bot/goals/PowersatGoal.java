package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Powersat (BOT-KONCEPCJA-3, section 8.6, layer 1; Module 1): a solar-powered engine of ours (a Solar-Powered card in the Crew's
 * Rocket) wants Factories where a Powersat beams ({@link FactoryNetworkGoal#powersatSites}).
 * <pre>
 *   importance = powersatGoal.priority / the Rocket's net thrust          (a weak solar engine wants it most)
 *   distance   = vp(powersatGoal.value) until a Factory of ours stands in a Powersat zone
 * </pre>
 * Its one boost is the site map's factor: {@code factory-network[powersat=yes]} (the network applies {@code siteMap.wPowersat}).
 */
public final class PowersatGoal implements Goal {

    public static final String ID = "powersat";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public PowersatGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }
    @Override public Set<String> boostsTo() { return Set.of(FactoryNetworkGoal.ID); }

    /** The Rocket's net thrust when a Solar-Powered card is in it, else 0. */
    int solarNet(GameState g, int me) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || r.cards.stream().noneMatch(c -> c.crew == null && Cards.stats(c).isSolar())) return 0;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        return ship == null ? 1 : Math.max(1, ship.engine().net());
    }

    private static boolean factoryInZone(GameState g, int me) {
        for (String s : FreighterGoal.factories(g, me)) if (FactoryNetworkGoal.POWERSAT_ZONES.contains(GameData.get().map.node(s).z)) return true;
        return false;
    }

    @Override public boolean active(GameState g, int me) { return StateOps.hasModule(g, "m1") && solarNet(g, me) > 0 && !factoryInZone(g, me); }

    @Override public double importance(GameState g, int me) {
        int net = solarNet(g, me);
        return net <= 0 ? 0 : params.powersatGoal.priority / net;
    }

    @Override public double distance(GameState g, int me) { return factoryInZone(g, me) ? 0 : cur.vp(params.powersatGoal.value); }

    @Override public String status(GameState g, int me) { return "solar net " + solarNet(g, me); }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        return List.of(Asks.to(this, params, FactoryNetworkGoal.ID, Map.of("powersat", "yes"), "Factories where the Powersat beams"));
    }
}
