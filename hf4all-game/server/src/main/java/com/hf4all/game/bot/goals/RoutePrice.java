package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BeltRisk;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * What a route of a ship costs, in Turns: mainly the time it takes to get the water it burns, plus the risk. The one price that
 * chooses a Rocket's route and goes into the goals' distances ({@code Currency.turns} of it):
 * <pre>
 *   price = routePrice.flightTurn x Turns flown
 *         + water burnt / water per Turn (bought at a Bank: times the purse's share, {@link Currency#frozenShare})
 *         + Aquas for FINAO (1 Aqua = 1 Turn, times the purse's share)
 *         + (P(belt loss) + P(flare loss) + P(stranded by a flyby Glitch Roll, a glitched ship)) x (the whole ship's mass x routePrice.riskMass + its black and purple cards x routePrice.riskRareCard)
 * </pre>
 * P(flare loss) (change 130): every Turn of the route followed by a red-season Event Roll - a Solar Flare on 5 or 6 of its d6 ({@link #FLARE_CHANCE}), its CME Roll sets
 * what it takes (K2d, {@code Events.solarFlare}) - that ends with the ship in open space ({@link FlareShelter#sheltered}) adds the
 * chance the CME Roll beats the least rad-hard card aboard (seed 127 fix123 P0: the kit to Vesta taken twice at Hohmann #316, Y45 and Y67).
 * The water burnt is what the route's fuel steps hold from the bottom of the Fuel Strip - the steps the ship does not hold yet (2026-11-04:
 * the water aboard is paid for; counting it again priced the rest of a route from open space dearer than the whole route from the
 * watered Site it left, and every leg away scored a loss, so kits sat on Sites and at Lagrange points for the rest of the game).
 * Water per Turn: 1 at a Bank; on a Site, the FTs of the stack's best water refuel there; elsewhere the rate of the last source
 * the ship stood at ({@link GoalContext#waterRate}).
 */
public final class RoutePrice {

    /**
     * The chance a red-season Event Roll is a Solar Flare (K2, {@code Events.applyEvent}: 1-2 Inspiration, 3 Glitch, 4 Pad Explosion, 5-6 the
     * season's event). Change 219 (sim-vs-real-05, HUB-01): priced as a sure flare, the risk read three times too high; seed 98113 g30 P0 Y33
     * flew the kit back from Hohmann #316 to the flare shelter Didymos (0.637 against 0.034 for the leg on), forward again in Y34, the Event
     * Roll was a 4 both years.
     */
    public static final double FLARE_CHANCE = 2.0 / 6;

    private final BotParams params;
    private final int dry;
    private final int fuel;
    private final double waterPerTurn;
    private final int finao;
    private final List<CardInst> cards;
    private final Flares flares;
    /** The chance one flyby's Glitch Roll strands the ship: its stack is glitched and that share of the d6 takes its last engine (change 220). */
    private final double glitchStrand;

    /**
     * What the flare risk needs: the Sunspot space now, the owner (an Anchored Bernal shelters), the CME shield; null when flares do not touch
     * the owner. {@code movedAt}: the Space of a stack that has flown this Turn - this year's Event Roll finds it there, and its route starts
     * next Turn (sim-vs-real 04); null when the route is flown this Turn.
     */
    record Flares(int cyclePos, Player p, int shield, String movedAt) {
        static Flares of(GameState g, int me, RocketKit.Ship ship) {
            Player p = g.players.get(me);
            if (Futures.has(g, p, "ignoreFlares")) return null;
            String key = ship == null ? null : ship.key();
            boolean moved = key != null && p.stacks.get(key) != null && StateOps.hasMoved(g, key);
            return new Flares(g.cyclePos, p, Contracts.shieldedBy(g, p), moved ? ship.node() : null);
        }
    }

    /**
     * Change 335 (expansion-23, EXP-15): what a stranding takes, in Turns, when it is more than the ship's own price ({@link #atRisk}): a kit
     * ship's flyby Glitch Roll that takes its last engine strands the kit with it - the Factory it was flying to ({@link #withStake}).
     */
    private double stake = 0;

    /** Change 335: this price with a stranding priced on at least {@code turns} (the kit's Factory, for a kit ship). */
    public RoutePrice withStake(double turns) {
        RoutePrice out = new RoutePrice(params, dry, fuel, waterPerTurn, finao, cards, flares, glitchStrand);
        out.stake = Math.max(0, turns);
        return out;
    }

    private RoutePrice(BotParams params, int dry, int fuel, double waterPerTurn, int finao, List<CardInst> cards, Flares flares, double glitchStrand) {
        this.params = params;
        this.dry = dry;
        this.fuel = fuel;
        this.waterPerTurn = waterPerTurn;
        this.finao = finao;
        this.cards = cards;
        this.flares = flares;
        this.glitchStrand = glitchStrand;
    }

    /** The prices of {@code ship}'s routes from where it stands now; the cards at risk are its stack's. */
    public static RoutePrice of(GameState g, int me, GoalContext ctx, RocketKit.Ship ship, BotParams params) {
        return new RoutePrice(params, ship.dry(), ship.fuelSteps(), waterPerTurn(g, me, ctx, ship), Actions.finaoCost(g, g.players.get(me)), cardsOf(g, me, ctx, ship), Flares.of(g, me, ship), glitchStrand(g, me, ctx, ship));
    }

    /**
     * Change 220 (sim-vs-real-05, SVR-01): a glitched stack rolls a Glitch Roll at every flyby it enters (H8g, {@code Movement}); the values
     * that take its last engine strand it ({@link RocketKit#strandingRads}). 0 for a stack that is not glitched.
     */
    private static double glitchStrand(GameState g, int me, GoalContext ctx, RocketKit.Ship ship) {
        if (ship.key() == null) return 0;
        Stack s = g.players.get(me).stacks.get(ship.key());
        if (s == null || !s.glitch) return 0;
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object mk = List.of("glitchStrand", ship.key(), ship.node(), RocketKit.stateKey(g, me));
        if (memo != null && memo.containsKey(mk)) return (Double) memo.get(mk);
        double p = RocketKit.strandingRads(g, me, s, ship.node()).size() / 6.0;
        if (memo != null) memo.put(mk, p);
        return p;
    }

    /** These prices with {@code more} cards aboard too (a kit not on the map yet, a relief ship's cards). */
    public RoutePrice with(Collection<CardInst> more) {
        List<CardInst> all = new ArrayList<>(cards);
        for (CardInst c : more) if (all.stream().noneMatch(x -> x == c || (x.uid != null && x.uid.equals(c.uid)))) all.add(c);
        RoutePrice out = new RoutePrice(params, dry, fuel, waterPerTurn, finao, all, flares, glitchStrand);
        out.stake = stake;
        return out;
    }

    /** A stack's cards; a Rocket not assembled yet: what the Crew would take along from the Bank ({@link RocketKit#crewKit}). */
    private static List<CardInst> cardsOf(GameState g, int me, GoalContext ctx, RocketKit.Ship ship) {
        if (ship.key() == null) return RocketKit.assembledCards(g, me, RocketKit.crewKit(g, me, ctx));
        Stack s = g.players.get(me).stacks.get(ship.key());
        return s == null ? List.of() : s.cards;
    }

    /** The FTs a Turn yields where the ship stands (see the class comment). Remembered on the real game only: a simulation reads it. */
    static double waterPerTurn(GameState g, int me, GoalContext ctx, RocketKit.Ship ship) {
        String key = ship.key();
        double here = waterHere(g, me, ctx, ship);
        if (here > 0) {
            if (ctx != null && key != null && g.sim == null) ctx.waterRate(key, here);
            return here;
        }
        return ctx == null || key == null ? 1 : ctx.waterRate(key);
    }

    /** The FTs a Turn yields on this very Space, 0 when none (open space, a Site without a refuel). */
    private static double waterHere(GameState g, int me, GoalContext ctx, RocketKit.Ship ship) {
        Player p = g.players.get(me);
        if (ship.atBank() || StateOps.atBank(p, ship.node())) return 1;
        GameMap.Node n = GameData.get().map.node(ship.node());
        if (n == null || !n.isSite() || ship.key() == null) return 0;
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object mk = List.of("waterHere", ship.key(), RocketKit.stateKey(g, me));
        if (memo != null && memo.containsKey(mk)) return (Double) memo.get(mk);
        double best = 0;
        for (Operations.RefuelOpt o : Operations.refuelOptions(Sim.asCurrent(g, me))) if (ship.key().equals(o.key) && o.grade == null) best = Math.max(best, o.fts);
        if (memo != null) memo.put(mk, best);
        return best;
    }

    /** The water {@code steps} fuel steps hold above a Dry Mass of {@code dry}, in FTs (a step inside an interval counts as its share). */
    public static double water(int dry, int steps) {
        int bottom = FuelTrack.massToStep(dry);
        return exactMass(bottom + Math.max(0, steps)) - exactMass(bottom);
    }

    private static double exactMass(int step) {
        FuelTrack.Pos pos = FuelTrack.stepToPos(Math.min(step, FuelTrack.MAX_STEP));
        return pos.mass() + pos.into() / (double) pos.size();
    }

    /** The price in Turns of flying {@code routes} one after the other on one load (a null route counts nothing). */
    public double turns(RoutePlan... routes) {
        double flown = 0, spent = 0, money = 0, risk = 0;
        for (RoutePlan r : routes) if (r != null) spent += r.fuelSpent;
        double atRisk = atRisk(spent);
        int offset = 0;
        if (flares != null && flares.movedAt() != null) { // flown this Turn: this year's Event Roll finds the stack where it stands, the route is next year's
            risk += flareNow(flares.movedAt()) * atRisk;
            offset = 1;
        }
        for (RoutePlan r : routes) {
            if (r == null) continue;
            flown += r.turns;
            money += r.hazards * finao;
            risk += (BeltRisk.pFailOfWorst(cards, r.worstBelt) + flareLoss(r, offset)) * atRisk + glitchStrandLoss(r) * Math.max(atRisk, stake); // change 335: a stranding takes the stake
            offset += r.turns;
        }
        double burnt = water(dry, (int) Math.max(0, spent - fuel));
        double bought = waterPerTurn <= 1 ? Currency.frozenShare(burnt) : 1; // a rate of 1 is a Bank's: the water is money, a full purse hardly feels it
        return flown * params.routePrice.flightTurn + burnt / waterPerTurn * bought + money * Currency.frozenShare(money) + risk;
    }

    /** What a failed roll of the stack costs, in Turns: its Wet Mass (the fuel aboard, or the fuel {@code spent} when more) and its rare cards. */
    private double atRisk(double spent) {
        return FuelTrack.stepToPos(Math.min(FuelTrack.massToStep(dry) + Math.max(fuel, (int) spent), FuelTrack.MAX_STEP)).mass() * params.routePrice.riskMass
                + rareCards() * params.routePrice.riskRareCard;
    }

    /**
     * Change 223 (sim-vs-real-07, EXP-05): the price in Turns of the stack staying on {@code node} through this year's Event Roll - the
     * Turn ends with it there, as {@link #turns} prices a stack that has flown this Turn ({@link #flareNow}); 0 unless a red Event Roll comes
     * and a Solar Flare can take a card there. {@code GoalPlanner} credits it to an action that moves the stack ({@code FLARE_STANDING}).
     */
    public double standing(String node) {
        double p = flareNow(node);
        return p > 0 ? p * atRisk(0) : 0;
    }

    /** The chance a glitched ship is stranded by the Glitch Rolls of the flybys on route {@code r} (change 220). */
    double glitchStrandLoss(RoutePlan r) {
        if (glitchStrand <= 0 || r.legs == null) return 0;
        var map = GameData.get().map;
        int flybys = 0;
        for (RoutePlan.Leg leg : r.legs) for (String id : leg.steps()) {
            GameMap.Node n = map.node(id);
            if (n != null && ("flyby".equals(n.t) || "venus".equals(n.t))) flybys++;
        }
        return 1 - Math.pow(1 - glitchStrand, flybys);
    }

    /**
     * The chance this year's Event Roll is a Solar Flare that takes a card from the ship on {@code node} (sim-vs-real 04: the flight leaf's
     * leg is scored after it is flown; without this the flare at the end of its Turn fell out of the price, so a leg ending in open space
     * before a red Event Roll read as no risk and a leg to a shelter as no gain - seed 92919 g16 P0 Y33 ended at Hohmann #441, the flare took
     * the radiator and the robonaut, the kit was written off).
     */
    double flareNow(String node) {
        if (flares == null) return 0;
        var rules = GameData.get().rules;
        int next = Math.floorMod(flares.cyclePos() + 1, rules.cycle.size());
        return rules.cycle.get(next).event() && "red".equals(rules.seasonAt(next)) ? FLARE_CHANCE * flareLossAt(node) : 0;
    }

    /** The chance a Solar Flare takes a card at the end of one of {@code r}'s Turns, the route starting {@code offset} Turns from now. */
    double flareLoss(RoutePlan r, int offset) {
        if (flares == null || r.legs == null) return 0;
        var rules = GameData.get().rules;
        double safe = 1;
        String at = r.start;
        int li = 0;
        for (int t = 1; t <= r.turns; t++) {
            while (li < r.legs.size() && r.legs.get(li).turn() <= t) at = r.legs.get(li++).to();
            int next = Math.floorMod(flares.cyclePos() + offset + t, rules.cycle.size()); // the year's Event Roll reads the next Sunspot space (Features.flareNextYear)
            if (rules.cycle.get(next).event() && "red".equals(rules.seasonAt(next))) safe *= 1 - FLARE_CHANCE * flareLossAt(at);
        }
        return 1 - safe;
    }

    /** The chance the CME Roll (d6 + the zone's flare modifier - the shield) beats the least rad-hard card that a flare can take on {@code node}. */
    private double flareLossAt(String node) {
        if (node == null || FlareShelter.sheltered(flares.p(), node)) return 0;
        GameMap.Node n = GameData.get().map.node(node);
        if (n == null) return 0;
        Cards.Analysis an = Cards.analyze(cards, n.z);
        int least = Integer.MAX_VALUE;
        for (int i = 0; i < cards.size(); i++) {
            CardInst c = cards.get(i);
            if (c.crew != null) continue; // the Crew goes back to the Bank (B6a)
            CardStats st = Cards.stats(c);
            if (st.ab("flareImmune") && Cards.operational(an, i)) continue;
            least = Math.min(least, st.radOr0());
        }
        if (least == Integer.MAX_VALUE) return 0;
        int above = least - GameData.get().rules.zone(n.z).flare() + flares.shield(); // lost when the d6 rolls more than this
        return Math.max(0, Math.min(6, 6 - above)) / 6.0;
    }

    private int rareCards() {
        int n = 0;
        for (CardInst c : cards) if (c.crew == null && ("b".equals(c.side) || "p".equals(c.side))) n++;
        return n;
    }

    /** The cheapest first; ties as {@link Routes#SAFEST_FASTEST}. */
    public Comparator<RoutePlan> order() {
        return Comparator.comparingDouble((RoutePlan r) -> turns(r)).thenComparing(Routes.SAFEST_FASTEST);
    }

    /** The cheapest route to {@code node}, or null when unreachable. */
    public RoutePlan best(Routes routes, String node) { return routes.best(node, order()); }
}
