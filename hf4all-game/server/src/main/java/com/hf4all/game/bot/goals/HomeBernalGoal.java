package com.hf4all.game.bot.goals;

import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AnchorLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Home Bernal anchored early (WNIOSKI 1): research a Bernal, complete its supports, boost the bundle that flies, load
 * dirt fuel, fly to the first free Home Orbit and anchor.
 * <p>
 * <b>The distance</b> (BOT-KONCEPCJA-3, section 2: a strategic goal measures in its own units) is coarse: the sum of
 * {@code vp(homeBernal.stageValue[stage])} over the stages not yet done ({@link #stagesLeft}):
 * <pre>
 *   card      the Bernal card is owned (in the Hand or in a stack of ours)
 *   kit       a bundle that flies home is owned (the Bernal kit is satisfied) or the Bernal Stack is Operational in space; not while the bundle
 *             fills the Hand at the academia limit with its boost sellForRoomShort Aquas or more away (a support is sold for the room)
 *   money     the Aquas for the bundle's boost and its flight's fuel are in hand, or the bundle is boosted
 *   atOrbit   the Bernal Stack stands in a free Home Orbit where it can anchor
 *   anchored  the Home Bernal is anchored
 * </pre>
 * A stack that cannot get home (its price is the write-off and rebuild) counts every stage. The cards, the boost, the route's
 * Turns and tanks and the belt risk are priced only by the capability goals and leaves this goal boosts (the Bernal kit,
 * the transport, the flight); this goal's distance moves only when one of them delivers.
 * <p>
 * <b>The price</b> of the position ({@link Assessment#price}, the v2 distance) chooses the asks - the write-off when the
 * price is that of a rebuild - and is the log's reading; it is the sum of the shares of the stages still ahead:
 * <ol>
 *   <li>no Bernal: {@code turns(1) + aquas(assumedCost)} for the research, then the shares below for the visible top Bernal
 *       (three missing supports when no Bernal is visible);</li>
 *   <li>a Bernal in the Hand without a flyable bundle: {@code turns(1) + aquas(assumedCost)} per missing support deck
 *       ({@link #missingChain}: each deck's visible top assumed taken, then the Bernal re-checked), {@code turns(1)} more when
 *       the first deck's visible top card is useless (the deck is cycled by research-and-sell first);</li>
 *   <li>the boost: {@code turns(1) + aquas(max(0, cost + fuelMoney - aquas - spare))} and the flight as stage 4 will price it
 *       once the stack is in LEO (the bundle's route home: its Turns and belt risk) (spare = {@code aquas.spareCardValue} per
 *       spare Hand card: the research-to-sell income, {@link AquasLeaf}); the bundle is validated by its route ({@link BernalKitGoal#bundle}:
 *       a set whose boosted stack, with the fuel the flight loads, reaches no free Home Orbit is rejected and the next tried,
 *       another generator when none is left); fuelMoney = the tanks of the bundle's route to a free Home Orbit (boosted on a copy) + {@code economy.reserveAquas}, 2 + reserve before the bundle is complete;
 *       the cost is the bundle's, or before the bundle is complete the quote of the Bernal and its supports in the Hand plus
 *       {@link #SUPPORT_COST} per missing support ({@link #BERNAL_COST} before any Bernal is known);</li>
 *   <li>the flight: {@code turns(route Turns to the best free Home Orbit) + aquas(tanks still to load + tanks the Aquas above
 *       the reserve do not pay for)} once the stack is
 *       on the map ({@link #FLIGHT_TURNS} Turns and the bundle's fuel money, or {@link #FLIGHT_TANKS} tanks before a bundle is known,
 *       as the estimate before); no route = the write-off of the stack and its rebuild ({@link #rebuild}, {@link WriteOff});</li>
 *   <li>the anchoring: {@code turns(1)}.</li>
 * </ol>
 * The belt risk of the flight is priced roll by roll by what each roll takes ({@link #beltLoss}): a support comes back to the Hand and is ferried.
 * A Bernal Stack that is not Operational (an event or a belt took a support) counts the missing support like stages 2-3 while it
 * stands at the Bank in LEO; away from LEO the Crew's Rocket ferries it ({@link #ferryAssessment}). The Crew rides in the Bernal Stack from LEO (no Glitch event can target it) when the route has no radiation belt; a glitched stack is the Glitch repair's to price (boosted, {@link Glitches#boost}). Importance: {@code homeBernal.priority}
 * x a time factor of 1.0 up to {@code homeBernal.maxYear}, falling linearly to {@code homeBernal.importanceAtAbandon} at
 * {@code homeBernal.abandonAfterYear}, where it stays: the goal is active until a Home Bernal is anchored, whatever the year (2026-11-04:
 * before, it was dropped after abandonAfterYear and a Bernal left in LEO stayed there for good). After abandonAfterYear it no longer comes
 * first ({@link #comesFirst}): the factory network and the kit's boost go on beside it.
 */
public final class HomeBernalGoal implements Goal {

    /** Turns the flight to a Home Orbit is assumed to take before the stack is on the map. */
    public static final int FLIGHT_TURNS = 3;
    /** Tanks the flight to a Home Orbit is assumed to load before the bundle is known (the flight's fuel is spent, stage 4 counts it). */
    public static final int FLIGHT_TANKS = 8;
    /** Aquas a missing support is assumed to add to the boost. */
    public static final int SUPPORT_COST = 3;
    /** Aquas the Bernal card is assumed to cost to boost before any Bernal is visible. */
    public static final int BERNAL_COST = 11;

    public static final String ID = "home-bernal";

    /** Where the goal stands: the stage (1-5, 0 done, -1 the repair of a stack on the map), its price and a short reading for the log. */
    public record Assessment(int stage, double price, String detail, String missingDeck, String key) {}

    /** The coarse stages of the distance, in order ({@code homeBernal.stageValue}). */
    public static final List<String> STAGES = List.of("card", "kit", "money", "atOrbit", "anchored");
    /** The stages once the Bernal card is owned (in the Hand or in a stack of ours). */
    public static final List<String> FROM_KIT = STAGES.subList(1, STAGES.size());

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;
    /** The Bernal Stack's engines and its routes home. */
    private final HomeRoutes routes;
    /** The bundle choice: the Bernal kit capability goal used as a helper (BOT-KONCEPCJA-3, fragment 4). */
    private final BernalKitGoal kit;

    public HomeBernalGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
        this.routes = new HomeRoutes(params);
        this.kit = new BernalKitGoal(java.util.Map.of(), params);
        routes.lossPrice(this::beltLoss);
        kit.lossPrice(this::beltLoss);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 1 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) {
        this.ctx = ctx;
        routes.begin(ctx);
        kit.begin(ctx);
    }

    private Map<Object, Object> memo() { return ctx == null ? null : ctx.memo(); }

    /** The Bernal Stack's engines and routes home (shared with the Bernal kit and the Transport). */
    HomeRoutes routes() { return routes; }

    /** The expected loss of a flight of stack {@code key} on route {@code r} ({@link #beltLoss} over the six rolls), before {@code riskWeight}. */
    public double expectedBeltLoss(GameState g, int me, String key, RoutePlan r) { return routes.expectedLoss(g, me, key, r); }

    /** The bundle choice (the Bernal kit capability goal as a helper). */
    BernalKitGoal kit() { return kit; }

    @Override public boolean active(GameState g, int me) {
        Player p = g.players.get(me);
        return !BernalStack.hasHome(p) && StateOps.hasModule(g, "m2"); // never given up while no Home Bernal is anchored (the user's rule, 2026-11-04)
    }

    /** Does the Home Bernal still come before the factory network (the kit waits in the Hand, FN at beforeHomeShare): up to {@code homeBernal.abandonAfterYear}. */
    public boolean comesFirst(GameState g) { return g.year <= params.homeBernal.abandonAfterYear;    }

    @Override public double importance(GameState g, int me) { return params.homeBernal.priority * timeFactor(g.year); }

    /** 1.0 up to {@code homeBernal.maxYear}, then linear down to {@code homeBernal.importanceAtAbandon} at {@code homeBernal.abandonAfterYear}. */
    double timeFactor(int year) {
        BotParams.HomeBernal b = params.homeBernal;
        if (year <= b.maxYear) return 1.0;
        if (year >= b.abandonAfterYear || b.abandonAfterYear <= b.maxYear) return b.importanceAtAbandon;
        return 1.0 - (1.0 - b.importanceAtAbandon) * (year - b.maxYear) / (double) (b.abandonAfterYear - b.maxYear);
    }

    /** The coarse distance: {@code vp(stageValue)} summed over {@link #stagesLeft}. */
    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (String stage : stagesLeft(g, me)) d += cur.vp(params.homeBernal.stage(stage));
        return d;
    }

    /** The stages not yet done ({@link #STAGES}), read from the position's assessment. */
    public List<String> stagesLeft(GameState g, int me) {
        Assessment a = assess(g, me);
        Player p = g.players.get(me);
        return switch (a.stage()) {
            case 0 -> List.of();
            case 5 -> List.of("anchored");
            case 4 -> stranded(g, me, a) ? FROM_KIT : List.of("atOrbit", "anchored");
            case -1 -> stranded(g, me, a) ? FROM_KIT : List.of("kit", "atOrbit", "anchored");
            case 3 -> {
                BernalKit.Bundle b = kit.bundle(g, me);
                boolean paid = b != null && p.aquas >= b.cost() + kit.fuelMoney(g, me, b);
                if (b != null && bundleBlocksTheHand(g, me, b)) yield FROM_KIT; // the kit is no stage while it bars the research that would pay for it
                yield paid ? List.of("atOrbit", "anchored") : List.of("money", "atOrbit", "anchored");
            }
            case 2 -> FROM_KIT;
            default -> STAGES;
        };
    }

    /**
     * The bundle fills the Hand at the academia limit (no spare card beside it), Fundraise is the only income and its boost is at least
     * {@code homeBernal.sellForRoomShort} Aquas away (seed 7 P2 Y19-Y27): the kit is not a delivered stage, and a support goes for the room.
     * The room re-delivers the stage: the sale, or a partial boost, that opens the Hand gains the kit stage back.
     */
    boolean bundleBlocksTheHand(GameState g, int me, BernalKit.Bundle b) {
        Player p = g.players.get(me);
        if (Operations.canBid(g, me) || b.cost() + kit.fuelMoney(g, me, b) - p.aquas < params.homeBernal.sellForRoomShort) return false;
        // A spare patent outside the bundle makes the room by its own sale (aquas); one another goal values does not go (seed 7 P2 Y18-Y25: a generator the rocket wanted).
        List<Integer> spare = AquasLeaf.spareCards(g, me, ctx);
        for (int i = 0; i < p.hand.size(); i++) if (!Contracts.isContract(p.hand.get(i)) && !b.handIdxs().contains(i) && spare.contains(i)) return false;
        return true;
    }

    /** A Bernal Stack in space with no way home (its price is its write-off and rebuild): nothing of it counts as done. */
    private boolean stranded(GameState g, int me, Assessment a) {
        return a.key() != null && (a.detail().contains("write-off") || Math.abs(a.price() - rebuild(g, me, a.key())) < 1e-9);
    }

    /* ---------------------------------------------------------------- the stages */

    private double boostShare(Player p, int cost) { return cur.turns(1) + cur.aquas(Math.max(0, cost + BernalKitGoal.fuelMoney(params) - p.aquas)); }

    private double researchShare(GameState g, Player p, String deck) {
        return cur.turns(1) + cur.aquas(params.research.assumedCost) + (BernalKit.uselessTop(g, p, deck) ? cur.turns(1) : 0);
    }

    /** The position read stage by stage. */
    public Assessment assess(GameState g, int me) {
        Player p = g.players.get(me);
        if (BernalStack.hasHome(p)) return new Assessment(0, 0, "anchored", null, BernalStack.homeKey(p));
        double fly = cur.turns(FLIGHT_TURNS) + cur.aquas(FLIGHT_TANKS), anchor = cur.turns(1);
        Stack s = BernalKit.bernalStack(p);
        if (s != null) {
            String key = BernalKit.keyOf(p, s);
            Engines.Handle eng = routes.bestEngine(g, me, key);
            if (eng != null && eng.net() >= params.homeBernal.minNetThrust) {
                if (BernalStack.isHomeOrbit(s.node) && BernalStack.anchorOpt(g, p, key, false).ok) return new Assessment(5, anchor, "at " + s.node + ", anchor", null, key);
                HomeRoutes.HomeRoute r = routes.homeRoute(g, me, key, eng);
                String refused = routes.lastRefusal();
                if (r == null && refused != null) // a safe route may come with another season or another free orbit: wait with the fuel (house rule)
                    return new Assessment(4, cur.turns(FLIGHT_TURNS) + cur.aquas(FLIGHT_TANKS) + anchor, "waiting: every route to a free Home Orbit crosses a belt (" + refused + ")", null, key);
                if (r == null && FuelTrack.fuelSteps(s.fuel) == 0 && !StateOps.atBank(p, s.node)) return fuelFerryAssessment(g, me, s, key, eng, anchor);
                if (r == null) return new Assessment(4, rebuild(g, me, key), "no free Home Orbit reachable from " + s.node + ": write-off", null, key);
                int shortBy = Math.max(0, r.load() - (p.aquas - params.economy.reserveAquas));
                return new Assessment(4, cur.turns(r.plan().turns) + cur.aquas(r.load() + shortBy) + r.risk() + anchor, "fly " + s.node + " -> " + r.orbit() + " in " + r.plan().turns + " Turns, load " + r.load()
                        + (r.pLoss() > 0 ? String.format(java.util.Locale.ROOT, ", belt loss p=%.2f", r.pLoss()) : ""), null, key);
            }
            // Operational but too weak to fly: the stack is too heavy for the Bernal card's thrust (game C of 2026-11-04, P2: generator after
            // generator went into a Bernal of Mass 32 and net 0 for 40 years) - shed a spare card, never add one.
            if (eng != null && bernalSupported(s)) {
                List<Integer> shed = shedCandidates(s);
                if (!shed.isEmpty()) return new Assessment(-1, cur.turns(1) + fly + anchor, "too heavy to fly (net " + eng.net() + ", Mass " + StateOps.cargoMass(p, key) + "): shed a spare card", SHED, key);
                return new Assessment(-1, rebuild(g, me, key), "too weak to fly (net " + eng.net() + ") with nothing to shed: write-off", null, key);
            }
            // Not Operational: the missing support, boosted to LEO and transferred into the stack.
            String deck = missingInStack(g, p, s);
            if (!StateOps.atBank(p, s.node)) return ferryAssessment(g, me, s, key, deck, anchor);
            int hi = supportInHand(g, p, deck);
            if (hi >= 0) return new Assessment(-1, boostShare(p, quote(g, me, List.of(hi))) + fly + anchor, "boost a " + deck + " into the Bernal at LEO", deck, key);
            return new Assessment(-1, researchShare(g, p, deck) + boostShare(p, SUPPORT_COST) + fly + anchor, "research a " + deck + " for the Bernal at LEO", deck, key);
        }
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi >= 0) {
            BernalKit.Bundle b = kit.bundle(g, me);
            if (b != null) {
                int fm = kit.fuelMoney(g, me, b);
                int need = b.cost() + fm;
                double spare = params.aquas.spareCardValue * AquasLeaf.spareCount(g, me, ctx);
                String wait = p.aquas >= need ? "" : ": waiting for " + (need - p.aquas) + " Aquas, research and sell";
                // The flight as stage 4 will price it once the stack is in LEO (its Turns and belt risk), so boosting moves no hidden cost.
                HomeRoutes.HomeRoute r = kit.route(g, me, b);
                double flight = r == null ? cur.turns(FLIGHT_TURNS) : cur.turns(r.plan().turns) + r.risk();
                return new Assessment(3, cur.turns(1) + cur.aquas(Math.max(0, need - p.aquas - spare)) + flight + cur.aquas(Math.max(0, fm - params.economy.reserveAquas)) + anchor, /* the tanks are spent in stage 4 too */ "boost " + b.names() + " for " + b.cost() + " + " + fm + " fuel money, have " + p.aquas + wait, null, null);
            }
            List<String> missing = BernalKit.bestBundle(g, me, memo()) != null ? List.of("generator") /* every flyable set rejected by its route */ : missingChain(g, p, p.hand, bi);
            String deck = missing.get(0);
            int est = quote(g, me, supportsAndBernal(g, p)) + SUPPORT_COST * missing.size();
            return new Assessment(2, supportsShare(g, p, missing) + boostShare(p, est) + fly + anchor, "missing " + missing + " (top " + BernalKit.topName(g, deck) + (BernalKit.uselessTop(g, p, deck) ? ", useless" : "") + ")", deck, null);
        }
        // No Bernal: the visible top Bernal with the supports it would still need, else three supports at the estimated cost.
        int est = BERNAL_COST;
        List<String> missing = List.of("generator", "radiator", "reactor");
        List<String> top = g.decks.get("bernal");
        if (top != null && !top.isEmpty() && SimHooks.visible(g, top.get(0))) {
            List<String> hand = new ArrayList<>(p.hand);
            hand.add(top.get(0));
            missing = missingChain(g, p, hand, hand.size() - 1);
            est = cardQuote(g, me, top.get(0));
        }
        est += SUPPORT_COST * missing.size();
        return new Assessment(1, cur.turns(1) + cur.aquas(params.research.assumedCost) + supportsShare(g, p, missing) + boostShare(p, est) + fly + anchor, "no Bernal (then " + missing + ")", null, null);
    }

    /**
     * A Hand card whose sale leaves the Bernal's missing chain as it is (a second radiator, a support of no use to it), or null:
     * at the academia limit (I2a) the research of the next support waits for a sale.
     */
    static String surplusCard(GameState g, Player p) {
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi < 0) return null;
        List<String> now = missingChain(g, p, p.hand, bi);
        for (String id : p.hand) {
            if (id.equals(p.hand.get(bi)) || com.hf4all.game.engine.Contracts.isContract(id)) continue;
            List<String> h = new ArrayList<>(p.hand);
            h.remove(id);
            if (missingChain(g, p, h, h.indexOf(p.hand.get(bi))).equals(now)) return id;
        }
        return null;
    }

    /**
     * The Aquas pay for a part of the Bernal's cards ({@code parts}, Hand indices) but not for all of them, and the Hand is at the
     * academia limit: the Bernal with as many of its supports as the Aquas boost (the cheapest first) goes to a free figure in LEO,
     * when that opens the research again. The rest follows into the stack at LEO (stage -1: a support boosted and transferred, or
     * researched). Empty when the whole set is affordable (the full boost's business), the Bernal alone is not, or the room would not
     * open. A support alone never goes without the Bernal: the Bernal in the Hand is assessed from the Hand (seed 7 P0/P2: a decade of
     * Fundraise with the Bernal's cards filling the Hand).
     */
    private List<Boost> partialBoostAsks(GameState g, int me, List<Integer> parts) {
        Player p = g.players.get(me);
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi < 0 || !parts.contains(bi) || BernalStack.freeFigures(p).isEmpty() || quote(g, me, parts) <= p.aquas) return List.of();
        List<Integer> chosen = new ArrayList<>(List.of(bi));
        if (quote(g, me, chosen) > p.aquas) return List.of();
        List<Integer> rest = new ArrayList<>(parts);
        rest.remove(Integer.valueOf(bi));
        rest.sort(java.util.Comparator.comparingInt(i -> quote(g, me, List.of(i))));
        for (int i : rest) {
            List<Integer> more = new ArrayList<>(chosen);
            more.add(i);
            if (quote(g, me, more) <= p.aquas) chosen = more;
        }
        if (Contracts.patentHand(p) - chosen.size() >= 4) return List.of();
        List<String> ids = cardIds(p, chosen);
        return List.of(Asks.transport(this, params, TransportGoal.args("bernal", BernalStack.freeFigures(p).get(0), "home-orbit", null), TransportGoal.Plan.boost(ids, "bernal", null, 0, null),
                "boost the Bernal with " + (chosen.size() - 1) + " of its supports " + ids + " for " + quote(g, me, chosen) + " Aquas: the academia limit bars the next research, the rest follows at LEO"));
    }

    /**
     * Of the Bernal's own Hand cards ({@code parts}, the Bernal excluded), the one whose sale hurts least: the shortest missing chain
     * without it, then the lowest value any goal gives it, then the last in the Hand. Null when only the Bernal is left.
     */
    String leastNeeded(GameState g, Player p, List<Integer> parts) {
        int bi = BernalKit.handIndex(p, "bernal");
        String best = null;
        int bestChain = Integer.MAX_VALUE;
        double bestValue = Double.MAX_VALUE;
        for (int i : parts) {
            if (i == bi || Operations.freeMarketBlock(GameData.get().cards.def(p.hand.get(i))) != null) continue;
            String id = p.hand.get(i);
            List<String> h = new ArrayList<>(p.hand);
            h.remove(i);
            int chain = missingChain(g, p, h, h.indexOf(p.hand.get(bi))).size();
            double value = ctx != null ? ctx.cardValue(g, g.players.indexOf(p), id) : cardValue(g, g.players.indexOf(p), id);
            if (chain < bestChain || (chain == bestChain && value <= bestValue)) { best = id; bestChain = chain; bestValue = value; }
        }
        return best;
    }

    /** The research shares of the missing support decks: the first with its useless-top cycling, the rest plain. */
    private double supportsShare(GameState g, Player p, List<String> missing) {
        double d = 0;
        for (int i = 0; i < missing.size(); i++) d += i == 0 ? researchShare(g, p, missing.get(i)) : cur.turns(1) + cur.aquas(params.research.assumedCost);
        return d;
    }

    /**
     * The support decks a Bernal (at {@code bernalIdx} of {@code hand}) still lacks, in the order they would be researched: each
     * deck's visible top card is assumed taken and the Bernal re-checked (a useless or unseen top ends the chain). Never empty:
     * a Bernal that is Operational but too slow needs another generator.
     */
    static List<String> missingChain(GameState g, Player p, List<String> hand, int bernalIdx) {
        List<String> h = new ArrayList<>(hand);
        List<String> out = new ArrayList<>();
        for (int k = 0; k < 3; k++) {
            String d = BernalKit.missingDeck(h, bernalIdx);
            if (d == null) break;
            out.add(d);
            List<String> deck = g.decks.get(d);
            if (deck == null || deck.isEmpty()) break;
            String top = deck.get(0);
            if (!SimHooks.visible(g, top) || h.contains(top) || BernalKit.uselessTop(g, p, d)) break;
            h.add(top);
        }
        if (out.isEmpty()) out.add("generator");
        return out;
    }

    @Override public String status(GameState g, int me) {
        Assessment a = assess(g, me);
        return "stage " + a.stage() + ": " + a.detail() + String.format(java.util.Locale.ROOT, " (price %.2f; distance %.2f, left %s)", a.price(), distance(g, me), stagesLeft(g, me));
    }

    /* ---------------------------------------------------------------- the asks to the leaves (BOT-KONCEPCJA-3, fragment 2) */

    /** The leaves this goal asks: research, sales, the bundle's boost, the flights and ferries, the FT hand-over, the write-off. */
    @Override public Set<String> boostsTo() {
        return Set.of(AcquireCardLeaf.NAME, DiscardCardLeaf.NAME, BoostLeaf.NAME, RefuelLeaf.NAME, WriteOffLeaf.NAME, AnchorLeaf.NAME, BernalKitGoal.NAME, TransportGoal.NAME,
                AquasLeaf.NAME, TransferLeaf.NAME, GlitchRepairGoal.ID);
    }

    /**
     * The asks of the stage (each the v2 proposal it replaces):
     * <ol>
     *   <li>the research of a Bernal (the sale of a spare card under the academia limit);</li>
     *   <li>a bundle that flies home ({@link BernalKitGoal}), a sale for money;</li>
     *   <li>the bundle's money ({@code aquas[amount]}), its transport: the boost to a free figure with the flight's fuel money kept
     *       ({@link TransportGoal}), or a sale;</li>
     *   <li>the transport to a free Home Orbit on the fastest and (when it differs) the safest route, the Crew boarding when its
     *       triangle helps; the fuel ferry; the write-off when nothing reaches a Home Orbit;</li>
     *   <li>the anchoring in the Home Orbit;</li>
     * </ol>
     * and for a stack that is not Operational (-1) the write-off, the hand-over of a ferried support standing with it, the ferry
     * of the support, its boost into the stack at LEO, or its research. The goal proposes nothing itself.
     */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        Assessment a = null;
        if (!com.hf4all.game.bot.FreeActions.glitched(g, me).isEmpty()) {
            Assessment ga = assess(g, me);
            a = ga;
            out.addAll(Glitches.boost(g, me, this, params, ga.key(), ga.stage() == -1 ? "rocket" : null));
        }
        if (g.current != me || g.move != null || g.pending != null) return out;
        out.addAll(asks(g, me, a != null ? a : assess(g, me)));
        return out;
    }

    private List<Boost> asks(GameState g, int me, Assessment a) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        boolean opFree = g.turn.op == null;
        switch (a.stage()) {
            case 1 -> {
                if (AcquireCardLeaf.available(g, me, "bernal")) out.add(Asks.research(this, params, "bernal", false, "research a Bernal"));
                if (opFree && !Operations.canBid(g, me)) out.add(Asks.sale(this, params, "under the academia limit"));
            }
            case 2 -> {
                out.add(Asks.bernalKit(this, params, p.hand.get(BernalKit.handIndex(p, "bernal")), "a Bernal bundle that flies home"));
                out.add(Asks.sale(this, params, "money for the Bernal"));
                String surplus = opFree && !Operations.canBid(g, me) ? surplusCard(g, p) : null;
                if (surplus != null) out.add(Asks.sale(this, params, surplus, "under the academia limit: a card the Bernal does not need"));
                List<Integer> parts = supportsAndBernal(g, p);
                if (opFree && !Operations.canBid(g, me) && parts.size() >= 4 && !BernalStack.freeFigures(p).isEmpty()) {
                    // The Bernal's own cards fill the Hand: no sale opens the research (I2a), so they go up and the rest follows into the stack at LEO (seed 7 P0 Y7-Y27, seed 11 P1 Y9-Y41).
                    int cost = quote(g, me, parts);
                    out.add(Asks.aquas(this, params, cost, g.year, "the Bernal's cards out of the Hand"));
                    if (p.aquas >= cost) out.add(Asks.transport(this, params, TransportGoal.args("bernal", BernalStack.freeFigures(p).get(0), "home-orbit", null),
                            TransportGoal.Plan.boost(cardIds(p, parts), "bernal", null, 0, null), "boost the Bernal and its supports " + cardIds(p, parts) + ": the academia limit bars the next research"));
                    else if (surplus == null && cost - p.aquas >= params.homeBernal.sellForRoomShort) {
                        // Saving 1 Aqua a Turn for that boost took 10 years (seed 7 P0 Y4-Y13): the least needed card goes for the room instead.
                        String least = leastNeeded(g, p, parts);
                        if (least != null) out.add(Asks.sale(this, params, least, "room for the next research: " + (cost - p.aquas) + " Aquas short of the Bernal's boost"));
                    }
                }
                if (opFree && !Operations.canBid(g, me)) out.addAll(partialBoostAsks(g, me, parts));
            }
            case 3 -> {
                BernalKit.Bundle b = kit.bundle(g, me);
                if (b == null) break;
                int fm = kit.fuelMoney(g, me, b); // fuel for the flight too: a Bernal left in LEO waits exposed to Pad Explosions
                out.add(Asks.aquas(this, params, b.cost() + fm, g.year, "the Bernal bundle and its flight"));
                BoostLeaf.Plan check = new BoostLeaf.Plan((gg, pi) -> {
                    BernalKit.Bundle now = kit.bundle(gg, pi);
                    return now != null && now.names().equals(b.names()) ? null : "the Bernal bundle " + b.names() + " is no longer the one that flies";
                });
                if (p.aquas >= b.cost() + fm) out.add(Asks.transport(this, params, TransportGoal.args("bernal", BernalStack.freeFigures(p).isEmpty() ? BernalStack.KALPANA : BernalStack.freeFigures(p).get(0), "home-orbit", null),
                        TransportGoal.Plan.boost(cardIds(p, b.handIdxs()), "bernal", null, fm, check), "boost the Bernal bundle " + b.names() + " for " + b.cost() + " Aquas"));
                else {
                    out.add(Asks.sale(this, params, "money for the Bernal boost"));
                    // Fundraising 1 Aqua a Turn is the slow way: a card that does not fly in the bundle pays for several such Turns (seeds 7, 11, 19 Y5-Y15).
                    String surplus = opFree ? surplusCard(g, p) : null;
                    if (surplus != null) out.add(Asks.sale(this, params, surplus, "money for the Bernal boost: a card the bundle does not need"));
                    else if (opFree && bundleBlocksTheHand(g, me, b)) {
                        // The bundle alone fills the Hand and Fundraise is the only income (seed 7 P2 Y19-Y27): a support goes, the research it frees pays.
                        String least = leastNeeded(g, p, supportsAndBernal(g, p));
                        if (least != null) out.add(Asks.sale(this, params, least, "room for the next research: " + (b.cost() + fm - p.aquas) + " Aquas short of the Bernal's boost"));
                    }
                    if (opFree && !Operations.canBid(g, me)) out.addAll(partialBoostAsks(g, me, b.handIdxs()));
                }
            }
            case 4 -> {
                if (a.detail().contains("write-off") || a.price() - flightRisk(g, me, a.key()) >= rebuild(g, me, a.key()) - 1e-9) out.add(Asks.writeOff(this, params, a.key(), false, a.detail())); // no route: the cards' write-off is the alternative (a Crew aboard: stuck-ship)
                if (FUEL.equals(a.missingDeck())) out.addAll(fuelFerryAsks(g, me, a.key()));
                else if (!StateOps.hasMoved(g, a.key())) {
                    List<Boost> flights = flightAsks(g, me, a.key());
                    out.addAll(flights);
                    // Ready to fly but short of the tanks' money: the flight asks come back empty (no affordable route) and the goal would otherwise
                    // ask for nothing at all - its importance serving no one while the purse goes to engines (seed 7 P0 Y21-Y29, 2026-11-04: a Bernal
                    // at LEO with 0-5 Aquas for nine years, the plan researching and boosting thrusters). The Aquas ask carries the demand instead.
                    if (flights.isEmpty() && a.detail().startsWith("fly ")) {
                        Engines.Handle eng = routes.bestEngine(g, me, a.key());
                        HomeRoutes.HomeRoute r = eng == null ? null : routes.homeRoute(g, me, a.key(), eng);
                        int need = (r == null ? FLIGHT_TANKS : r.load()) + params.economy.reserveAquas;
                        if (p.aquas < need) out.add(Asks.aquas(this, params, need, g.year, "the Home Bernal's flight tanks (" + (r == null ? FLIGHT_TANKS : r.load()) + ")"));
                    }
                }
            }
            case -1 -> {
                Stack atOrbit = p.stacks.get(a.key());
                // Standing on a free Home Orbit one support short, the stack is one card from anchoring: never the write-off, whatever the ferry
                // costs (seed 19 P0 Y26, 2026-11-04: the Bernal reached L1 with the Crew, lacked a radiator, "the Crew cannot fly to fetch one" priced
                // as the rebuild and the whole Bernal was decommissioned on the spot; the rebuild then took the rest of the game).
                boolean oneCardFromHome = atOrbit != null && BernalStack.isHomeOrbit(atOrbit.node) && !HomeRoutes.taken(g, atOrbit.node, me);
                if (a.price() >= rebuild(g, me, a.key()) - 1e-9 && !oneCardFromHome) out.add(Asks.writeOff(this, params, a.key(), false, a.detail())); // only a repair dearer than the rebuild: the coarse distance alone favours giving up (seed 7 P0 Y36: a ferry of 0.92, written off for 9 -> 7) (a Crew aboard: stuck-ship)
                String d = a.missingDeck();
                Stack bs = p.stacks.get(a.key());
                if (SHED.equals(d)) { // too heavy to fly: the heaviest spare card to the Hand
                    List<Integer> shed = bs == null ? List.of() : shedCandidates(bs);
                    if (!shed.isEmpty()) out.add(Asks.writeOffCards(this, params, a.key(), List.of(shed.get(0)), "the Bernal is too heavy to fly: shed a spare card"));
                } else if (d == null) {
                    out.add(Asks.writeOff(this, params, a.key(), false, a.detail()));
                } else {
                    int hi = supportInHand(g, p, d);
                    boolean away = bs != null && !StateOps.atBank(p, bs.node);
                    boolean underway = ferried(g, me, d) != null;
                    Stack r = p.stacks.rocket;
                    int at = r == null || bs == null || !r.node.equals(bs.node) ? -1 : supportIn(g, p, r, d);
                    boolean room = bs == null || hi < 0 || StateOps.cargoMass(p, a.key()) + Cards.massOf(CardInst.patent(p.hand.get(hi), "w", 0)) <= FuelTrack.MAX_MASS; // the Fuel Strip ends at 32
                    if (at >= 0) out.add(Asks.transfer(this, params, "rocket", a.key(), List.of(r.cards.get(at).uid), "hand the " + d + " to the Bernal"));
                    else if (away && (hi >= 0 || underway)) out.addAll(ferryAsks(g, me, a.key(), d));
                    else if (hi >= 0 && bs != null && room) out.add(Asks.boost(this, params, List.of(p.hand.get(hi)), "leo", a.key(), 0, "boost a " + d + " and transfer it into the Bernal"));
                    else if (hi < 0 && AcquireCardLeaf.available(g, me, d)) out.add(Asks.research(this, params, d, false, "research a " + d + " for the Bernal"));
                }
            }
            case 5 -> out.add(Asks.anchor(this, params, a.key(), BernalKit.bernalStack(p).node, "anchor the Home Bernal at " + BernalKit.bernalStack(p).node));
            default -> { }
        }
        return out;
    }

    private static List<String> cardIds(Player p, List<Integer> handIdxs) {
        List<String> out = new ArrayList<>();
        for (int i : handIdxs) out.add(p.hand.get(i));
        return out;
    }


    /** The flight of the Bernal Stack to a free Home Orbit: the fastest route and, when it differs, the safest one. */
    private List<Boost> flightAsks(GameState g, int me, String key) {
        List<Boost> out = new ArrayList<>();
        String from = g.players.get(me).stacks.get(key).node;
        GameState board = boardTrial(g, me, key); // the Crew aboard, when that helps: the routes are those of the boarded stack
        GameState at = board != null ? board : g;
        Engines.Handle e = routes.bestEngine(at, me, key);
        if (e == null || e.net() < params.homeBernal.minNetThrust) return out;
        HomeRoutes.HomeRoute fast = routes.homeRoute(at, me, key, e, true, false);
        HomeRoutes.HomeRoute safe = routes.homeRoute(at, me, key, e, true, true);
        if (fast != null) out.add(flightAsk(key, from, fast, board != null, false));
        if (fast != null && safe != null && !fast.plan().toString().equals(safe.plan().toString())) out.add(flightAsk(key, from, safe, board != null, true));
        return out;
    }

    private Boost flightAsk(String key, String from, HomeRoutes.HomeRoute r, boolean board, boolean safe) {
        FlightLeaf.Plan plan = new FlightLeaf.Plan(r.plan(), r.uids(), r.load(), null, 0, board);
        return Asks.transport(this, params, TransportGoal.args("bernal", key, r.orbit(), safe ? "safe" : null), TransportGoal.Plan.flight(plan),
                "fly the Bernal from " + from + " toward a Home Orbit" + (safe ? " (the safest route)" : ""));
    }

    /**
     * The write-off of the Bernal Stack {@code key} and the rebuild from the Hand: boost again, the flight estimate, the anchoring.
     * Without the Crew aboard: its fate is the crew-home goal's (counted twice it made the write-off look like a gain here).
     */
    double rebuild(GameState g, int me, String key) {
        double crew = 0;
        Stack s = g.players.get(me).stacks.get(key);
        if (s != null && s.cards.stream().anyMatch(c -> c.crew != null)) crew = WriteOff.crewCost(g, g.players.get(me), cur, params);
        return WriteOff.cost(g, me, key, cur, params) - crew + cur.turns(FLIGHT_TURNS) + cur.aquas(FLIGHT_TANKS) + cur.turns(1);
    }

    /** The belt risk in the price of the stack's home flight: a rebuilt stack flies the same route, so the risk does not favour the write-off. */
    private double flightRisk(GameState g, int me, String key) {
        Engines.Handle e = routes.bestEngine(g, me, key);
        HomeRoutes.HomeRoute r = e == null ? null : routes.homeRoute(g, me, key, e);
        return r == null ? 0 : r.risk();
    }

    /**
     * What it costs when a Belt Roll takes the cards {@code lost} of stack {@code key} at Space {@code at}, as the engine does it
     * ({@code Actions.decommission}: to the Hand, a heavy radiator ablates): nothing while the stack still flies; else the rebuild, the
     * Bernal card's loss or a support's that leaves it adrift (a ferry to a stack past the belt has never arrived: seed 19 P1 Y27 lost
     * its generator at 93, wrote the Bernal off at Y31 and ended with 3 VP); and the VP of a glory chit the Crew dies with.
     */
    double beltLoss(GameState g, int me, String key, String at, List<CardInst> lost) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        List<Integer> uids = new ArrayList<>();
        for (CardInst c : lost) uids.add(c.uid);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        Object mk = List.of("beltLoss", me, key, at, uids, com.hf4all.game.util.Json.write(s), List.copyOf(p.hand), p.aquas, String.valueOf(loc == null ? null : loc.key() + "@" + loc.node()), g.cyclePos);
        Map<Object, Object> m = memo();
        if (m != null && m.get(mk) instanceof Double d) return d;
        double chit = 0;
        for (CardInst c : lost) if (c.crew != null && c.glory != null) chit += cur.vp(Math.max(0, GameData.get().rules.zone(c.glory).gloryVp() - 1));
        double rebuild = rebuild(g, me, key), price = rebuild;
        if (lost.stream().noneMatch(BernalStack::isBernalCard)) {
            GameState c = Sim.copy(g);
            Stack cs = c.players.get(me).stacks.get(key);
            for (int i = cs.cards.size() - 1; i >= 0; i--) if (uids.contains(cs.cards.get(i).uid)) Actions.decommission(c, me, key, i, Actions.Decom.of(true, true, "radiation belt"));
            cs.node = at;
            Engines.Handle e = routes.bestEngine(c, me, key);
            if (e != null && e.net() >= params.homeBernal.minNetThrust) price = 0;
        }
        double out = price + chit;
        if (m != null) m.put(mk, out);
        return out;
    }

    /** The Aquas short of the bundle's boost and its fuel money while the Bernal is still in the Hand (stage 3), else 0. */
    public int moneyShort(GameState g, int me) {
        Player p = g.players.get(me);
        if (BernalKit.bernalStack(p) != null || BernalKit.handIndex(p, "bernal") < 0) return 0;
        BernalKit.Bundle b = kit.bundle(g, me);
        return b == null ? 0 : Math.max(0, b.cost() + kit.fuelMoney(g, me, b) - p.aquas);
    }

    /* ---------------------------------------------------------------- the fuel ferry: water FTs to a Bernal Stack with an empty tank */

    /** The {@code missingDeck} marker of an Assessment whose Bernal Stack waits for fuel by ferry. */
    static final String FUEL = "fuel";

    /**
     * The fewest water FTs that, turned into dirt fuel in the Bernal Stack ({@code actions.ftToFuel}, a Bernal is a dirt rocket),
     * let it reach a free Home Orbit from where it stands; with that route. Null when no amount up to twice
     * {@code homeBernal.maxFuelTanks} does.
     */
    record FuelNeed(int fts, HomeRoutes.HomeRoute route) {}

    FuelNeed fuelNeed(GameState g, int me, String key, Engines.Handle eng) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        Object mk = List.of("fuelNeed", me, key, Json.write(s), g.cyclePos, String.valueOf(g.sites.size()));
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return m.get(mk) instanceof FuelNeed f ? f : null;
        FuelNeed out = null;
        for (int t = 2; t <= 2 * params.homeBernal.maxFuelTanks && out == null; t += 2) {
            GameState c = Sim.asCurrent(g, me);
            Stack cs = c.players.get(me).stacks.get(key);
            if (cs.fuel == null) cs.fuel = FuelTrack.preview(Math.max(1, StateOps.cargoMass(c.players.get(me), key)));
            if (FuelTrack.stepToPos(cs.fuel.wet).mass() + t > FuelTrack.MAX_MASS) break; // the Fuel Strip ends at 32 (a heavy Bernal late in the game: a RuleError crashed the bot, 2026-11-04)
            FuelTrack.addFuel(cs.fuel, t, "dirt");
            HomeRoutes.HomeRoute r = routes.homeRoute(c, me, key, eng, false, true);
            if (r != null) out = new FuelNeed(t, r);
        }
        if (m != null) m.put(mk, out == null ? "none" : out);
        return out;
    }

    /**
     * The fuel ferry's distance: the Crew's Rocket (to LEO first when it is elsewhere) takes {@code n} water FTs as cargo and the
     * tanks of its trip, flies to the Bernal, hands the FTs over to become dirt fuel; then the Bernal's flight and anchoring:
     * {@code turns(to LEO + out) + aquas(FTs + tanks + Aquas short) + turns(the Bernal's route) + anchor}.
     */
    private Assessment fuelFerryAssessment(GameState g, int me, Stack s, String key, Engines.Handle eng, double anchor) {
        Player p = g.players.get(me);
        FuelNeed need = fuelNeed(g, me, key, eng);
        if (need == null) return new Assessment(4, rebuild(g, me, key), "the Bernal at " + s.node + " has an empty tank and no amount of fuel reaches a free Home Orbit", FUEL, key);
        RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
        if (ship == null) return new Assessment(4, rebuild(g, me, key), "the Bernal at " + s.node + " has an empty tank and the Crew cannot fly to it", FUEL, key);
        String leo = GameData.get().map.leo;
        Stack rocket = p.stacks.rocket;
        int aboard = rocket != null && "rocket".equals(ship.key()) ? rocket.ftsOr0() : 0;
        double d = anchor + cur.turns(need.route().plan().turns);
        if (aboard >= need.fts()) {
            RoutePlan r = ship.node().equals(s.node) ? null : route(g, ship, ship.node(), s.node, ship.fuelSteps());
            if (r == null && !ship.node().equals(s.node)) return new Assessment(4, rebuild(g, me, key), "the fuel is aboard but the Rocket cannot reach " + s.node, FUEL, key);
            d += r == null ? 0 : cur.turns(r.turns);
            return new Assessment(4, d, "deliver " + need.fts() + " FTs to the Bernal at " + s.node, FUEL, key);
        }
        double toLeo = 0;
        if (!ship.node().equals(leo)) {
            RoutePlan r = route(g, ship, ship.node(), leo, ship.fuelSteps());
            if (r == null) return new Assessment(4, rebuild(g, me, key), "the Crew cannot fly to LEO to fetch fuel for the Bernal", FUEL, key);
            toLeo = cur.turns(r.turns);
        }
        int dry = ship.dry() + need.fts(); // FTs ride as cargo (their mass counts)
        RocketKit.Ship loaded = new RocketKit.Ship(ship.key(), leo, ship.engine(), dry, 0, FuelTrack.massToStep(dry), true);
        int full = RocketKit.stepsAfter(0, loaded.wetStep(), params.factoryNetwork.maxFuelTanks);
        RoutePlan out = route(g, loaded, leo, s.node, full);
        if (out == null) return new Assessment(4, rebuild(g, me, key), "the Crew's Rocket with " + need.fts() + " FTs cannot reach the Bernal at " + s.node, FUEL, key);
        int tanks = RocketKit.tanksFor(dry, FuelTrack.stepToPos(loaded.wetStep()).mass(), out.fuelSpent);
        int money = need.fts() + tanks;
        d += toLeo + cur.turns(out.turns) + cur.aquas(money + Math.max(0, money - (p.aquas - params.economy.reserveAquas)));
        return new Assessment(4, d, "ferry " + need.fts() + " FTs of fuel to the Bernal at " + s.node + " (" + tanks + " tanks for the Rocket)", FUEL, key);
    }

    /**
     * The fuel ferry, a step at a time: at the Bernal the FTs aboard the Crew's Rocket are handed over and become its dirt fuel;
     * the Crew elsewhere without them flies to LEO first; from LEO (the Crew boards the Rocket, the FTs bought as cargo, the
     * trip's tanks loaded) or on the way the Rocket flies to the Bernal.
     */
    private List<Boost> fuelFerryAsks(GameState g, int me, String key) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        Stack bs = p.stacks.get(key);
        Engines.Handle eng = routes.bestEngine(g, me, key);
        FuelNeed need = eng == null ? null : fuelNeed(g, me, key, eng);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (need == null || loc == null || bs == null) return out;
        String leo = GameData.get().map.leo;
        Stack rocket = p.stacks.rocket;
        int aboard = rocket != null && "rocket".equals(loc.key()) ? rocket.ftsOr0() : 0;
        if (rocket != null && rocket.node.equals(bs.node) && rocket.ftsOr0() > 0) {
            out.add(Asks.refuel(this, params, key, Map.of("from", "rocket", "fts", String.valueOf(Math.min(rocket.ftsOr0(), need.fts()))), "hand the FTs to the Bernal"));
        } else if (StateOps.hasMoved(g, "rocket")) {
            return out;
        } else if (aboard < need.fts() && !leo.equals(loc.node())) {
            RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
            RoutePlan r = ship == null || ship.key() == null ? null : route(g, ship, ship.node(), leo, ship.fuelSteps());
            if (r != null) out.add(Asks.transport(this, params, TransportGoal.args("fuel", "rocket", leo, null), TransportGoal.Plan.flight(FlightLeaf.Plan.of(r)), "ferry fuel to the Bernal: the Crew to LEO"));
        } else {
            FlightLeaf.Plan plan = aboard < need.fts() ? FlightLeaf.Plan.after(c -> false, need.fts() - aboard) : null;
            out.add(Asks.transport(this, params, TransportGoal.args("fuel", "rocket", bs.node, null), TransportGoal.Plan.flight(plan), "ferry fuel to the Bernal"));
        }
        return out;
    }

    /* ---------------------------------------------------------------- the ferry: a support to a Bernal Stack away from LEO */

    /** Where a support card of {@code deck} for the Bernal waits outside the Hand: the Crew's Rocket ("rocket") or LEO ("leo"), else null. */
    private static String ferried(GameState g, int me, String deck) {
        Player p = g.players.get(me);
        for (String k : List.of("rocket", "leo")) {
            Stack st = p.stacks.get(k);
            if (st != null && supportIn(g, p, st, deck) >= 0) return k;
        }
        return null;
    }

    /** The index of a usable support card of {@code deck} in the stack, or -1. */
    private static int supportIn(GameState g, Player p, Stack st, String deck) {
        CardDb db = GameData.get().cards;
        for (int i = 0; i < st.cards.size(); i++) {
            CardInst c = st.cards.get(i);
            if (c.crew != null || !deck.equals(db.deckOf(c.id))) continue;
            if ("generator".equals(deck) && !BernalKit.goodGenerator(g, p, c.id)) continue;
            return i;
        }
        return -1;
    }

    /**
     * The ferry's distance: {@code turns(1) + aquas(boost)} while the card is in the Hand, then the Crew's Rocket to LEO (when
     * it is elsewhere) and from LEO to the Bernal's Space, {@code turns(there + back) + aquas(tanks)}, and the anchoring.
     * Unreachable when the Crew cannot fly (lost, or away from the Bank without a Rocket and fuel).
     */
    private Assessment ferryAssessment(GameState g, int me, Stack s, String key, String deck, double anchor) {
        Player p = g.players.get(me);
        String where = ferried(g, me, deck);
        int hi = supportInHand(g, p, deck);
        RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
        if (ship == null) return new Assessment(-1, rebuild(g, me, key), "the Bernal at " + s.node + " lacks a " + deck + " and the Crew cannot fly to fetch one", deck, key);
        String leo = GameData.get().map.leo;
        double d = anchor;
        String text;
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if ("rocket".equals(where) && loc != null && "rocket".equals(loc.key())) {
            RoutePlan r = ship.node().equals(s.node) ? null : route(g, ship, ship.node(), s.node, ship.fuelSteps());
            if (r == null && !ship.node().equals(s.node)) return new Assessment(-1, rebuild(g, me, key), "the " + deck + " is aboard but the Rocket cannot reach " + s.node, deck, key);
            d += r == null ? 0 : cur.turns(r.turns);
            text = "deliver the " + deck + " to the Bernal at " + s.node;
        } else {
            double toLeo = 0;
            if (!ship.node().equals(leo)) {
                RoutePlan r = route(g, ship, ship.node(), leo, ship.fuelSteps());
                if (r == null) return new Assessment(-1, rebuild(g, me, key), "the Crew cannot fly to LEO to fetch the " + deck, deck, key);
                toLeo = cur.turns(r.turns);
            }
            int full = RocketKit.stepsAfter(0, FuelTrack.massToStep(ship.dry()), params.factoryNetwork.maxFuelTanks);
            RoutePlan out = route(g, ship, leo, s.node, full);
            if (out == null) return new Assessment(-1, rebuild(g, me, key), "the Crew's Rocket cannot reach the Bernal at " + s.node, deck, key);
            int tanks = RocketKit.tanksFor(ship.dry(), FuelTrack.stepToPos(FuelTrack.massToStep(ship.dry())).mass(), out.fuelSpent);
            d += toLeo + cur.turns(out.turns) + cur.aquas(tanks + Math.max(0, tanks - (p.aquas - params.economy.reserveAquas)));
            if (where == null) {
                if (hi < 0) return new Assessment(-1, researchShare(g, p, deck) + cur.turns(1) + cur.aquas(SUPPORT_COST) + d, "research a " + deck + " to ferry to the Bernal at " + s.node, deck, key);
                d += cur.turns(1) + cur.aquas(quote(g, me, List.of(hi)));
            }
            text = "ferry a " + deck + " from " + (where == null ? "the Hand" : where) + " to the Bernal at " + s.node;
        }
        return new Assessment(-1, d, text, deck, key);
    }

    private RoutePlan route(GameState g, RocketKit.Ship ship, String from, String to, int fuel) {
        Routes rt = RocketKit.routes(ctx, ship, from, fuel, g.cyclePos);
        return rt == null ? null : rt.best(to);
    }

    /**
     * The ferry of a support, a step at a time: the Crew elsewhere without the card flies to LEO first; the card is boosted from
     * the Hand to LEO; from LEO (the Crew and the card into the Rocket, the trip's tanks loaded) or on the way the Rocket flies to
     * the Bernal; there the card is handed over ({@link #propose}).
     */
    private List<Boost> ferryAsks(GameState g, int me, String key, String deck) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        String leo = GameData.get().map.leo;
        Stack bs = p.stacks.get(key);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (bs == null || loc == null) return out;
        String where = ferried(g, me, deck);
        boolean moved = StateOps.hasMoved(g, "rocket");
        if (!leo.equals(loc.node()) && !"rocket".equals(where)) {
            RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
            RoutePlan r = moved || ship == null || ship.key() == null ? null : route(g, ship, ship.node(), leo, ship.fuelSteps());
            if (r != null) out.add(Asks.transport(this, params, TransportGoal.args("support", "rocket", leo, null), TransportGoal.Plan.flight(FlightLeaf.Plan.of(r)), "ferry a " + deck + " to the Bernal: the Crew to LEO"));
            return out;
        }
        if (where == null) {
            int hi = supportInHand(g, p, deck);
            if (hi >= 0) out.add(Asks.transport(this, params, TransportGoal.args("support", "rocket", bs.node, null), TransportGoal.Plan.boost(List.of(p.hand.get(hi)), "leo", null, 0, null), "boost the " + deck + " to LEO for the Bernal at " + bs.node));
            return out;
        }
        if (moved) return out;
        FlightLeaf.Plan plan = null;
        if ("leo".equals(where)) {
            Stack leoStack = p.stacks.get("leo");
            Integer uid = leoStack.cards.get(supportIn(g, p, leoStack, deck)).uid;
            plan = FlightLeaf.Plan.after(c -> uid != null && uid.equals(c.uid), 0);
        }
        out.add(Asks.transport(this, params, TransportGoal.args("support", "rocket", bs.node, null), TransportGoal.Plan.flight(plan), "ferry a " + deck + " to the Bernal"));
        return out;
    }

    /**
     * The position with the Crew boarded into the Bernal Stack, when that helps the flight; null otherwise. The Crew boards when
     * both stand in LEO and the Crew is in the Bank stack: a stack with a Colocated Human is never the target of a Glitch event
     * (K2b), the Crew repairs a Glitch on the same Space (G7), and anchoring in a Home Orbit takes it into the Home Bernal anyway;
     * aboard, its triangle coasts the stack through a radiation belt. Only when the Bernal still flies with the Crew's mass aboard
     * and its route's worst Belt Roll is no worse than without the Crew.
     */
    private GameState boardTrial(GameState g, int me, String key) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (s == null || loc == null || !"leo".equals(loc.key()) || !GameData.get().map.leo.equals(s.node) || StateOps.hasMoved(g, key)) return null;
        GameState trial = Sim.asCurrent(g, me);
        try {
            Rpc.call(trial, "actions.transfer", Cmd.of("actions.transfer", "leo", key, List.of(loc.idx()), 0, 0).args());
            Engines.Handle e = routes.bestEngine(trial, me, key);
            HomeRoutes.HomeRoute r = e == null || e.net() < params.homeBernal.minNetThrust ? null : routes.homeRoute(trial, me, key, e, true, true);
            Engines.Handle e0 = routes.bestEngine(g, me, key);
            HomeRoutes.HomeRoute r0 = e0 == null ? null : routes.homeRoute(g, me, key, e0, true, true);
            // Aboard, the Crew's triangle can coast the Bernal through a belt (net 12-14: no card lost); never board for a worse belt.
            if (r == null || (r0 != null && r.plan().worstBelt > r0.plan().worstBelt)) return null;
        } catch (RuntimeException ex) {
            return null;
        }
        return trial;
    }

    /* ---------------------------------------------------------------- supports */

    /** What the Bernal Stack lacks to be Operational: "generator", "reactor" or "radiator" (a generator when unclear). */
    /** The marker of a stage -1 assessment whose step is shedding a card, not adding one ({@link #shedCandidates}). */
    static final String SHED = "shed";

    /** Is the Bernal card of stack {@code s} supported and Operational where it stands? */
    static boolean bernalSupported(Stack s) {
        int bi = BernalStack.indexOfCard(s.cards);
        if (bi < 0) return false;
        Cards.Analysis an = Cards.analyze(s.cards, GameData.get().map.zoneOf(s.node));
        return an.supported[bi] && Cards.operational(an, bi);
    }

    /**
     * The cards of Bernal Stack {@code s} it can do without (the Bernal card stays Operational after each one's removal, taken alone), the
     * heaviest first: what a stack too heavy for its thrust sheds to the Hand, one at a time.
     */
    static List<Integer> shedCandidates(Stack s) {
        List<Integer> out = new ArrayList<>();
        List<CardInst> spare = new ArrayList<>();
        String zone = GameData.get().map.zoneOf(s.node);
        for (CardInst c : s.cards) {
            if (c.crew != null || c.uid == null || BernalStack.isBernalCard(c)) continue;
            List<CardInst> rest = new ArrayList<>(s.cards);
            rest.remove(c);
            int bi = BernalStack.indexOfCard(rest);
            Cards.Analysis an = Cards.analyze(rest, zone);
            if (bi >= 0 && an.supported[bi] && Cards.operational(an, bi)) spare.add(c);
        }
        spare.sort(java.util.Comparator.comparingInt((CardInst c) -> Cards.massOf(c)).reversed());
        for (CardInst c : spare) out.add(c.uid);
        return out;
    }

    static String missingInStack(GameState g, Player p, Stack s) {
        CardDb db = GameData.get().cards;
        Cards.Analysis an = Cards.analyze(s.cards, GameData.get().map.zoneOf(s.node));
        int bi = BernalStack.indexOfCard(s.cards);
        if (bi < 0) return "generator";
        if (an.supported[bi]) return Cards.chainTherms(an, Cards.chain(an, bi, null)) > an.therms ? "radiator" : "generator";
        String why = String.join(" ", an.reasons.get(bi));
        if (why.contains("generator")) {
            for (int j = 0; j < s.cards.size(); j++) {
                CardInst c = s.cards.get(j);
                if (c.crew == null && "generator".equals(db.deckOf(c.id)) && !an.supported[j] && String.join(" ", an.reasons.get(j)).contains("reactor")) return "reactor";
            }
            return "generator";
        }
        if (why.contains("reactor")) return "reactor";
        if (why.contains("radiator") || why.contains("therm")) return "radiator";
        return "generator";
    }

    /** A Hand card of {@code deck} that would do for the Bernal (a good generator for a generator), or -1. */
    static int supportInHand(GameState g, Player p, String deck) {
        CardDb db = GameData.get().cards;
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id) || !deck.equals(db.deckOf(id))) continue;
            if ("generator".equals(deck) && !BernalKit.goodGenerator(g, p, id)) continue;
            return i;
        }
        return -1;
    }

    private static List<Integer> supportsAndBernal(GameState g, Player p) {
        CardDb db = GameData.get().cards;
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id)) continue;
            String d = db.deckOf(id);
            if ("bernal".equals(d) || ("generator".equals(d) && BernalKit.goodGenerator(g, p, id)) || "reactor".equals(d) || "radiator".equals(d)) out.add(i);
        }
        return out;
    }

    /** What boosting these Hand cards costs now (memoised by the cards). */
    private int quote(GameState g, int me, List<Integer> idxs) {
        Player p = g.players.get(me);
        List<String> ids = new ArrayList<>();
        for (int i : idxs) ids.add(p.hand.get(i));
        Object mk = List.of("quote", me, ids);
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return (Integer) m.get(mk);
        int cost;
        try {
            GameState c = Sim.asCurrent(g, me);
            List<Operations.BoostItem> bis = new ArrayList<>();
            for (int i : idxs) bis.add(new Operations.BoostItem(i, null));
            cost = Operations.boostQuote(c, bis, false, null);
        } catch (RuntimeException e) {
            cost = BERNAL_COST;
        }
        if (m != null) m.put(mk, cost);
        return cost;
    }

    /** What boosting a card not in the Hand would cost (the top Bernal), quoted on a copy with the card added to the Hand. */
    private int cardQuote(GameState g, int me, String cardId) {
        Object mk = List.of("cardQuote", me, cardId);
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return (Integer) m.get(mk);
        int cost;
        try {
            GameState c = Sim.asCurrent(g, me);
            Player p = c.players.get(me);
            p.hand.add(cardId);
            cost = Operations.boostQuote(c, List.of(new Operations.BoostItem(p.hand.size() - 1, null)), false, null);
        } catch (RuntimeException e) {
            cost = BERNAL_COST;
        }
        if (m != null) m.put(mk, cost);
        return cost;
    }

    /* ---------------------------------------------------------------- card values */

    /**
     * Bernal 100; a good generator 40; a radiator 15 while a Bernal is owned and not anchored; a reactor 10 while a generator in
     * the Hand needs one. Once a bundle is chosen (stage 3) the supports outside it are spare: their sale pays for the boost. A card of
     * the deck a Bernal Stack that cannot fly lacks is worth a good generator (seed 19 P1 Y29 sold the card it had researched for the ferry).
     */
    @Override public double cardValue(GameState g, int me, String cardId) {
        Player p = g.players.get(me);
        if (!active(g, me) || Contracts.isContract(cardId)) return 0;
        if (lackedByTheStack(g, me, cardId)) return 40;
        int at = p.hand.indexOf(cardId);
        if (at >= 0 && !"bernal".equals(GameData.get().cards.deckOf(cardId)) && BernalKit.handIndex(p, "bernal") >= 0 && BernalKit.bernalStack(p) == null) {
            BernalKit.Bundle b = kit.bundle(g, me);
            if (b != null && !b.handIdxs().contains(at)) return 0;
        }
        return switch (GameData.get().cards.deckOf(cardId)) {
            case "bernal" -> 100;
            case "generator" -> BernalKit.goodGenerator(g, p, cardId) ? 40 : 0;
            case "radiator" -> BernalKit.ownsBernal(p) ? 15 : 0;
            case "reactor" -> BernalKit.generatorNeedsReactor(p) ? 10 : 0;
            default -> 0;
        };
    }

    /** A Bernal Stack of ours cannot fly and lacks a support of this card's deck. */
    private boolean lackedByTheStack(GameState g, int me, String cardId) {
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        String deck = GameData.get().cards.deckOf(cardId);
        if (s == null || !List.of("generator", "reactor", "radiator").contains(deck)) return false;
        Engines.Handle e = routes.bestEngine(g, me, BernalKit.keyOf(p, s));
        return (e == null || e.net() < params.homeBernal.minNetThrust) && deck.equals(missingInStack(g, p, s));
    }
}
