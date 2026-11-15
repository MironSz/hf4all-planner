package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Change 313 (expansion-19, the user's rule of 2026-11-12): what a card is worth to us on each of its sides, so the next Factory is chosen by how
 * much making our cards on their Black-Sides betters them - a little for some cards, a lot for others (a light robonaut with ISRU 0 on its
 * Black-Side is worth very much). {@link TypePlan} sums {@link #upgradeGain} over our cards a Factory type makes.
 * <p>
 * Change 315, the first step (the user's word): {@link #upgradeGain} is {@link #FLAT_GAIN} (5) for every card with both sides, so the plan counts
 * the Black-Sides a type makes; the rating below ({@link #ratedGain}) waits for the next step.
 * <p>
 * Change 314 (card-side-value): {@link #value} rates a side in VP-equivalents ({@link Currency#vp}, 1 Turn = {@code weights.turn}) by its deck's
 * role. Only the difference of the two sides is read ({@link #ratedGain}), so each role's value is "what the side gives" over a side that gives
 * nothing; the roles share one support price.
 * <pre>
 *   supports(req)   = supportVp x (gen? + reactors) + thermVp x therms        what a side needs: a card each to research, boost and fly
 *   mass(m)         = (aquas(1) + kitMassValue) x m                            the boost (1 Aqua per Mass) and the kit's flight
 *   thruster        = rocket(no engine) - rocket.estimated(side, 1 + Mass + supports x assumedSupportMass, wantedNet)
 *                     + afterburnVp x gain / steps + pivotVp x pivots + pushBonus (push) - supports(req)
 *                     the good-rocket goal's own ship rating (fuel per Burn, net thrust against the wanted net, Dry Mass, the water)
 *   robonaut        = isruStake x open(ISRU) - kitIsruValue x ISRU + platforms + etAbilityBonus x abilities - mass
 *                     + aloneVp (works with no supports) - supports(req)
 *                     + robonautThrustShare x max(0, thruster part - the reference thruster's)
 *                     open(r) = the share of the map's Sites of Hydration r or more: the Sites it can prospect (Operations.prospectOptions)
 *   refinery        = etAbilityBonus x abilities + aloneVp (no supports) - supports(req) - mass
 *   generator,
 *   reactor         = subtypeVp x support subtypes provided + mod - solarVp (solar-powered) - supports(req) - mass
 *                     mod = rocket.estimated(reference thruster) - rocket.estimated(its thrust + mod.thrust, its fuel x mod.fuelMul)
 *   radiator        = the better orientation of thermVp x therms - mass
 *   gw              = thruster (its Black-Side, its only side made: no White-Side, upgradeGain 0; the type plan weighs the GW maker type itself)
 *   anything else   = 0 (freighters, colonists, Bernals, contracts: no White-Side to better, or their worth is their own goals')
 * </pre>
 * {@code abilities}: the {@link FactoryKitGoal#ET_ABILITIES} the side has; {@code platforms}: {@code platformVp} for a raygun (it prospects
 * the Sites next to it) and for a buggy (a reroll on every Size Roll); {@code alone}: {@link FactoryKitGoal#alone} in the zone of our Bank (a
 * kit card that needs no support keeps working through the industrialization, which takes the supports, et-upgrades-01 finding 6).
 * <p>
 * Cheap: the Site shares are read once, the alone test is memoised per card, side and zone, the rest is arithmetic on the card's stats. The
 * thruster part reads the good-rocket goal's water term, so it follows the Turn's frozen purse ({@link Currency#aquas}) as the rocket does.
 * The parameters are the bundled defaults ({@link BotParams#defaults}); {@link #value(GameState, int, String, String, BotParams)} takes others.
 */
public final class CardSideValue {

    private CardSideValue() {}

    /** VP: a robonaut that can prospect every Site against one that can prospect none ({@code open}). */
    static final double ISRU_STAKE = 5.0;
    /** VP per raygun or buggy platform of a robonaut's ISRU. */
    static final double PLATFORM_VP = 0.3;
    /** VP of a kit card (robonaut, refinery) that works with no support at all. */
    static final double ALONE_VP = 1.0;
    /** VP per support card (a generator, each reactor) a side needs. */
    static final double SUPPORT_VP = 0.5;
    /** VP per therm a side needs or a radiator gives. */
    static final double THERM_VP = 0.15;
    /** VP per support subtype a generator or reactor provides (what it can support). */
    static final double SUBTYPE_VP = 0.25;
    /** VP lost by a solar-powered support (weaker the farther from the Sun). */
    static final double SOLAR_VP = 0.2;
    /** VP of an afterburn's thrust gained per fuel step it costs, and of a bonus pivot. */
    static final double AFTERBURN_VP = 0.1, PIVOT_VP = 0.05;
    /** The share counted of how much a robonaut's own thrust beats the reference thruster (it may fly the kit, but the Rocket is the ship). */
    static final double ROBONAUT_THRUST_SHARE = 0.5;
    /** The reference thruster a support's movement modifier is rated on: thrust 4, 3 fuel per Burn, Mass 1 (a typical reactor thruster). */
    static final int REF_THRUST = 4, REF_MASS = 1;
    static final double REF_FUEL = 3;

    /** The decks this rates; any other gives 0. */
    static final List<String> RATED = List.of("thruster", "gw", "robonaut", "refinery", "generator", "reactor", "radiator");

    /** The card's worth to player {@code me} on {@code side} ("w" White, "b" Black, "p" Purple) in VP-equivalents; 0 for a side the card lacks. */
    public static double value(GameState g, int me, String cardId, String side) { return value(g, me, cardId, side, Defaults.PARAMS); }

    /** {@link #value(GameState, int, String, String)} with these parameters. */
    public static double value(GameState g, int me, String cardId, String side, BotParams params) {
        CardDb.CardDef def = GameData.get().cards.def(cardId);
        CardDb.CardSide raw = def == null ? null : switch (side) { // not def.side: it reads a card's front for "w" (a GW's Black-Side)
            case "w" -> def.w;
            case "b" -> def.b;
            case "p" -> def.p;
            default -> null;
        };
        if (raw == null) return 0;
        String deck = GameData.get().cards.deckOf(cardId);
        if (!RATED.contains(deck)) return 0;
        Rater r = new Rater(g, me, params);
        CardStats s = Cards.sideStats(cardId, side);
        return switch (deck) {
            case "thruster", "gw" -> r.thruster(raw, s) - r.supports(s);
            case "robonaut" -> r.robonaut(raw, s, cardId, side);
            case "refinery" -> r.refinery(s, cardId, side);
            case "generator", "reactor" -> r.support(s);
            case "radiator" -> r.radiator(s);
            default -> 0;
        };
    }

    /**
     * Change 315 (the user's word, 2026-11-12: "all values equal, 5, in the first step"): what the type plan reads of making the card on its
     * Black-Side - {@link #FLAT_GAIN} for every card with a White- and a Black-Side, 0 for one with no White-Side (GW, Freighter, robot Colonist)
     * or no Black-Side. The role-based gain ({@link #ratedGain}) is the next step; it is kept and tested, not read.
     */
    public static double upgradeGain(GameState g, int me, String cardId) {
        CardDb.CardDef def = GameData.get().cards.def(cardId);
        if (def == null || def.b == null || def.w == null) return 0;
        return FLAT_GAIN;
    }

    /** The first step's gain of every upgradable card ({@link #upgradeGain}), VP-equivalents. */
    public static final double FLAT_GAIN = 5.0;

    /** The role-based gain (change 314, the next step): {@code value(b) - value(w)}, never below 0; 0 for a card without both sides. */
    public static double ratedGain(GameState g, int me, String cardId) {
        CardDb.CardDef def = GameData.get().cards.def(cardId);
        if (def == null || def.b == null || def.w == null) return 0;
        return Math.max(0, value(g, me, cardId, "b") - value(g, me, cardId, "w"));
    }

    /* ---------------------------------------------------------------- the roles */

    private static final class Rater {
        final GameState g;
        final int me;
        final BotParams params;
        final Currency cur;
        final GoodRocketGoal rocket;

        Rater(GameState g, int me, BotParams params) {
            this.g = g;
            this.me = me;
            this.params = params;
            this.cur = params == Defaults.PARAMS ? Defaults.CUR : new Currency(params);
            this.rocket = params == Defaults.PARAMS ? Defaults.ROCKET : new GoodRocketGoal(params);
        }

        /** The supports a side needs, as their price. */
        double supports(CardStats s) { return cur.vp(SUPPORT_VP * supportCount(s) + THERM_VP * s.reqTherms()); }

        int supportCount(CardStats s) { return (s.hasReq("gen") ? 1 : 0) + (s.hasReq("reactor") ? s.reqReactors() : 0); }

        double mass(int m) { return (cur.fullAquas(1) + cur.vp(params.factoryNetwork.kitMassValue)) * m; }

        /** The thruster part of a side (no supports' price): the good-rocket goal's rating of a ship on it against no engine, and its extras. */
        double thruster(CardDb.CardSide side, CardStats s) {
            if (s.thrust == null) return 0;
            double net = rocket.wantedNet(g);
            int dry = 1 + s.massOr0() + supportCount(s) * params.goodRocket.assumedSupportMass;
            double v = rocket.quality((RocketKit.EngineInfo) null, net) - rocket.estimated(side, dry, net);
            CardDb.Thrust t = s.thrust;
            if (t.ab != null && t.ab > 0) v += cur.vp(AFTERBURN_VP * (t.abGain == null ? 1 : t.abGain) / t.ab);
            if (t.pivots != null) v += cur.vp(PIVOT_VP * t.pivots);
            if (Boolean.TRUE.equals(t.push)) v += cur.vp(params.goodRocket.pushBonus);
            return v;
        }

        double robonaut(CardDb.CardSide side, CardStats s, String cardId, String sideKey) {
            double v = -supports(s) - mass(s.massOr0()) + abilities(s);
            if (s.isru != null) {
                int r = s.isru.r;
                v += cur.vp(ISRU_STAKE * open(r) - params.factoryNetwork.kitIsruValue * r);
                List<String> k = Cards.platforms(s.isru);
                if (k.contains("raygun")) v += cur.vp(PLATFORM_VP);
                if (k.contains("buggy")) v += cur.vp(PLATFORM_VP);
            }
            if (alone(cardId, sideKey, "robonaut")) v += cur.vp(ALONE_VP);
            if (s.thrust == null) return v;
            double net = rocket.wantedNet(g);
            double reference = rocket.quality((RocketKit.EngineInfo) null, net) - rocket.estimated(ref(REF_THRUST, REF_FUEL), 1 + REF_MASS + params.goodRocket.assumedSupportMass, net);
            return v + ROBONAUT_THRUST_SHARE * Math.max(0, thruster(side, s) - reference);
        }

        double refinery(CardStats s, String cardId, String sideKey) {
            return abilities(s) + (alone(cardId, sideKey, "refinery") ? cur.vp(ALONE_VP) : 0) - supports(s) - mass(s.massOr0());
        }

        /** A generator or reactor: what it supports, its movement modifier, solar power, its own needs and its Mass. */
        double support(CardStats s) {
            int subtypes = 0;
            if (s.prov != null) subtypes += (s.prov.gen == null ? 0 : s.prov.gen.size()) + (s.prov.reactor == null ? 0 : s.prov.reactor.size());
            double v = cur.vp(SUBTYPE_VP * subtypes) - supports(s) - mass(s.massOr0());
            boolean solar = s.isSolar() || (s.mod != null && Boolean.TRUE.equals(s.mod.solar));
            if (solar) v -= cur.vp(SOLAR_VP);
            if (s.mod != null && (s.mod.thrust != null || s.mod.fuelMul != null)) {
                double net = rocket.wantedNet(g);
                int dry = 1 + REF_MASS + params.goodRocket.assumedSupportMass;
                int t = REF_THRUST + (s.mod.thrust == null ? 0 : s.mod.thrust);
                double f = REF_FUEL * (s.mod.fuelMul == null ? 1 : s.mod.fuelMul);
                v += rocket.estimated(ref(REF_THRUST, REF_FUEL), dry, net) - rocket.estimated(ref(Math.max(0, t), f), dry, net);
            }
            return v;
        }

        /** A radiator: the better of its heavy and light orientations, the therms it gives against its Mass. */
        double radiator(CardStats s) {
            double heavy = cur.vp(THERM_VP * (s.therms == null ? 0 : s.therms)) - mass(s.massOr0());
            if (s.light == null) return heavy;
            double light = cur.vp(THERM_VP * (s.light.therms == null ? 0 : s.light.therms)) - mass(s.light.mass == null ? 0 : s.light.mass);
            return Math.max(heavy, light);
        }

        /** {@code etAbilityBonus} per {@link FactoryKitGoal#ET_ABILITIES} ability of the side. */
        double abilities(CardStats s) {
            if (s.ab == null) return 0;
            int n = 0;
            for (String k : FactoryKitGoal.ET_ABILITIES) if (s.ab.has(k)) n++;
            return cur.vp(params.factoryNetwork.etAbilityBonus * n);
        }

        boolean alone(String cardId, String side, String deck) {
            String zone = GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me)));
            return ALONE.computeIfAbsent(cardId + ":" + side + ":" + zone, k -> FactoryKitGoal.alone(cardId, side, deck, zone));
        }
    }

    /** A reference thruster side of this thrust and fuel per Burn ({@link Rater#support}). */
    private static CardDb.CardSide ref(int thrust, double fuel) {
        CardDb.CardSide side = new CardDb.CardSide();
        side.thrust = new CardDb.Thrust();
        side.thrust.t = thrust;
        side.thrust.f = fuel;
        return side;
    }

    /* ---------------------------------------------------------------- the Sites an ISRU opens */

    private static final Map<String, Boolean> ALONE = new ConcurrentHashMap<>();
    private static volatile double[] OPEN;

    /** The share of the map's Sites whose Hydration is {@code isru} or more (1 for ISRU 0 or less): what a robonaut of that ISRU can prospect. */
    static double open(int isru) {
        double[] o = OPEN;
        if (o == null) {
            int max = 0, n = 0;
            int[] count = new int[16];
            for (GameMap.Node node : GameData.get().map.nodes().values()) {
                if (!node.isSite()) continue;
                int w = Math.max(0, Math.min(15, node.water));
                count[w]++;
                n++;
                max = Math.max(max, w);
            }
            o = new double[max + 2];
            int atLeast = 0;
            for (int w = max + 1; w >= 0; w--) {
                if (w <= max) atLeast += count[w];
                o[w] = n == 0 ? 0 : atLeast / (double) n;
            }
            OPEN = o;
        }
        if (isru <= 0) return 1;
        return isru >= o.length ? 0 : o[isru];
    }

    /**
     * The bundled parameters, read once - with the ship rated the old way (SQ-11, {@link BotParams.GoodRocket#legacyShip}): Q per flying Turn is
     * an order of magnitude smaller than the old view, and every game of the A/B that turned Q on rated the card sides on the old scale.
     */
    private static final class Defaults {
        static final BotParams PARAMS = BotParams.GoodRocket.legacyShip(BotParams.defaults());
        static final Currency CUR = new Currency(PARAMS);
        static final GoodRocketGoal ROCKET = new GoodRocketGoal(PARAMS);
    }
}
