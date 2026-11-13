package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Site;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * TEMPORARY (change 113, the user's request of 2026-11-08; change 291, the user's decision of 2026-11-12, EXP-13: only once a GW/TW thruster
 * of ours is Operational): two Factories of ours near Saturn, on the Sites of the Saturn zone below the Kreutz
 * Sungrazer on the map (the moons, Titan and the Aerostat; the Kreutz itself and the two Sites above it are not counted), so the bot has a clear
 * reason to build a very efficient GW/TW thruster: Saturn is a far zone (solar -4), its Sites are of the D, S, M and H types where the GW cards are
 * made and promoted.
 * <pre>
 *   active     = Module 1, a Rocket, a GW/TW thruster of ours Operational, fewer than {@link #TARGET} such Factories of ours
 *   importance = {@link #PRIORITY}
 *   distance   = vp({@link #FACTORY_VALUE}) per Factory still missing
 * </pre>
 * Before the GW is Operational the goal asks nothing: the network takes the near Factories first, as in the ideal game, and the GW is gw-tw's
 * own goals' (seeds 24236 g81 P0 Y44 and 67768 g80 P0 Y31: the Saturn want and rank bonus took the kit 4-5 Turns past a Hohmann Site, 10-16
 * years per Factory, with no GW in sight).
 * Boosts: {@code promotions} (its TW Purple-Side), {@code factory-network[saturn=yes]}
 * (the network's site map raises these Sites' want, {@link #siteBonus}, and its rank bonus, {@link #RANK_BONUS}). The constants live here, not in
 * {@code bot-params.json}: the goal is a temporary one.
 */
public final class SaturnFactoriesGoal implements Goal {

    public static final String ID = "saturn-factories";

    /** The Saturn Sites below the Kreutz Sungrazer (619) on the map (map.js y > 0.562): every Saturn Site but the Kreutz, Okyrhoe and Echedus. */
    public static final Set<String> SITES = Set.of("626", "624", "1116", "620", "1117", "625", "1214", "631", "1138", "1210", "1205", "660", "1201",
            "634", "639", "1147", "1187", "1148", "1188", "640", "658", "1149", "641", "1150", "644", "653");

    static final int TARGET = 2;
    static final double PRIORITY = 0.7;
    static final double FACTORY_VALUE = 4.0;
    /** The want factor of these Sites in the network's site map: {@code 1 + SITE_BONUS}, {@code 1 + 2 x SITE_BONUS} for the type of our GW's Black-Side or dome. */
    static final double SITE_BONUS = 1.0;
    /** The rank bonus (VP) of these Sites among the network's candidates: a less wanted Site ranks as if it cost up to this much more. */
    static final double RANK_BONUS = 1.5;

    private final Currency cur;
    private final BotParams params;

    public SaturnFactoriesGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public Set<String> boostsTo() { return Set.of(PromotionsGoal.ID, FactoryNetworkGoal.ID); }

    /** Our Factories on {@link #SITES}. */
    static int factories(GameState g, int me) {
        int n = 0;
        for (String id : SITES) {
            Site s = g.sites.get(id);
            if (s != null && s.factory && s.claim != null && s.claim == me) n++;
        }
        return n;
    }

    /** A GW/TW thruster of ours Operational in its stack. */
    static boolean engine(GameState g, int me) { return GwRocketGoal.operational(g, me); }

    @Override public boolean active(GameState g, int me) {
        return StateOps.hasModule(g, "m1") && g.players.get(me).stacks.rocket != null && factories(g, me) < TARGET && engine(g, me); // change 291
    }

    @Override public double importance(GameState g, int me) { return PRIORITY; }

    @Override public double distance(GameState g, int me) {
        return cur.vp(FACTORY_VALUE * Math.max(0, TARGET - factories(g, me)));
    }

    @Override public String status(GameState g, int me) {
        return factories(g, me) + " of " + TARGET + " Factories near Saturn" + (engine(g, me) ? ", a GW/TW thruster Operational" : ", no GW/TW thruster Operational");
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        out.add(Asks.to(this, params, PromotionsGoal.ID, Map.of(), "the TW thruster for the Factories near Saturn"));
        out.add(Asks.to(this, params, FactoryNetworkGoal.ID, Map.of("saturn", "yes"), "a Factory near Saturn"));
        return out;
    }

    /** The want factor of Site {@code id} for the network while the goal asks: see {@link #SITE_BONUS}; 0 for any other Site. */
    static double siteBonus(GameState g, int me, String id) {
        if (!SITES.contains(id)) return 0;
        String spec = GameData.get().map.node(id).spec;
        return SITE_BONUS * (spec != null && gwTypes(g, me).contains(spec) ? 2 : 1);
    }

    /** The types of our GW card's Black-Side (where it is made) and dome (where it promotes), in the Hand or in space. */
    static Set<String> gwTypes(GameState g, int me) {
        Set<String> out = new java.util.HashSet<>();
        String id = GwRocketGoal.gwInHand(g, me);
        if (id != null && GwRocketGoal.makers(g, me, id).isEmpty() && GwRocketGoal.gwReachable(g, me)) id = null; // change 317: a GW researched to sell
        if (id == null && GwRocketGoal.gwCard(g, me) != null) id = GwRocketGoal.gwCard(g, me).id;
        if (id == null) return out;
        var b = com.hf4all.game.engine.Cards.sideStats(id, "b");
        if (b.spec != null) out.add(b.spec);
        if (b.dome != null && b.dome.spec != null) out.add(b.dome.spec);
        return out;
    }
}
