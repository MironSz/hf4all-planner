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
import com.hf4all.game.engine.FuelTrack;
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
 *         + P(belt loss) x (the whole ship's mass x routePrice.riskMass + its black and purple cards x routePrice.riskRareCard)
 * </pre>
 * The water burnt is what the route's fuel steps hold from the bottom of the Fuel Strip - the steps the ship does not hold yet (2026-11-04:
 * the water aboard is paid for; counting it again priced the rest of a route from open space dearer than the whole route from the
 * watered Site it left, and every leg away scored a loss, so kits sat on Sites and at Lagrange points for the rest of the game).
 * Water per Turn: 1 at a Bank; on a Site, the FTs of the stack's best water refuel there; elsewhere the rate of the last source
 * the ship stood at ({@link GoalContext#waterRate}).
 */
public final class RoutePrice {

    private final BotParams params;
    private final int dry;
    private final int fuel;
    private final double waterPerTurn;
    private final int finao;
    private final List<CardInst> cards;

    private RoutePrice(BotParams params, int dry, int fuel, double waterPerTurn, int finao, List<CardInst> cards) {
        this.params = params;
        this.dry = dry;
        this.fuel = fuel;
        this.waterPerTurn = waterPerTurn;
        this.finao = finao;
        this.cards = cards;
    }

    /** The prices of {@code ship}'s routes from where it stands now; the cards at risk are its stack's. */
    public static RoutePrice of(GameState g, int me, GoalContext ctx, RocketKit.Ship ship, BotParams params) {
        return new RoutePrice(params, ship.dry(), ship.fuelSteps(), waterPerTurn(g, me, ctx, ship), Actions.finaoCost(g, g.players.get(me)), cardsOf(g, me, ctx, ship));
    }

    /** These prices with {@code more} cards aboard too (a kit not on the map yet, a relief ship's cards). */
    public RoutePrice with(Collection<CardInst> more) {
        List<CardInst> all = new ArrayList<>(cards);
        for (CardInst c : more) if (all.stream().noneMatch(x -> x == c || (x.uid != null && x.uid.equals(c.uid)))) all.add(c);
        return new RoutePrice(params, dry, fuel, waterPerTurn, finao, all);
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
        double atRisk = FuelTrack.stepToPos(Math.min(FuelTrack.massToStep(dry) + Math.max(fuel, (int) spent), FuelTrack.MAX_STEP)).mass() * params.routePrice.riskMass
                + rareCards() * params.routePrice.riskRareCard;
        for (RoutePlan r : routes) {
            if (r == null) continue;
            flown += r.turns;
            money += r.hazards * finao;
            risk += BeltRisk.pFailOfWorst(cards, r.worstBelt) * atRisk;
        }
        double burnt = water(dry, (int) Math.max(0, spent - fuel));
        double bought = waterPerTurn <= 1 ? Currency.frozenShare(burnt) : 1; // a rate of 1 is a Bank's: the water is money, a full purse hardly feels it
        return flown * params.routePrice.flightTurn + burnt / waterPerTurn * bought + money * Currency.frozenShare(money) + risk;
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
