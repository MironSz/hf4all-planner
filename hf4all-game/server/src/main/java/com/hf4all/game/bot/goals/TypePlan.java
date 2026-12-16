package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Change 313 (expansion-19, the user's rule of 2026-11-12): the type plan - one shared score of the Factory types, so the Factory we go for and the
 * cards we buy follow the same type. A Factory is never built to have one: its type is worth what it lets us make on Black-Sides (ET production:
 * the kit, the Rocket, supports), whether it makes or promotes our GW thruster, and how easily a Site of it is founded. The fixed side leads (Sites,
 * Factories), the flexible side follows (cards are bought, sold and cycled): before the first Factory the decks and the Sites decide, after it
 * the cards we own (a type we already have adds no new Black-Sides).
 * <pre>
 *   score(T) = 0 for a type of ours, else
 *              gain(T)                         the ship's gain by our cards made at T (GoodRocketGoal.blackUpgradeGains)
 *            + kitPull(T)                      the kit's robonaut / refinery made at T (FactoryKitGoal.blackTypePull)
 *            + planCardWeight x our cards whose Black-Side T makes (Hand and map, not on it)
 *            + the sum of their CardSideValue.upgradeGain (Black-Side value - White-Side value; a placeholder, 0 for now)
 *            + planDeckWeight x the deck cards whose Black-Side T makes
 *            + GW: planGwMaker (our GW's Black-Side type) + planGwDome (its dome's type); with no GW of ours planGwDeck per GW deck card
 *            - planSiteCost x (1 - ease(T))   ease: the best open T Site's Size / 6, Hydration for our robonaut, a far zone without a good rocket
 *   target  = the best type; the previous one stays until another beats it by planMargin
 * </pre>
 * Readers: FactoryNetworkGoal (the wanted type), the GW choice (gw-tw), research and buying (et-rocket) - through {@link #target}.
 */
public final class TypePlan {

    private TypePlan() {}

    public static final List<String> TYPES = List.of("C", "M", "V", "S", "D", "H");

    /** The decks whose Black-Sides a Factory makes (I8). */
    static final List<String> DECKS = List.of("thruster", "robonaut", "refinery", "generator", "reactor", "radiator", "gw");

    /** score(T) per type with an open Site of it (a type with none is absent); memoised per position. */
    public static Map<String, Double> scores(GameState g, int me, GoalContext ctx, BotParams params) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("typePlan", me, RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), FactoryNetworkGoal.claimsSignature(g), deckSignature(g));
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") Map<String, Double> hit = (Map<String, Double>) m.get(mk);
            return hit;
        }
        BotParams.FactoryNetwork fp = params.factoryNetwork;
        Map<String, Double> gains = new LinkedHashMap<>();
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof GoodRocketGoal rg && rg.params().isEmpty()) gains = rg.blackUpgradeGains(g, me);
        // SQ-03: with the ship quality per flying Turn (goodRocket.qPerTurn) the ship's gain is a Turn's - scaled to the horizon's VP by
        // planShipGainScale, against the cards' flat upgradeGain (the D scenario: Re Solar Moth 3/4 -> Colliding Beam 3/0.1 read 0.8 and lost
        // to four small M Black-Sides at 5 each).
        if (fp.planShipGainScale != 1) { Map<String, Double> sc = new LinkedHashMap<>(); for (var e : gains.entrySet()) sc.put(e.getKey(), e.getValue() * fp.planShipGainScale); gains = sc; }
        Map<String, Double> kitPull = FactoryKitGoal.blackTypePull(g, me, ctx, fp.kitBlackTypeBonus);
        Map<String, Integer> ownCards = new LinkedHashMap<>(), deckCards = new LinkedHashMap<>();
        Map<String, Double> upgrade = new LinkedHashMap<>();
        for (String id : ownedIds(g, me)) {
            String t = blackSpec(id);
            if (t == null) continue;
            ownCards.merge(t, 1, Integer::sum);
            upgrade.merge(t, CardSideValue.upgradeGain(g, me, id), Double::sum);
        }
        for (String deck : DECKS) for (String id : g.decks.getOrDefault(deck, List.of())) { String t = blackSpec(id); if (t != null) deckCards.merge(t, 1, Integer::sum); }
        Map<String, Double> ease = ease(g, me, ctx, params);
        Map<String, Double> gw = gwValue(g, me, params, ease);
        // FW-09: our second Bernal's dome type, while no Factory of ours of it (its anchoring that promotes it needs one) - the Factory that comes
        // first for the Dirtside project (the user's model of 2026-11-13: the Factory built before, or as part of it).
        String dirtDome = null;
        if (fp.planDirtsideDome > 0 && ctx != null)
            for (Goal goal : ctx.goals()) if (goal instanceof DirtsideBernalGoal d && d.active(g, me)) {
                com.hf4all.game.data.CardDb.Dome dome = d.secondDome(g, me);
                if (dome != null && "spectral".equals(dome.k) && dome.spec != null && FactoryNetworkGoal.ownsFactory(g, me, dome.spec) == null) dirtDome = dome.spec;
            }
        String gwDome = gwDomeNeed(g, me, params); // GT-11
        Map<String, Double> out = new LinkedHashMap<>();
        StringBuilder why = new StringBuilder();
        for (String t : TYPES) {
            if (!ease.containsKey(t)) continue;
            double s = -fp.planSiteCost * (1 - ease.get(t));
            if (FactoryNetworkGoal.ownsFactory(g, me, t) == null) {
                double up = gains.getOrDefault(t, 0.0) + kitPull.getOrDefault(t, 0.0) + fp.planCardWeight * ownCards.getOrDefault(t, 0) + upgrade.getOrDefault(t, 0.0) + fp.planDeckWeight * deckCards.getOrDefault(t, 0);
                double gwPart = gw.getOrDefault(t, 0.0);
                // FW-08 (the user's rule of thumb, 2026-11-13): the first Factory (or the first two) serves the Rocket's and the kit's upgrades,
                // the later ones the Operational GW (its maker, supports, dome) - each part weighed by the Factory's ordinal.
                if (fp.planOrdinal) {
                    boolean early = FactoryNetworkGoal.factories(g, me) < fp.planUpgradeFactories;
                    up *= early ? 1.0 : fp.planUpgradeLate;
                    gwPart *= early ? fp.planGwEarly : fp.planGwLate;
                }
                s += up + gwPart + (t.equals(dirtDome) ? fp.planDirtsideDome : 0) + (t.equals(gwDome) ? fp.planGwDomeOp : 0);
                why.append(String.format(java.util.Locale.ROOT, " %s: site %.1f ship %.1f kit %.1f own %d upgrade %.1f deck %d gw %.1f%s;", t, -fp.planSiteCost * (1 - ease.get(t)),
                        gains.getOrDefault(t, 0.0), kitPull.getOrDefault(t, 0.0), ownCards.getOrDefault(t, 0), upgrade.getOrDefault(t, 0.0), deckCards.getOrDefault(t, 0), gwPart,
                        t.equals(gwDome) ? String.format(java.util.Locale.ROOT, " gw-dome %.1f", fp.planGwDomeOp) : ""));
            }
            out.put(t, s);
        }
        if (m != null) { m.put(mk, out); m.put(List.of("typePlanWhy", mk), why.toString()); }
        LAST_WHY.set(why.toString());
        return out;
    }

    /**
     * GT-11: the spectral type of our GW's promotion dome while the GW is in space on its Black-Side, no Factory of ours is of that type and
     * {@code planGwDomeOpYears} or more years are left; null otherwise (or with {@code planGwDomeOp} off).
     */
    static String gwDomeNeed(GameState g, int me, BotParams params) {
        if (params.factoryNetwork.planGwDomeOp <= 0 || com.hf4all.game.bot.Currency.yearsLeft(g) < params.factoryNetwork.planGwDomeOpYears) return null;
        CardInst gw = GwRocketGoal.gwCard(g, me);
        if (gw == null || !"b".equals(gw.side)) return null;
        CardDb.Dome dome = Promotion.domeOf(gw);
        if (dome == null || !"spectral".equals(dome.k) || dome.spec == null || !TYPES.contains(dome.spec)) return null;
        return FactoryNetworkGoal.ownsFactory(g, me, dome.spec) == null ? dome.spec : null;
    }

    /** The parts of the last {@link #scores} computed on this thread (for the log). */
    static final ThreadLocal<String> LAST_WHY = new ThreadLocal<>();

    /** The parts of each type's score for this position, for the log ("" before {@link #scores} ran). */
    public static String why(GameState g, int me, GoalContext ctx, BotParams params) {
        scores(g, me, ctx, params);
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("typePlan", me, RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), FactoryNetworkGoal.claimsSignature(g), deckSignature(g));
        Object w = m == null ? null : m.get(List.of("typePlanWhy", mk));
        return w != null ? (String) w : String.valueOf(LAST_WHY.get());
    }

    /** The plan's type: the best score, the previous plan kept unless another beats it by planMargin; null with no open Site. */
    public static String choose(Map<String, Double> scores, String previous, double margin) {
        String best = null;
        for (Map.Entry<String, Double> e : scores.entrySet()) if (best == null || e.getValue() > scores.get(best) + 1e-9) best = e.getKey();
        if (best == null || previous == null || !scores.containsKey(previous)) return best;
        return scores.get(best) > scores.get(previous) + margin ? best : previous;
    }

    /**
     * The plan's type for this position (the shared reader): the factory network's plan, with its remembered type for the hysteresis; without
     * a factory network the best score.
     */
    public static String target(GameState g, int me, GoalContext ctx) {
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof FactoryNetworkGoal fn) return fn.planType(g, me);
        return ctx == null ? null : choose(scores(g, me, ctx, ctx.params()), null, 0);
    }

    /** The cards of ours a Factory could make on their Black-Sides: the Hand (no contracts) and our stacks' cards on another side. */
    static List<String> ownedIds(GameState g, int me) {
        Player p = g.players.get(me);
        List<String> out = new ArrayList<>();
        for (String id : p.hand) if (!com.hf4all.game.engine.Contracts.isContract(id)) out.add(id);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (c.crew == null && c.id != null && !"b".equals(c.side) && !"p".equals(c.side) && !Promotion.isPromoted(c) && !com.hf4all.game.engine.Contracts.isContractCard(c)) out.add(c.id);
        }
        return out;
    }

    /**
     * SQ-02 (the user's order of 2026-11-13): our cards (the Hand, our stacks off their Black-Side) that a Factory of {@code type} makes on their
     * Black-Side - the upgrades a Factory of that type brings within reach.
     */
    public static int upgradeable(GameState g, int me, String type) {
        if (type == null) return 0;
        int n = 0;
        for (String id : ownedIds(g, me)) if (type.equals(blackSpec(id))) n++;
        return n;
    }

    /** The spectral type of a card's Black-Side, or null (none, or no type). */
    static String blackSpec(String id) {
        CardDb.CardDef def = GameData.get().cards.def(id);
        if (def == null || def.b == null || def.b.spec == null || "ANY".equals(def.b.spec)) return null;
        return TYPES.contains(def.b.spec) ? def.b.spec : null;
    }

    /**
     * A GW card in the Hand pulls the plan to its maker's type only while a Site of that type is this easy ({@link #ease}): a GW drawn to sell
     * (gw-tw's cycle toward a GW our types make) must not pull the plan to its own type before it is sold, or the plan would hold it.
     */
    static final double GW_HAND_EASE = 0.3;

    /** The GW's pull: our GW cards' maker (Black-Side) and dome types, or with none the GW deck's makers. */
    public static Map<String, Double> gwValue(GameState g, int me, BotParams params) { return gwValue(g, me, params, null); }

    static Map<String, Double> gwValue(GameState g, int me, BotParams params, Map<String, Double> ease) {
        Map<String, Double> out = new LinkedHashMap<>();
        Player p = g.players.get(me);
        List<CardInst> ours = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (!Isotope.DECK.equals(GameData.get().cards.deckOf(id))) continue;
            String maker = blackSpec(id);
            if (ease != null && (maker == null || ease.getOrDefault(maker, 0.0) < GW_HAND_EASE)) continue; // change 313 (gw-tw): no pull from a GW with no easy Site of its maker
            ours.add(CardInst.patent(id, "w", 870000 + i));
        }
        for (String k : StateOps.STACKS) { Stack s = p.stacks.get(k); if (s != null) for (CardInst c : s.cards) if (Isotope.isGw(c) && !Promotion.isPromoted(c)) ours.add(c); }
        if (ours.isEmpty()) {
            Map<String, Double> pair = new LinkedHashMap<>();
            boolean pairs = params.factoryNetwork.planGwPair > 0 && com.hf4all.game.bot.Currency.yearsLeft(g) >= params.factoryNetwork.planGwPairYears;
            for (String id : g.decks.getOrDefault(Isotope.DECK, List.of())) {
                String t = blackSpec(id);
                if (t == null) continue;
                out.merge(t, params.factoryNetwork.planGwDeck, Double::sum);
                // GT-19: a Factory of T makes this card and it is promoted there or at a Factory of ours - the GW and its TW from one new type
                CardDb.CardSide b = GameData.get().cards.def(id).b;
                String dome = b != null && b.dome != null && "spectral".equals(b.dome.k) ? b.dome.spec : null;
                if (pairs && dome != null && (dome.equals(t) || FactoryNetworkGoal.ownsFactory(g, me, dome) != null)) pair.merge(t, params.factoryNetwork.planGwPair, Math::max);
            }
            for (var e : pair.entrySet()) out.merge(e.getKey(), e.getValue(), Double::sum);
            // GT-19b: no Factory of ours makes any card of the GW deck (the GW project closed) - every type that makes one is pulled
            boolean need = params.factoryNetwork.planGwNeed > 0 && com.hf4all.game.bot.Currency.yearsLeft(g) >= params.factoryNetwork.planGwPairYears;
            if (need) for (String id : g.decks.getOrDefault(Isotope.DECK, List.of())) { String t = blackSpec(id); if (t != null && FactoryNetworkGoal.ownsFactory(g, me, t) != null) need = false; }
            if (need) {
                java.util.Set<String> makers = new java.util.HashSet<>();
                for (String id : g.decks.getOrDefault(Isotope.DECK, List.of())) { String t = blackSpec(id); if (t != null) makers.add(t); }
                for (String t : makers) out.merge(t, params.factoryNetwork.planGwNeed, Double::sum);
            }
            return out;
        }
        for (CardInst c : ours) {
            String maker = blackSpec(c.id);
            if (maker != null && !"b".equals(c.side)) out.merge(maker, params.factoryNetwork.planGwMaker, Math::max);
            CardDb.CardSide b = GameData.get().cards.def(c.id).b;
            double domePull = ("b".equals(c.side) && params.factoryNetwork.planGwDome >= 5.0)
                    ? params.factoryNetwork.planGwDome * 2.5 : params.factoryNetwork.planGwDome;
            if (b != null && b.dome != null && "spectral".equals(b.dome.k) && TYPES.contains(b.dome.spec)) out.merge(b.dome.spec, domePull, Double::sum);
        }
        return out;
    }

    /**
     * Change 332 (expansion-21): the far zones' share of a Site's ease whatever the rocket - each try there is a long trip. Seed 92495 (loop g107)
     * P0: the plan held D from Y16; D's best Site inside Jupiter is Size 3, so the kit tried Hektor, the Hektor moonlet and Aeneas, all Busted
     * (Y27-Y40), and the first Factory came in Y75. Every type had an ease of 1 (a Size-6 Site somewhere far out), so the Site term never told
     * the types apart.
     */
    static final Map<String, Double> ZONE_EASE = Map.of("jupiter", 0.5, "saturn", 0.4, "uranus", 0.3, "neptune", 0.25);

    /** Per type, the ease of its best open Site in [0, 1]: its Size / 6, our robonaut's Hydration, a far zone without a good rocket. */
    static Map<String, Double> ease(GameState g, int me, GoalContext ctx, BotParams params) {
        Player p = g.players.get(me);
        int bestIsru = 99;
        for (CardInst r : RobonautGoal.robonauts(g, me, 99)) { var st = Cards.stats(r); if (st.isru != null) bestIsru = Math.min(bestIsru, st.isru.r); }
        int net = 0;
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof GoodRocketGoal rg && rg.params().isEmpty()) net = rg.bestNet(g, me);
        double far = params.siteMap.wZone + (1 - params.siteMap.wZone) * Math.min(1, net / (double) Math.max(1, params.goodRocket.targetNet));
        Map<String, Double> out = new LinkedHashMap<>();
        for (GameMap.Node n : GameData.get().map.sites()) {
            if (n.spec == null || !TYPES.contains(n.spec)) continue;
            Site site = g.sites.get(n.id);
            if (site != null && (site.busted || (site.claim != null && site.claim != me)) || Sungrazer.node().equals(n.id)) continue;
            if (Operations.isLuna(n.id) && g.firstPlayer != me) continue;
            double e = Math.min(1, n.size / 6.0);
            if (bestIsru < 99 && Operations.siteWater(g, p, n.id) < bestIsru) e *= 0.5;
            if (FactoryNetworkGoal.FAR.contains(n.z)) e *= far * ZONE_EASE.getOrDefault(n.z, 1.0); // change 332: a far zone is a long trip with any rocket
            out.merge(n.spec, e, Math::max);
        }
        return out;
    }

    private static Object deckSignature(GameState g) {
        List<Integer> sizes = new ArrayList<>();
        for (String d : DECKS) sizes.add(g.decks.getOrDefault(d, List.of()).size());
        return sizes;
    }
}
