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
import java.util.HashMap;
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

    /** HomeLab: while the driver flies our unanchored Home Bernal to its Lab promotion and back, this goal stays out of its way. */
    private java.util.function.BooleanSupplier mute;

    /** HomeLab: {@code m} true = the goal is inactive (null: never muted). */
    public void mute(java.util.function.BooleanSupplier m) { this.mute = m; }

    @Override public boolean active(GameState g, int me) {
        if (mute != null && mute.getAsBoolean()) return false;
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
            case -1 -> {
                if (stranded(g, me, a)) yield FROM_KIT;
                List<String> left = new ArrayList<>(oneCardFromHome(g, me, a) ? List.of("kit", "anchored") : List.of("kit", "atOrbit", "anchored"));
                // Change 89: each support still needed beyond the next one is a kit stage of its own (seed 81 P0 Y25-Y42, 2026-11-08: the stack
                // needed 3 Therms, Qu Tube in the Hand gave 2; its boost changed no stage, scored 0.02-0.04 and lost to boosts for room in the Hand;
                // seed 83 P0 Y9-Y29: two reactors, then two radiators, the Home Bernal in Y37).
                Stack at = a.key() == null ? null : p.stacks.get(a.key());
                String d = a.missingDeck();
                if (at != null && ("radiator".equals(d) || "reactor".equals(d) || "generator".equals(d)))
                    for (int k = supportsShort(g, p, at); k > 1; k--) left.add(0, "kit");
                if (SWAP.equals(d)) left.add(0, "kit"); // change 96: the swap is two steps, the card out and the Hand's in; the first is a stage done
                // Change 97: the missing support not in the Hand is researched first, a stage of its own (seed 101 P1 Y12-Y28, 2026-11-08: the
                // Bernal at LEO a radiator short, only Li Heatsink Fountain in the Hand; "research a radiator for the Bernal" changed no stage,
                // scored -0.002 and lost to 13 Fundraises of +1; the Home anchored in Y30).
                if (at != null && StateOps.atBank(p, at.node) && ("radiator".equals(d) || "reactor".equals(d) || "generator".equals(d)) && supportInHand(g, p, d, at) < 0)
                    left.add(0, "kit");
                // OT-23: each sale the barred research waits for is a stage of its own - else a sale for its room changed no stage and lost to
                // Fundraise (j5-s89026 P1 Y11-Y23 with the price counting the sales)
                if (at != null && a.detail().startsWith("research a ") && a.detail().contains("for the Bernal at LEO"))
                    for (int k = leoRoomSales(g, me); k > 0; k--) left.add(0, "kit");
                // Change 334 (expansion-22, HUB-19): a Hand support that needs supports of its own (a reactor's radiator) is one stage more than
                // the stages after its boost - read on a copy with it aboard - so its boost is a stage done. Seed 98276 (loop g104) P1 Y7-Y51: the
                // Bernal at LEO a reactor short, Supercritical Water Fission in the Hand; aboard, the stack still needed a radiator nobody held, so
                // the reading went 3 kit stages -> 4 and "boost a reactor and transfer it into the Bernal" scored home-bernal -0.72 every year,
                // 45 years with 7 -> 42 Aquas and no Home Bernal (the factory network waits for one).
                if (at != null && StateOps.atBank(p, at.node) && ("radiator".equals(d) || "reactor".equals(d) || "generator".equals(d)) && !IN_AFTER.get()) {
                    int hi = homeSupportInHand(g, me, d, a.key());
                    List<String> after = hi < 0 ? null : stagesAfterBoost(g, me, a.key(), hi);
                    if (after != null) {
                        long kitsAfter = after.stream().filter("kit"::equals).count(), kitsNow = left.stream().filter("kit"::equals).count();
                        for (long k = kitsNow; k < kitsAfter + 1; k++) left.add(0, "kit");
                    }
                }
                yield left;
            }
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

    /** Change 334: inside {@link #stagesAfterBoost}'s reading of the copy. */
    private static final ThreadLocal<Boolean> IN_AFTER = ThreadLocal.withInitial(() -> false);

    /** Change 334: the stages left on a copy where Hand card {@code hi} is aboard stack {@code key} (its boost and transfer done); null when it does not fit. */
    private List<String> stagesAfterBoost(GameState g, int me, String key, int hi) {
        GameState c = com.hf4all.game.bot.Sim.asCurrent(g, me);
        Player cp = c.players.get(me);
        Stack st = cp.stacks.get(key);
        if (st == null || hi >= cp.hand.size()) return null;
        st.cards.add(CardInst.patent(cp.hand.remove(hi), "w", com.hf4all.game.engine.Operations.newUid(c)));
        IN_AFTER.set(true);
        try {
            StateOps.syncDry(cp, key);
            return stagesLeft(c, me);
        } catch (com.hf4all.game.engine.RuleError e) {
            return null;
        } finally {
            IN_AFTER.set(false);
        }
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
        // The miscount hunt (2026-11-08, seed 109 P1 Y9-Y11): only when their sales open the Hand - the academia limit bars research from 4 patents
        // on (I2a); one spare card among 6 patents was read as the room, so its sale "for the Bernal boost" lost the kit stage (7 -> 8).
        int spares = 0;
        for (int i = 0; i < p.hand.size(); i++) if (!Contracts.isContract(p.hand.get(i)) && !b.handIdxs().contains(i) && spare.contains(i)) spares++;
        if (spares > 0 && Contracts.patentHand(p) - spares < 4) return false;
        // The Aquas pay for the Bernal with some of its supports: that partial boost opens the Hand, nothing is barred (seed 29 P0 Y4-Y13,
        // 2026-11-06: the sale of the spare radiator beside the bundle gave the Aquas for it, yet lost the kit stage and was never made).
        return partialBoost(g, me, b.handIdxs()) == null;
    }

    /**
     * The stage -1 Bernal stands on a free Home Orbit, a support short: its orbit is reached, whatever the ferry costs, and its write-off loses that stage
     * (change 73: seed 47 P0 Y19, 2026-11-07, at 91 a generator short, the ferry dearer than the rebuild counted the stack as stranded, the same distance
     * as the Bernal card in the Hand; the stuck-ship goal wrote it off, the rebuild anchored in Y39).
     */
    private boolean oneCardFromHome(GameState g, int me, Assessment a) {
        Stack at = a.key() == null ? null : g.players.get(me).stacks.get(a.key());
        return at != null && BernalStack.isHomeOrbit(at.node) && !HomeRoutes.taken(g, at.node, me);
    }

    /** A Bernal Stack in space with no way home (its price is its write-off and rebuild): nothing of it counts as done. */
    private boolean stranded(GameState g, int me, Assessment a) {
        return a.key() != null && (a.detail().contains("write-off") || Math.abs(a.price() - rebuild(g, me, a.key())) < 1e-9);
    }

    /* ---------------------------------------------------------------- the stages */

    private double boostShare(Player p, int cost) { return cur.turns(1) + cur.fullAquas(Math.max(0, cost + BernalKitGoal.fuelMoney(params) - p.aquas)); }

    private double researchShare(GameState g, Player p, String deck) {
        return cur.turns(1) + cur.aquas(params.research.assumedCost) + (BernalKit.uselessTop(g, p, deck) ? cur.turns(1) : 0);
    }

    /**
     * OT-23 ({@code opening.leoRoomSale}): the sales the research of the Bernal at LEO's support waits for - the patents above the academia limit
     * (I2a: research from fewer than 4), 0 when it may bid or the flag is off.
     */
    int leoRoomSales(GameState g, int me) {
        if (!params.opening.leoRoomSale || Operations.canBid(g, me)) return 0;
        return Math.max(0, Contracts.patentHand(g.players.get(me)) - 3);
    }

    /**
     * OT-23 (GT-29): the Hand card to sell for the room of the research of {@code deck}: the least valued Hand card of that deck (the goal
     * researches it because it turned those down for the stack), else the one this goal reads best on a copy - a stage fewer ({@link #distance}:
     * the room, no support short more), then the lowest price, then the least valued card; null when no sale gains a stage. gw-to-tw k10-s52292 P1 Y9-Y70: Lofstrom Loop alone at LEO, four generators
     * and the Steel / Pb-Bi radiator in the Hand, the one sale tried was the radiator; o1-s89026 P1 Y11: Magnetocaloric Refrigerator, "surplus"
     * by the missing chain, scored home-bernal -0.37 (a support short more).
     */
    String leoSurplus(GameState g, int me, Stack s, String deck) {
        Player p = g.players.get(me);
        if (BernalStack.indexOfCard(s.cards) < 0) return null;
        // the Hand's cards of the deck researched are the ones this goal already turned down for the stack: the least valued goes first
        String rejected = null;
        double rejectedValue = Double.MAX_VALUE;
        for (String id : p.hand) {
            if (Contracts.isContract(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null || !deck.equals(GameData.get().cards.deckOf(id))) continue;
            double value = ctx != null ? ctx.cardValue(g, me, id) : cardValue(g, me, id);
            if (value < rejectedValue) { rejected = id; rejectedValue = value; }
        }
        if (rejected != null) return rejected;
        double now = distance(g, me);
        String best = null;
        double bestDist = Double.MAX_VALUE, bestPrice = Double.MAX_VALUE, bestValue = Double.MAX_VALUE;
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
            GameState c = Sim.copy(g);
            c.players.get(me).hand.remove(i);
            double dist = distance(c, me), price = assess(c, me).price();
            if (dist > now - 1e-9) continue; // a sale of a card it needs adds the stage the room took off: no gain
            double value = ctx != null ? ctx.cardValue(g, me, id) : cardValue(g, me, id);
            boolean better = dist < bestDist - 1e-9 || (dist < bestDist + 1e-9 && (price < bestPrice - 1e-9 || (price < bestPrice + 1e-9 && value < bestValue)));
            if (better) { best = id; bestDist = dist; bestPrice = price; bestValue = value; }
        }
        return best;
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
            boolean deadOnArrival = StateOps.atBank(p, s.node) && bernalSupported(s) && !holdsAfterFlight(s);
            // Change 131: a Bernal already on a free Home Orbit and Operational there anchors, whatever its thrust - it has nowhere to fly (seed 109 fix124
            // P1 Y43-Y84: the Rectenna ferried to the Bernal at Lagrange #80 left it net 0, the hand-over read "too heavy to fly: shed a spare card" and
            // scored nothing, the Crew flew the Rocket off for upgrades; no Home Bernal in the game).
            if (!deadOnArrival && BernalStack.isHomeOrbit(s.node) && bernalSupported(s) && BernalStack.anchorOpt(g, p, key, false).ok)
                return new Assessment(5, anchor, "at " + s.node + ", anchor", null, key);
            if (!deadOnArrival && eng != null && eng.net() >= params.homeBernal.minNetThrust) {
                if (BernalStack.isHomeOrbit(s.node) && BernalStack.anchorOpt(g, p, key, false).ok) return new Assessment(5, anchor, "at " + s.node + ", anchor", null, key);
                HomeRoutes.HomeRoute r = routes.homeRoute(g, me, key, eng);
                String refused = routes.lastRefusal();
                if (r == null && refused != null) // a safe route may come with another season or another free orbit: wait with the fuel (house rule)
                    return new Assessment(4, cur.turns(FLIGHT_TURNS) + cur.aquas(FLIGHT_TANKS) + anchor, "waiting: every route to a free Home Orbit crosses a belt (" + refused + ")", null, key);
                if (r == null && FuelTrack.fuelSteps(s.fuel) == 0 && !StateOps.atBank(p, s.node)) return fuelFerryAssessment(g, me, s, key, eng, anchor);
                if (r == null) {
                    Swap sw = swapAtBank(g, me, key);
                    if (sw != null) return new Assessment(-1, cur.turns(1) + boostShare(p, quote(g, me, List.of(sw.handIdx()))) + fly + anchor, "no free Home Orbit with "
                            + GameData.get().cards.def(sw.out()).front().name + ": swap it for " + GameData.get().cards.def(sw.in()).front().name + " at the Bank", SWAP, key);
                    return new Assessment(4, rebuild(g, me, key), "no free Home Orbit reachable from " + s.node + ": write-off", null, key);
                }
                int shortBy = Math.max(0, r.load() - (p.aquas - params.economy.reserveAquas));
                return new Assessment(4, cur.turns(r.plan().turns) + cur.aquas(r.load()) + cur.fullAquas(shortBy) + r.risk() + anchor, "fly " + s.node + " -> " + r.orbit() + " in " + r.plan().turns + " Turns, load " + r.load()
                        + (r.pLoss() > 0 ? String.format(java.util.Locale.ROOT, ", belt loss p=%.2f", r.pLoss()) : ""), null, key);
            }
            // Operational but too weak to fly: the stack is too heavy for the Bernal card's thrust (game C of 2026-11-04, P2: generator after
            // generator went into a Bernal of Mass 32 and net 0 for 40 years) - shed a spare card, never add one.
            // Change 87: no engine at all from an Operational Bernal card with a triangle is the same weight (seed 81 P0 Y10-Y84, 2026-11-08:
            // Mass 30 on a thrust-3 Bernal at LEO hid its engine, so the stack read as "not Operational" and took support after support aboard).
            if (!deadOnArrival && (eng != null || heavyNoEngine(s)) && bernalSupported(s)) {
                String net = eng == null ? "none" : String.valueOf(eng.net());
                List<Integer> shed = flyingShed(g, me, key);
                if (shed != null) return new Assessment(-1, cur.turns(1) + fly + anchor, "too heavy to fly (net " + net + ", Mass " + StateOps.cargoMass(p, key) + "): shed a spare card", SHED, key);
                return new Assessment(-1, rebuild(g, me, key), "too weak to fly (net " + net + ") with nothing to shed: write-off", null, key);
            }
            // Not Operational: the missing support, boosted to LEO and transferred into the stack.
            String deck = deadOnArrival ? "radiator" : missingInStack(g, p, s);
            if (!StateOps.atBank(p, s.node)) return ferryAssessment(g, me, s, key, deck, anchor);
            int hi = homeSupportInHand(g, me, deck, key);
            Heavy heavy = supportVerdict(g, me, deck, key, hi);
            // A support aboard swapped for a Hand card of its deck flies the stack where no single card added does (hand b37 s35884 P2 Y21-Y84:
            // L4 Antimatter Factory + Brayton + Project Orion + Bubble Membrane + Qu Tube at LEO a Therm short; each Hand radiator over Mass
            // 23, "research a radiator" for a light one 50 years while Mo / Li Heat Pipe for Qu Tube flew it - no Home Bernal, no Factory, VP 6).
            if (heavy != Heavy.FINE || hi < 0) {
                Swap sw = swapAtBank(g, me, key);
                if (sw != null) return new Assessment(-1, cur.turns(1) + boostShare(p, quote(g, me, List.of(sw.handIdx()))) + fly + anchor, "not Operational at LEO: swap "
                        + GameData.get().cards.def(sw.out()).front().name + " for " + GameData.get().cards.def(sw.in()).front().name + " at the Bank", SWAP, key);
            }
            if (heavy == Heavy.NONE) return new Assessment(-1, rebuild(g, me, key), "no " + deck + " lets the Bernal at LEO fly (Mass " + StateOps.cargoMass(p, key) + "): write-off", null, key);
            if (heavy == Heavy.RESEARCH) hi = -1;
            if (hi >= 0 && tooWeakWith(g, me, key, p.hand.get(hi)))
                return new Assessment(-1, rebuild(g, me, key), "too weak to fly even with the " + deck + " aboard, nothing to shed: write-off", null, key);
            if (hi >= 0) return new Assessment(-1, boostShare(p, quote(g, me, List.of(hi))) + fly + anchor, "boost a " + deck + " into the Bernal at LEO", deck, key);
            int sales = leoRoomSales(g, me);
            return new Assessment(-1, researchShare(g, p, deck) + cur.turns(sales) + boostShare(p, SUPPORT_COST) + fly + anchor, "research a " + deck + " for the Bernal at LEO"
                    + (sales > 0 ? " (" + sales + " sale(s) for the academia limit first)" : ""), deck, key);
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
                return new Assessment(3, cur.turns(1) + cur.fullAquas(Math.max(0, need - p.aquas - spare)) + flight + cur.aquas(Math.max(0, fm - params.economy.reserveAquas)) + anchor, /* the tanks are spent in stage 4 too */ "boost " + b.names() + " for " + b.cost() + " + " + fm + " fuel money, have " + p.aquas + wait, null, null);
            }
            if (params.opening.bundleFirst && g.sim == null) prewarmCompletions(g, me); // OT-14: the verdicts before the planner's simulations ask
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
        List<Integer> chosen = partialBoost(g, me, parts);
        if (chosen == null) return List.of();
        List<String> ids = cardIds(p, chosen);
        if (params.opening.bundleFirst && Boolean.FALSE.equals(completionFlies(g, me, ids))) return roomSale(g, me, parts); // OT-14
        return List.of(Asks.transport(this, params, TransportGoal.args("bernal", BernalStack.freeFigures(p).get(0), "home-orbit", null), TransportGoal.Plan.boost(ids, "bernal", null, 0, flightCheck(ids)),
                "boost the Bernal with " + (chosen.size() - 1) + " of its supports " + ids + " for " + quote(g, me, chosen) + " Aquas: the academia limit bars the next research, the rest follows at LEO"));
    }

    /**
     * OT-14: the check of a Bernal boost from the Hand before a bundle flies (a partial boost, the Bernal with all its cards) at its execution -
     * a stored plan made in the planner's simulations, where no completion is searched, still meets the real Turn's verdict (round v1:
     * v1-s17380 P0 Y7 "none flies home", yet the boost went up and was written off at LEO as before). Null with opening.bundleFirst off.
     */
    private BoostLeaf.Plan flightCheck(List<String> going) {
        if (!params.opening.bundleFirst) return null;
        return new BoostLeaf.Plan((gg, pi) -> Boolean.FALSE.equals(completionFlies(gg, pi, going)) ? "no flying bundle of the Bernal holds " + going + " (OT-14)" : null);
    }

    /**
     * OT-14: the stage-2 boosts' verdicts read on the real position, before the planner plans (its simulations never search; they read these by
     * the same Hand). Round v3 (49415e58): the verdicts said "none flies home" for the three write-off seats, yet only after the plan - the
     * planner's simulations had read none and planned the boost, which went up (v3-s34030 P0 Y8, v3-s17380 P0 Y7).
     */
    private void prewarmCompletions(GameState g, int me) {
        Player p = g.players.get(me);
        if (g.turn == null || g.turn.op != null || Operations.canBid(g, me) || BernalStack.freeFigures(p).isEmpty()) return;
        List<Integer> parts = supportsAndBernal(g, p);
        List<Integer> chosen = partialBoost(g, me, parts);
        if (chosen != null) completionFlies(g, me, cardIds(p, chosen));
        if (parts.size() >= 4) completionFlies(g, me, cardIds(p, parts));
    }

    /** OT-14: in place of a boost no completion flies home - the sale of the Bernal's least needed card for the next research's room. */
    private List<Boost> roomSale(GameState g, int me, List<Integer> parts) {
        Player p = g.players.get(me);
        String least = surplusCard(g, p) == null ? leastNeeded(g, p, parts) : null;
        return least == null ? List.of() : List.of(Asks.sale(this, params, least, "room for the next research: no flying bundle of the Bernal holds the cards that would go up"));
    }

    /** OT-14: the kit.bundle readings a completion search may spend before it gives up (unknown: the boost as before). */
    static final int COMPLETION_BUDGET = 300;

    /** OT-14: the verdicts of the real Turns, by the position they read (the planner's simulations reuse them, never search). */
    private final Map<Object, Boolean> completions = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * OT-14: does some completion of the Hand Bernal's missing chain - one card per missing deck after another, from the cards still in those
     * decks - make a bundle that flies home ({@link BernalKitGoal#bundle}, its route to a free Home Orbit included)? TRUE when one does, FALSE
     * when none does, null when the search stops at {@link #COMPLETION_BUDGET} readings or the chain is longer than two (the boost as before).
     * Searched on the real Turn only; a simulation reads the real Turn's verdict for the same Hand, else null.
     */
    Boolean completionFlies(GameState g, int me, List<String> going) {
        Player p = g.players.get(me);
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi < 0 || BernalStack.freeFigures(p).isEmpty()) return null;
        StringBuilder taken = new StringBuilder();
        for (String o : params.homeBernal.homeOrbits) if (HomeRoutes.taken(g, o, me)) taken.append(o).append(',');
        Object key = List.of("ot14", me, List.copyOf(p.hand), List.copyOf(going), BernalStack.freeFigures(p), taken.toString());
        if (completions.containsKey(key)) return completions.get(key);
        if (g.sim != null) return null;
        List<String> missing = missingChain(g, p, p.hand, bi);
        Boolean out;
        if (missing.isEmpty()) out = true;
        else if (missing.size() > 2) out = null;
        else {
            GameState c = Sim.asCurrent(g, me);
            int[] budget = {COMPLETION_BUDGET};
            out = completes(c, me, c.players.get(me).hand.get(bi), going, 2, budget);
            if (out == Boolean.FALSE && budget[0] <= 0) out = null;
        }
        if (completions.size() > 500) completions.clear();
        if (out != null) completions.put(key, out);
        if (ctx != null && ctx.log() != null) ctx.log().note(g, me, ID + ": OT-14 completion of " + missing + " holding " + going + (out == null ? ": unknown" : out ? ": flies home" : ": none flies home"));
        return out;
    }

    /**
     * OT-14's search on the copy {@code c}: a flying bundle of the Hand as it is, else the next missing deck's cards one by one into the Hand,
     * {@code depth} decks deep. The bundle is read at every step: the missing chain can still name a deck the bundles fly without (the probe
     * of the Hand M2B170 CG110 CX084 CD103 CD093: with any of 7 of the 10 radiators the bundles fly, the chain still read "missing [generator]").
     */
    private Boolean completes(GameState c, int me, String bernal, List<String> going, int depth, int[] budget) {
        Player cp = c.players.get(me);
        budget[0]--;
        for (BernalKit.Bundle b : BernalKit.bundles(c, me)) {
            List<String> ids = new ArrayList<>();
            for (int i : b.handIdxs()) ids.add(cp.hand.get(i));
            if (!ids.containsAll(going)) continue;
            budget[0]--;
            if (kit.route(c, me, b) != null) return true;
            if (budget[0] <= 0) return false;
        }
        List<String> missing = missingChain(c, cp, cp.hand, cp.hand.indexOf(bernal));
        if (depth <= 0 || missing.isEmpty()) return false;
        List<String> deck = c.decks.get(missing.get(0));
        if (deck == null) return false;
        for (String id : new java.util.LinkedHashSet<>(deck)) {
            if (budget[0] <= 0) return false;
            cp.hand.add(id);
            try {
                if (Boolean.TRUE.equals(completes(c, me, bernal, going, depth - 1, budget))) return true;
            } finally {
                cp.hand.remove(cp.hand.size() - 1);
            }
        }
        return false;
    }

    /** The Hand indices of {@link #partialBoostAsks}'s boost (the Bernal and the supports the Aquas pay for, the cheapest first), or null. */
    private List<Integer> partialBoost(GameState g, int me, List<Integer> parts) {
        Player p = g.players.get(me);
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi < 0 || !parts.contains(bi) || BernalStack.freeFigures(p).isEmpty() || quote(g, me, parts) <= p.aquas) return null;
        List<Integer> chosen = new ArrayList<>(List.of(bi));
        if (quote(g, me, chosen) > p.aquas) return null;
        List<Integer> rest = new ArrayList<>(parts);
        rest.remove(Integer.valueOf(bi));
        rest.sort(java.util.Comparator.comparingInt(i -> quote(g, me, List.of(i))));
        for (int i : rest) {
            List<Integer> more = new ArrayList<>(chosen);
            more.add(i);
            if (quote(g, me, more) <= p.aquas) chosen = more;
        }
        return Contracts.patentHand(p) - chosen.size() >= 4 ? null : chosen;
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
                // OT-14 (opening.bundleFirst): no Bernal goes up in stage 2 when no completion of its missing chain from the decks' cards
                // flies home - at the academia limit the room for the next research comes from a sale. The partial boosts of stage 2 (rounds
                // f1 j1 k2 h3 pA pB rA rB): 12 seats, the Home Bernal in Y25.6 on average, 6 of them written off at LEO ("no radiator lets the
                // Bernal at LEO fly (Mass 14)", "no free Home Orbit reachable from 90") and boosted again, Home in Y27-Y38 (pA-s17380 P0,
                // pA-s34030 P0, pA-s58945 P1 boosted three times); the 47 partial boosts of stage 3 (a flying bundle known) anchored in Y15.4.
                // A ban of every stage-2 boost (b545b556) left sB-s94417 P0 with no Home by Y40 and 68 Aquas: its L4 Antimatter Factory
                // needs more supports than the Hand holds under the limit, the boost is its only way up (j1-s94417 P0 anchored in Y18 so).
                if (opFree && !Operations.canBid(g, me) && parts.size() >= 4 && !BernalStack.freeFigures(p).isEmpty()) {
                    // The Bernal's own cards fill the Hand: no sale opens the research (I2a), so they go up and the rest follows into the stack at LEO (seed 7 P0 Y7-Y27, seed 11 P1 Y9-Y41).
                    int cost = quote(g, me, parts);
                    out.add(Asks.aquas(this, params, cost, g.year, "the Bernal's cards out of the Hand"));
                    boolean grounded = params.opening.bundleFirst && Boolean.FALSE.equals(completionFlies(g, me, cardIds(p, parts))); // OT-14
                    if (grounded) out.addAll(roomSale(g, me, parts));
                    else if (p.aquas >= cost) out.add(Asks.transport(this, params, TransportGoal.args("bernal", BernalStack.freeFigures(p).get(0), "home-orbit", null),
                            TransportGoal.Plan.boost(cardIds(p, parts), "bernal", null, 0, flightCheck(cardIds(p, parts))), "boost the Bernal and its supports " + cardIds(p, parts) + ": the academia limit bars the next research"));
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
                    if (surplus != null && b.handIdxs().contains(p.hand.indexOf(surplus))) surplus = null; // a card of the bundle is needed (seed 29 P0 Y5: Rankine MHD)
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
                    // Change 202: a Bernal whose anchoring in a Home Orbit is an Epic Hazard (Lofstrom Loop, GEO Elevator) flies there only with the
                    // FINAO in the purse besides the tanks: it never arrives to wait or to roll (the user's rule of 2026-11-10).
                    int finao = !flights.isEmpty() && epicAnchoring(g, me, a.key()) ? com.hf4all.game.bot.EpicHazards.cost(g, p, 0) : 0;
                    if (finao > 0) {
                        Engines.Handle eng = routes.bestEngine(g, me, a.key());
                        HomeRoutes.HomeRoute r = eng == null ? null : routes.homeRoute(g, me, a.key(), eng);
                        int need = (r == null ? FLIGHT_TANKS : r.load()) + finao + params.economy.reserveAquas;
                        if (g.war != null || com.hf4all.game.engine.Actions.finaoPurse(g, p, true) < need) {
                            flights = List.of();
                            out.add(Asks.aquas(this, params, need, g.year, "the Home Bernal's flight tanks and the FINAO of its anchoring (" + need + ")"));
                            if (opFree) out.add(Asks.sale(this, params, "money for the Bernal's flight and its FINAO"));
                        }
                    }
                    out.addAll(flights);
                    // Ready to fly but short of the tanks' money: the flight asks come back empty (no affordable route) and the goal would otherwise
                    // ask for nothing at all - its importance serving no one while the purse goes to engines (seed 7 P0 Y21-Y29, 2026-11-04: a Bernal
                    // at LEO with 0-5 Aquas for nine years, the plan researching and boosting thrusters). The Aquas ask carries the demand instead.
                    // OT-06: waiting at the Bank for the red season to end, the tanks' Aquas are gathered meanwhile
                    if (flights.isEmpty() && a.detail().startsWith("waiting") && a.detail().contains("red season") && StateOps.atBank(p, p.stacks.get(a.key()).node)
                            && p.aquas < FLIGHT_TANKS + params.economy.reserveAquas) {
                        out.add(Asks.aquas(this, params, FLIGHT_TANKS + params.economy.reserveAquas, g.year, "the Home Bernal's flight tanks once the red season ends"));
                        if (opFree) out.add(Asks.sale(this, params, "money for the Bernal's flight tanks"));
                    }
                    if (flights.isEmpty() && a.detail().startsWith("fly ")) {
                        Engines.Handle eng = routes.bestEngine(g, me, a.key());
                        HomeRoutes.HomeRoute r = eng == null ? null : routes.homeRoute(g, me, a.key(), eng);
                        int need = (r == null ? FLIGHT_TANKS : r.load()) + params.economy.reserveAquas;
                        if (p.aquas < need) {
                            out.add(Asks.aquas(this, params, need, g.year, "the Home Bernal's flight tanks (" + (r == null ? FLIGHT_TANKS : r.load()) + ")"));
                            // Opening-01: the sale of a spare card is the fastest income (3 Aquas a Turn against Fundraise's 1); asked here it carries this
                            // goal's importance, else it scored as a spare card's small purse gain and lost to research and boosts (seed 139 P0 Y17-Y27).
                            if (opFree) out.add(Asks.sale(this, params, "money for the Bernal's flight tanks"));
                        }
                    }
                }
            }
            case -1 -> {
                Stack atOrbit = p.stacks.get(a.key());
                // Standing on a free Home Orbit one support short, the stack is one card from anchoring: never the write-off, whatever the ferry
                // costs (seed 19 P0 Y26, 2026-11-04: the Bernal reached L1 with the Crew, lacked a radiator, "the Crew cannot fly to fetch one" priced
                // as the rebuild and the whole Bernal was decommissioned on the spot; the rebuild then took the rest of the game).
                boolean oneCardFromHome = oneCardFromHome(g, me, a);
                // Change 204: with no ferry of any kind left (no Crew ship, no crewless ship, no thruster to research) the write-off and rebuild is the
                // way out even one card from Home: the goal must never ask for nothing while it holds the importance (seed 91215 P0 Y16-Y80).
                boolean deadEnd = a.detail().contains("cannot fly to fetch");
                if (a.price() >= rebuild(g, me, a.key()) - 1e-9 && (!oneCardFromHome || deadEnd)) out.add(Asks.writeOff(this, params, a.key(), false, a.detail())); // only a repair dearer than the rebuild: the coarse distance alone favours giving up (seed 7 P0 Y36: a ferry of 0.92, written off for 9 -> 7) (a Crew aboard: stuck-ship)
                String d = a.missingDeck();
                Stack bs = p.stacks.get(a.key());
                if (SWAP.equals(d)) { // change 96: the support that keeps it from every free Home Orbit to the Hand, the Hand's that reaches one into the Bernal
                    Swap sw = swapAtBank(g, me, a.key());
                    if (sw != null) {
                        out.add(Asks.writeOffCards(this, params, a.key(), List.of(sw.uid()), "swap " + GameData.get().cards.def(sw.out()).front().name + " for a support that reaches a free Home Orbit"));
                        out.add(Asks.boost(this, params, List.of(sw.in()), "leo", a.key(), 0, "boost " + GameData.get().cards.def(sw.in()).front().name + " into the Bernal (it reaches a free Home Orbit)"));
                    }
                } else if (SHED.equals(d)) { // too heavy to fly: the heaviest spare card to the Hand
                    List<Integer> shed = bs == null ? null : flyingShed(g, me, a.key());
                    if (shed != null) out.add(Asks.writeOffCards(this, params, a.key(), shed, "the Bernal is too heavy to fly: shed " + shed.size() + " spare card(s)"));
                } else if (d == null) {
                    out.add(Asks.writeOff(this, params, a.key(), false, a.detail()));
                } else {
                    int hi = bs != null && StateOps.atBank(p, bs.node) ? homeSupportInHand(g, me, d, a.key()) : supportInHand(g, p, d, bs);
                    if (bs != null && StateOps.atBank(p, bs.node) && supportVerdict(g, me, d, a.key(), hi) == Heavy.RESEARCH) hi = -1; // change 124: a lighter one (OT-19: one that reaches home)
                    boolean away = bs != null && !StateOps.atBank(p, bs.node);
                    boolean underway = ferried(g, me, d, bs) != null;
                    Stack r = p.stacks.rocket;
                    int at = r == null || bs == null || !r.node.equals(bs.node) ? -1 : supportIn(g, p, r, d, bs);
                    // The Rocket's card that makes the Bernal fly first; and the Hand's card asked for beside the handover, the plan weighs both (change 75:
                    // seed 47 P0 Y36-Y84, 2026-11-07, the Rocket at LEO carried Photon Tether Rectenna: handed over, the Bernal reached no free Home Orbit,
                    // a write-off; that handover was the only ask, and H2-O2 Fuel Cell in the Hand was never boosted: no Home Bernal in the game).
                    if (at >= 0 && !makesItFly(bs, r.cards.get(at)))
                        for (int i = 0; i < r.cards.size(); i++) if (r.cards.get(i).crew == null && d.equals(GameData.get().cards.deckOf(r.cards.get(i).id)) && makesItFly(bs, r.cards.get(i))) { at = i; break; }
                    boolean room = bs == null || hi < 0 || StateOps.cargoMass(p, a.key()) + Cards.massOf(CardInst.patent(p.hand.get(hi), "w", 0)) <= FuelTrack.MAX_MASS; // the Fuel Strip ends at 32
                    if (at >= 0) out.add(Asks.transfer(this, params, "rocket", a.key(), List.of(r.cards.get(at).uid), "hand the " + d + " to the Bernal"));
                    if (at >= 0 && away) { } // the Rocket is there: no ferry besides
                    else if (away && (hi >= 0 || underway)) out.addAll(ferryAsks(g, me, a.key(), d, a));
                    else if (hi >= 0 && bs != null && room) {
                        out.add(Asks.boost(this, params, List.of(p.hand.get(hi)), "leo", a.key(), 0, "boost a " + d + " and transfer it into the Bernal"));
                        // Short of the boost's money nothing asked for it, and the purse went to cards boosted for room in the Hand (seed 7 P1 Y10-Y30, 2026-11-05: a Bernal at LEO, 4 Aquas short of its radiator for twenty years).
                        int cost = quote(g, me, List.of(hi));
                        if (p.aquas < cost) {
                            out.add(Asks.aquas(this, params, cost, g.year, "the Bernal's " + d + " boost (" + cost + ")"));
                            if (opFree) out.add(Asks.sale(this, params, "money for the Bernal's " + d + " boost")); // opening-01, as the flight tanks
                        }
                    }
                    else if (hi < 0 && at < 0) {
                        if (AcquireCardLeaf.available(g, me, d)) out.add(Asks.research(this, params, d, false, "research a " + d + " for the Bernal"));
                        if (opFree && !away && leoRoomSales(g, me) > 0) { // OT-23
                            String spare = bs == null ? null : leoSurplus(g, me, bs, d);
                            if (spare != null) out.add(Asks.sale(this, params, spare, "under the academia limit: room for the Bernal's " + d + " research"));
                        }
                    }
                }
            }
            case 5 -> {
                out.add(Asks.anchor(this, params, a.key(), BernalKit.bernalStack(p).node, "anchor the Home Bernal at " + BernalKit.bernalStack(p).node));
                // Change 202: an anchoring with an Epic Hazard waits for its FINAO (EpicHazards): its money is asked, a spare card's sale with it.
                if (BernalStack.anchorOpt(g, p, a.key(), false).epicHazard && com.hf4all.game.bot.EpicHazards.chooseAnchoring(g, me) == com.hf4all.game.bot.EpicHazards.Choice.WAIT) {
                    out.add(Asks.aquas(this, params, com.hf4all.game.bot.EpicHazards.cost(g, p, 0), g.year, "the FINAO of the anchoring's Epic Hazard"));
                    if (opFree) out.add(Asks.sale(this, params, "money for the FINAO of the anchoring"));
                }
            }
            default -> { }
        }
        return out;
    }

    private static List<String> cardIds(Player p, List<Integer> handIdxs) {
        List<String> out = new ArrayList<>();
        for (int i : handIdxs) out.add(p.hand.get(i));
        return out;
    }


    /** Change 202: would anchoring the Bernal Stack {@code key} in a Home Orbit be an Epic Hazard (Lofstrom Loop, GEO Elevator; read on a copy at 91)? */
    private static boolean epicAnchoring(GameState g, int me, String key) {
        GameState c = Sim.copy(g);
        Stack s = c.players.get(me).stacks.get(key);
        if (s == null) return false;
        s.node = "91";
        return com.hf4all.game.engine.BernalAbilities.anchoringNeedsEpicHazard(c, c.players.get(me), key);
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
        Object mk = List.of("beltLoss", me, key, at, uids, com.hf4all.game.model.StateCopy.fingerprint(s), List.copyOf(p.hand), p.aquas, String.valueOf(loc == null ? null : loc.key() + "@" + loc.node()), g.cyclePos);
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
        Object mk = List.of("fuelNeed", me, key, com.hf4all.game.model.StateCopy.fingerprint(s), g.cyclePos, String.valueOf(g.sites.size()));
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
        d += toLeo + cur.turns(out.turns) + cur.aquas(money) + cur.fullAquas(Math.max(0, money - (p.aquas - params.economy.reserveAquas)));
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
    private static String ferried(GameState g, int me, String deck) { return ferried(g, me, deck, null); }

    /** {@link #ferried(GameState, int, String)} of a card that fills the gap of Bernal Stack {@code bs} ({@link #fills}; null: any card of the deck). */
    private static String ferried(GameState g, int me, String deck, Stack bs) {
        Player p = g.players.get(me);
        for (String k : List.of("rocket", "leo")) {
            Stack st = p.stacks.get(k);
            if (st != null && supportIn(g, p, st, deck, bs) >= 0) return k;
        }
        return null;
    }

    /** {@link #supportIn(GameState, Player, Stack, String)} of a card that fills the gap of Bernal Stack {@code bs} (null: any). */
    private static int supportIn(GameState g, Player p, Stack st, String deck, Stack bs) {
        if (bs == null) return supportIn(g, p, st, deck);
        CardDb db = GameData.get().cards;
        for (int i = 0; i < st.cards.size(); i++) {
            CardInst c = st.cards.get(i);
            if (c.crew != null || !deck.equals(db.deckOf(c.id))) continue;
            if ("generator".equals(deck) && !BernalKit.goodGenerator(g, p, c.id)) continue;
            if (!c.isLight() && Cards.stats(c).ab("fountain")) continue;
            if (fills(g, p, bs, c, deck)) return i;
        }
        return -1;
    }

    /**
     * Change 128: card {@code c} of {@code deck} brings Bernal Stack {@code bs} closer to Operational: supported with it, or another deck missing
     * next, or (a radiator) fewer Therms short. Seed 103 P1 Y59-Y73 (fix19, 2026-11-09): Metallic Hydrogen aboard the Crew's Rocket beside the Bernal
     * at 96 read as "deliver the reactor" (4), its hand-over left the Bernal a reactor short (4, scored 0): the Rocket waited 14 years.
     */
    static boolean fills(GameState g, Player p, Stack bs, CardInst c, String deck) {
        Stack with = Stack.at(bs.node);
        with.cards.addAll(bs.cards);
        with.cards.add(c);
        if (bernalSupported(with) || !deck.equals(missingInStack(g, p, with))) return true;
        return "radiator".equals(deck) && thermDeficit(with) < thermDeficit(bs);
    }

    private static int thermDeficit(Stack s) {
        int bi = BernalStack.indexOfCard(s.cards);
        if (bi < 0) return Integer.MAX_VALUE;
        Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(s.cards), GameData.get().map.zoneOf(s.node));
        if (!an.supported[bi]) return Integer.MAX_VALUE;
        return Cards.chainTherms(an, Cards.chain(an, bi, null)) - an.therms;
    }

    /** The index of a usable support card of {@code deck} in the stack, or -1. */
    private static int supportIn(GameState g, Player p, Stack st, String deck) {
        CardDb db = GameData.get().cards;
        for (int i = 0; i < st.cards.size(); i++) {
            CardInst c = st.cards.get(i);
            if (c.crew != null || !deck.equals(db.deckOf(c.id))) continue;
            if ("generator".equals(deck) && !BernalKit.goodGenerator(g, p, c.id)) continue;
            if (!c.isLight() && Cards.stats(c).ab("fountain")) continue; // dead after the flight it cools (holdsAfterFlight)
            return i;
        }
        return -1;
    }

    /**
     * The ferry's distance: {@code turns(1) + aquas(boost)} while the card is in the Hand, then the Crew's Rocket to LEO (when
     * it is elsewhere) and from LEO to the Bernal's Space, {@code turns(there + back) + aquas(tanks)}, and the anchoring.
     * When the Crew cannot fetch it (lost, aboard the Bernal itself, away without a Rocket and fuel), a ship without the Crew does
     * ({@link #crewlessFerry}); the write-off and rebuild only when neither flies.
     */
    private Assessment ferryAssessment(GameState g, int me, Stack s, String key, String deck, double anchor) {
        Assessment byCrew = crewFerryAssessment(g, me, s, key, deck, anchor);
        if (Math.abs(byCrew.price() - rebuild(g, me, key)) > 1e-9) return byCrew;
        Ferry f = crewlessFerry(g, me, s, deck);
        if (f == null) return thrusterFerry(g, me, s, key, deck, anchor, byCrew);
        double d = anchor + f.price();
        if (f.withSupport()) return new Assessment(-1, Math.min(d, byCrew.price()), CREWLESS + deck + " to the Bernal at " + s.node, deck, key);
        d += researchShare(g, g.players.get(me), deck) + cur.turns(1) + cur.aquas(SUPPORT_COST); // its research and its boost with the ship
        return new Assessment(-1, Math.min(d, byCrew.price()), "research a " + deck + " to ferry by a ship without the Crew to the Bernal at " + s.node, deck, key);
    }

    /** The prefix of a stage -1 assessment whose ferry flies without the Crew. */
    static final String CREWLESS = "ferry by a ship without the Crew: a ";
    /** Change 203: the prefixes of a crewless ferry that waits for a thruster: the deck's top flies it, or the deck is cycled for one. */
    static final String THRUSTER_FERRY = "research a thruster for a ferry without the Crew: ", CYCLE_FERRY = "cycle the thruster deck for a ferry without the Crew: ";

    /**
     * Change 203 (opening-03): no card of ours flies a ferry without the Crew (no thruster owned: the rocket goals buy none before the Home
     * Bernal) - the thruster deck's visible top is read as if in the Hand. When it flies the ferry, its research is the way (priced with it);
     * else the deck is cycled for one. Seed 91215 P0 Y16-Y80, 2026-11-10: the anchoring Hazard took the generator at 91, the Crew aboard
     * without fuel, AMTEC back in the Hand; "the Crew cannot fly to fetch one" asked for nothing at all and P0 fundraised for 64 years.
     */
    private Assessment thrusterFerry(GameState g, int me, Stack s, String key, String deck, double anchor, Assessment byCrew) {
        if (!AcquireCardLeaf.available(g, me, "thruster")) return byCrew;
        List<String> top = g.decks.get("thruster");
        if (top == null || top.isEmpty()) return byCrew;
        GameState c = Sim.copy(g);
        c.decks.get("thruster").remove(0);
        c.players.get(me).hand.add(top.get(0));
        Stack cs = c.players.get(me).stacks.get(key);
        Ferry f = cs == null ? null : crewlessFerry(c, me, cs, deck);
        Player p = g.players.get(me);
        if (f == null || !f.withSupport())
            return new Assessment(-1, Math.min(byCrew.price(), anchor + researchShare(g, p, "thruster") + cur.turns(2)), CYCLE_FERRY + "a " + deck + " to the Bernal at " + s.node, deck, key);
        return new Assessment(-1, Math.min(byCrew.price(), anchor + f.price() + researchShare(g, p, "thruster")), THRUSTER_FERRY + "a " + deck + " to the Bernal at " + s.node, deck, key);
    }

    /**
     * The support's ferry without the Crew: the cards, the Hand's among them (boosted first), the route from the Bank or from where the Rocket
     * carrying the support stands, the tanks, the boost, the price; {@code withSupport} false when the support is still to be researched.
     */
    private record Ferry(List<String> ids, List<String> inHand, RoutePlan route, int tanks, int boost, double price, boolean withSupport, boolean inFlight, boolean back) {}

    /**
     * A ship without the Crew that carries the missing support to the Bernal Stack {@code bs}: a relief ship of the cards at the Bank and in the
     * Hand ({@link StuckShipGoal#reliefShips}) with the support aboard, the cheapest route of {@code factoryNetwork.maxFuelTanks} tanks, belt risk
     * first; or the Rocket already on its way with the support. Null when none flies there. Seed 23 P1 Y21-Y84, 2026-11-05: the Bernal on GEO
     * one radiator short with the Crew aboard and no fuel, "the Crew cannot fly to fetch one" for 63 years, while LEO held thrusters enough.
     */
    /**
     * Change 125: the Rocket without the Crew idle on the Bernal's Space, with no card that makes it Operational, flies back to the Bank first and
     * ferries from there: its way back, then the ferry as if it stood at the Bank (seed 103 P1 Y32-Y84, fix15 2026-11-09: the anchoring Hazard
     * cost the Bernal its generator at 96, the Rocket beside it held none that works, "the one Rocket is away on another trip", so "the Crew
     * cannot fly to fetch one" and no ask at all for 52 years). Null when it cannot fly back.
     */
    private Ferry backFirst(GameState g, int me, Stack bs, String deck) {
        Player p = g.players.get(me);
        Stack rocket = p.stacks.rocket;
        String bank = StateOps.bankNode(p);
        if (rocket == null || !rocket.node.equals(bs.node) || StateOps.hasMoved(g, "rocket")) return null;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        RoutePlan back = ship == null ? null : route(g, ship, ship.node(), bank, ship.fuelSteps());
        if (back == null) return null;
        GameState c = Sim.copy(g);
        c.players.get(me).stacks.rocket.node = bank;
        Ferry f = crewlessFerry(c, me, bs, deck);
        if (f == null) return null;
        return new Ferry(f.ids(), f.inHand(), back, 0, 0, cur.turns(back.turns) + f.price(), f.withSupport(), false, true);
    }

    private Ferry crewlessFerry(GameState g, int me, Stack bs, String deck) {
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        Stack rocket = p.stacks.rocket;
        if (rocket != null && rocket.cards.stream().anyMatch(c -> c.crew != null)) return null; // the Crew flies it: the Crew's ferry
        if (rocket != null && !bank.equals(rocket.node)) {
            if (supportIn(g, p, rocket, deck) < 0) return backFirst(g, me, bs, deck); // the one Rocket is away on another trip
            // Change 123: the Rocket's card of the deck must make the Bernal Operational (seed 103 P1 Y46-Y84, 2026-11-09: the crewless Rocket at 96
            // held a generator that needs a reactor; the ferry read as done (4), its hand-over as the rebuild (8), and the Bernal waited 38 years).
            if (rocket.cards.stream().noneMatch(c -> c.crew == null && deck.equals(GameData.get().cards.deckOf(c.id)) && makesItFly(bs, c))) return backFirst(g, me, bs, deck);
            if (rocket.node.equals(bs.node)) return new Ferry(List.of(), List.of(), null, 0, 0, 0, true, true, false);
            RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
            RoutePlan r = ship == null ? null : route(g, ship, ship.node(), bs.node, ship.fuelSteps());
            return r == null ? null : new Ferry(List.of(), List.of(), r, 0, 0, cur.turns(r.turns), true, true, false);
        }
        if (StateOps.hasMoved(g, "rocket")) return null;
        Set<Integer> stacked = new java.util.HashSet<>();
        CardInst support = null, working = null;
        for (String k : StateOps.STACKS) {
            Stack st = p.stacks.get(k);
            if (st == null) continue;
            for (CardInst c : st.cards) if (c.uid != null) stacked.add(c.uid);
            if (BernalStack.isKey(k) || !bank.equals(StateOps.stackNode(p, k))) continue;
            if (support == null && supportIn(g, p, st, deck) >= 0) support = st.cards.get(supportIn(g, p, st, deck));
            for (CardInst c : st.cards) if (working == null && c.crew == null && deck.equals(GameData.get().cards.deckOf(c.id)) && makesItFly(bs, c)) working = c;
        }
        int hi = supportInHand(g, p, deck, bs);
        if (support == null && hi >= 0) support = CardInst.patent(p.hand.get(hi), "w", 990999);
        // The card that makes the Bernal Operational, from the Bank's stacks or the Hand, before any card of the deck (seed 41 P0 Y29, 2026-11-06:
        // the ferry took a generator from LEO that needs a reactor, the hand-over gained nothing and the Rocket flew back with the Crew).
        for (int i = 0; working == null && i < p.hand.size(); i++) {
            CardInst c = CardInst.patent(p.hand.get(i), "w", 990998);
            if (!Contracts.isContract(c.id) && deck.equals(GameData.get().cards.deckOf(c.id)) && makesItFly(bs, c)) working = c;
        }
        if (working != null) support = working;
        Ferry best = null;
        for (StuckShipGoal.ReliefShip ship : StuckShipGoal.reliefShips(g, me, rocket)) {
            List<CardInst> cards = new ArrayList<>(ship.cards());
            if (support != null && !cards.contains(support)) cards.add(support);
            RocketKit.EngineInfo e = null;
            for (RocketKit.EngineInfo x : RocketKit.enginesOfExactly(g, me, cards, bank)) if (x.net() >= 1 && (e == null || x.net() > e.net())) e = x;
            if (e == null) continue;
            int wet0 = FuelTrack.massToStep(e.dry());
            int fuel = RocketKit.stepsAfter(0, wet0, params.factoryNetwork.maxFuelTanks);
            RocketKit.Ship relief = new RocketKit.Ship("rocket", bank, e.engine(), e.dry(), fuel, wet0 + fuel, true);
            Routes rt = RocketKit.routes(ctx, relief, bank, fuel, g.cyclePos);
            RoutePlan r = rt == null ? null : rt.best(bs.node, com.hf4all.game.bot.BeltRisk.riskAware(cards, params));
            if (r == null) continue;
            int tanks = RocketKit.tanksFor(e.dry(), FuelTrack.stepToPos(wet0).mass(), r.fuelSpent);
            if (tanks == Integer.MAX_VALUE) continue;
            List<String> ids = new ArrayList<>(), inHand = new ArrayList<>();
            List<Integer> idxs = new ArrayList<>();
            for (CardInst c : cards) {
                ids.add(c.id);
                if (c.uid != null && stacked.contains(c.uid)) continue;
                for (int i = 0; i < p.hand.size(); i++) if (p.hand.get(i).equals(c.id) && !idxs.contains(i)) { idxs.add(i); inHand.add(c.id); break; }
            }
            int boost = idxs.isEmpty() ? 0 : quote(g, me, idxs);
            int purse = boost + tanks + r.hazards * Actions.finaoCost(g, p);
            double price = (idxs.isEmpty() ? 0 : cur.turns(1)) + cur.aquas(purse) + cur.turns(r.turns) + cur.fullAquas(Math.max(0, purse - (p.aquas - params.economy.reserveAquas)));
            if (best == null || price < best.price()) best = new Ferry(ids, inHand, r, tanks, boost, price, support != null, false, false);
        }
        return best;
    }

    private Assessment crewFerryAssessment(GameState g, int me, Stack s, String key, String deck, double anchor) {
        Player p = g.players.get(me);
        String where = ferried(g, me, deck, s);
        int hi = supportInHand(g, p, deck, s);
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
            d += toLeo + cur.turns(out.turns) + cur.aquas(tanks) + cur.fullAquas(Math.max(0, tanks - (p.aquas - params.economy.reserveAquas)));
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
    private List<Boost> ferryAsks(GameState g, int me, String key, String deck, Assessment a) {
        if (a.detail().startsWith(CREWLESS)) return crewlessAsks(g, me, key, deck);
        if (a.detail().startsWith(THRUSTER_FERRY) || a.detail().startsWith(CYCLE_FERRY)) { // change 203
            boolean cycle = a.detail().startsWith(CYCLE_FERRY);
            return List.of(Asks.research(this, params, "thruster", cycle, cycle ? "cycle the thruster deck for a ferry without the Crew" : "research a thruster for a ferry without the Crew"));
        }
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        String leo = GameData.get().map.leo;
        Stack bs = p.stacks.get(key);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (bs == null || loc == null) return out;
        String where = ferried(g, me, deck, bs);
        boolean moved = StateOps.hasMoved(g, "rocket");
        if (!leo.equals(loc.node()) && !"rocket".equals(where)) {
            RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
            RoutePlan r = moved || ship == null || ship.key() == null ? null : route(g, ship, ship.node(), leo, ship.fuelSteps());
            if (r != null) out.add(Asks.transport(this, params, TransportGoal.args("support", "rocket", leo, null), TransportGoal.Plan.flight(FlightLeaf.Plan.of(r)), "ferry a " + deck + " to the Bernal: the Crew to LEO"));
            return out;
        }
        if (where == null) {
            int hi = supportInHand(g, p, deck, bs);
            if (hi >= 0) {
                out.add(Asks.transport(this, params, TransportGoal.args("support", "rocket", bs.node, null), TransportGoal.Plan.boost(List.of(p.hand.get(hi)), "leo", null, 0, null), "boost the " + deck + " to LEO for the Bernal at " + bs.node));
                // Short of the boost's money nothing asked for it: hand b25 s64995 P1 Y17-Y72, the Bernal at GEO a reactor short, 1 Aqua, "nothing"
                // every Turn for 55 years (no Fundraise, no sale). The boost and the ferry's tanks, a card the ferry does not take sold for them.
                int need = quote(g, me, List.of(hi)) + FLIGHT_TANKS + params.economy.reserveAquas;
                if (p.aquas < need) {
                    out.add(Asks.aquas(this, params, need, g.year, "the " + deck + "'s boost and ferry to the Bernal at " + bs.node + " (" + need + ")"));
                    if (g.turn.op == null) out.add(Asks.sale(this, params, "money for the " + deck + "'s ferry to the Bernal"));
                }
            }
            return out;
        }
        if (moved) return out;
        FlightLeaf.Plan plan = null;
        if ("leo".equals(where)) {
            Stack leoStack = p.stacks.get("leo");
            Integer uid = leoStack.cards.get(supportIn(g, p, leoStack, deck, bs)).uid;
            plan = FlightLeaf.Plan.after(c -> uid != null && uid.equals(c.uid), 0);
        }
        out.add(Asks.transport(this, params, TransportGoal.args("support", "rocket", bs.node, null), TransportGoal.Plan.flight(plan), "ferry a " + deck + " to the Bernal"));
        return out;
    }

    /**
     * The asks of the ferry without the Crew ({@link #crewlessFerry}): the Hand's cards boosted to LEO and the Rocket assembled there without the
     * Crew, fuelled and flown to the Bernal; on its way, the rest of the flight; short of the money, the Aquas. The hand-over on arrival is the
     * stage's own ask (a support aboard a Rocket on the Bernal's Space).
     */
    private List<Boost> crewlessAsks(GameState g, int me, String key, String deck) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        Stack bs = p.stacks.get(key);
        Ferry f = bs == null ? null : crewlessFerry(g, me, bs, deck);
        if (f == null || f.route() == null) return out;
        String text = CREWLESS + deck + " to the Bernal at " + bs.node;
        if (f.back()) { // change 125: the Rocket back to the Bank first
            out.add(Asks.transport(this, params, TransportGoal.args("support", "rocket", StateOps.bankNode(p), null), TransportGoal.Plan.flight(FlightLeaf.Plan.of(f.route())), text + ": the Rocket back to the Bank first"));
            return out;
        }
        if (!f.withSupport()) return out;
        Map<String, String> args = TransportGoal.args("support", "rocket", bs.node, null);
        if (f.inFlight()) {
            out.add(Asks.transport(this, params, args, TransportGoal.Plan.flight(FlightLeaf.Plan.of(f.route())), text));
            return out;
        }
        int purse = f.tanks() + f.route().hazards * Actions.finaoCost(g, p);
        if (p.aquas - params.economy.reserveAquas < purse + f.boost()) {
            out.add(Asks.aquas(this, params, purse + f.boost() + params.economy.reserveAquas, g.year, "the " + deck + "'s ferry without the Crew (" + (purse + f.boost()) + ")"));
            // Change 205: a Hand card the ferry does not take is sold for it (3 Aquas a Turn against Fundraise's 1): every support of the lacked deck
            // is valued, so none was spare (seed 91215 P0 Y26-Y35 of the replay from Y24: three generators in the Hand, the ferry 4 Aquas short, Fundraise).
            if (g.turn.op == null) {
                List<String> rest = new ArrayList<>(f.inHand());
                for (String id : p.hand) {
                    if (rest.remove(id) || Contracts.isContract(id) || "bernal".equals(GameData.get().cards.deckOf(id)) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
                    out.add(Asks.sale(this, params, id, "money for the " + deck + "'s ferry without the Crew: a card it does not take"));
                    break;
                }
            }
            return out;
        }
        Set<String> ids = Set.copyOf(f.ids());
        FlightLeaf.Plan flight = new FlightLeaf.Plan(f.route(), null, f.tanks(), c -> c.crew == null && ids.contains(c.id), 0, false).leaving(true);
        out.add(Asks.transport(this, params, args, new TransportGoal.Plan(f.inHand(), "leo", null, purse, null, flight, null), text));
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
    /** Change 96: the stage -1 kind "swap a support at the Bank" ({@link #swapAtBank}). */
    static final String SWAP = "swap";

    /** A support aboard ({@code uid}, card {@code out}) and the Hand's card {@code in} (at {@code handIdx}) of its deck that takes the Bernal to a free Home Orbit. */
    record Swap(int uid, String out, String in, int handIdx) {}

    /**
     * Change 96: a Bernal Stack at the Bank with no route to a free Home Orbit, yet one support swapped for a Hand card of its deck gives
     * one: the swap, not the write-off of the whole stack (seed 97 P1 Y14, 2026-11-08: Photon Tether Rectenna left net 1, the rival took
     * L1; the Bernal was written off and boosted again for 10 Aquas, while H2-O2 Fuel Cell in the Hand flew it to L5 when it came back in
     * Y24; the Home anchored in Y27-Y30). Null when none.
     */
    Swap swapAtBank(GameState g, int me, String key) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null || !StateOps.atBank(p, s.node)) return null;
        Map<Object, Object> m = memo();
        Object mk = List.of("homeSwap", me, key, com.hf4all.game.model.StateCopy.fingerprint(s), List.copyOf(p.hand), g.cyclePos);
        if (m != null && m.containsKey(mk)) return m.get(mk) instanceof Swap sw ? sw : null;
        Swap out = null;
        CardDb db = GameData.get().cards;
        search:
        for (CardInst c : s.cards) {
            if (c.crew != null || c.uid == null || BernalStack.isBernalCard(c)) continue;
            String deck = db.deckOf(c.id);
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (Contracts.isContract(id) || !deck.equals(db.deckOf(id))) continue;
                if (reachesHome(g, me, key, c.uid, id)) { out = new Swap(c.uid, c.id, id, i); break search; }
            }
        }
        if (m != null) m.put(mk, out == null ? "none" : out);
        return out;
    }

    /**
     * The Hand's support of {@code deck} to boost into the Bernal Stack at the Bank: the first that takes it to a free Home Orbit (change 96),
     * else {@link #supportInHand}'s.
     */
    int homeSupportInHand(GameState g, int me, String deck, String key) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        int first = supportInHand(g, p, deck, s);
        if (first < 0 || s == null) return first;
        List<String> hand = p.hand;
        p.hand = new ArrayList<>(hand);
        try {
            for (int skip = 0; skip < 3; skip++) {
                int i = supportInHand(g, p, deck, s);
                if (i < 0) break;
                String id = p.hand.get(i);
                if (reachesHome(g, me, key, null, id)) return hand.indexOf(id);
                p.hand.set(i, "");
            }
        } finally {
            p.hand = hand;
        }
        return first;
    }

    /** The verdict of {@link #heavySupport}: the Hand's support flies the Bernal (or is no case of weight), research a lighter one, or none in the game does. */
    enum Heavy { FINE, RESEARCH, NONE }

    /**
     * Change 124: the Hand's radiator {@code hi} for Bernal Stack {@code key} at the Bank makes it Operational but too heavy to fly. Seed 109 P1
     * Y20-Y84 (fix14, 2026-11-09): "boost a radiator into the Bernal" priced the way home (7), the boost itself read as the write-off (8,
     * too heavy, nothing to shed), and no research was asked while the Hand held a radiator: 64 years at LEO. RESEARCH when some radiator
     * of the game flies it, NONE when none does (the stack is written off), FINE otherwise.
     */
    Heavy heavySupport(GameState g, int me, String deck, String key, int hi) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (hi < 0 || s == null || !"radiator".equals(deck)) return Heavy.FINE;
        String id = p.hand.get(hi);
        if (!makesItFly(s, CardInst.patent(id, "w", 959501)) || fliesWith(g, me, key, id)) return Heavy.FINE;
        Map<Object, Object> m = memo();
        Object mk = List.of("homeHeavy", me, key, com.hf4all.game.model.StateCopy.fingerprint(s), deck, g.cyclePos);
        if (m != null && m.get(mk) instanceof Heavy h) return h;
        Heavy out = Heavy.NONE;
        for (CardDb.CardDef d : GameData.get().cards.deck(deck)) if (d.id != null && fliesWith(g, me, key, d.id)) { out = Heavy.RESEARCH; break; }
        if (m != null) m.put(mk, out);
        return out;
    }

    /** {@link #heavySupport}, and with {@code opening.homeSupportReaches} (OT-19) {@link #reachVerdict} for a support that is no case of weight. */
    Heavy supportVerdict(GameState g, int me, String deck, String key, int hi) {
        Heavy h = heavySupport(g, me, deck, key, hi);
        if (h != Heavy.FINE || hi < 0 || !params.opening.homeSupportReaches) return h;
        return reachVerdict(g, me, deck, key, g.players.get(me).hand.get(hi));
    }

    /** OT-19: the verdicts of {@link #reachVerdict}, made on the real game and read in the planner's simulations of the same stack. */
    private final Map<Object, Heavy> reachCache = new HashMap<>();

    /**
     * OT-19 ({@code opening.homeSupportReaches}, OPN-07): RESEARCH when Bernal Stack {@code key} at the Bank reaches no free Home Orbit with the
     * Hand's support {@code id} aboard and some other card of {@code deck} takes it there; FINE otherwise (no card of the deck does better). The
     * route searches run on the real game only (a simulation of the same stack reads the verdict, FINE before one is made), as OT-14's do.
     * j3-s55997 P0 Y11: Photon Tether Rectenna into Tourism Cycler + Rubbia at LEO, "no free Home Orbit reachable", anchored Y26.
     */
    Heavy reachVerdict(GameState g, int me, String deck, String key, String id) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null || id == null || !StateOps.atBank(p, s.node)) return Heavy.FINE;
        Object k = List.of(me, key, Json.write(s), deck, id);
        Heavy h = reachCache.get(k);
        if (h != null || g.sim != null) return h == null ? Heavy.FINE : h;
        h = Heavy.FINE;
        if (!reachesHome(g, me, key, null, id))
            for (CardDb.CardDef d : GameData.get().cards.deck(deck)) if (d.id != null && !d.id.equals(id) && reachesHome(g, me, key, null, d.id)) { h = Heavy.RESEARCH; break; }
        if (reachCache.size() > 500) reachCache.clear();
        reachCache.put(k, h);
        return h;
    }

    /** Does Bernal Stack {@code key} fly (Operational, net thrust at least {@code minNetThrust}) with card {@code inId} added? */
    private boolean fliesWith(GameState g, int me, String key, String inId) {
        GameState c = Sim.copy(g);
        Player q = c.players.get(me);
        Stack cs = q.stacks.get(key);
        cs.cards.add(CardInst.patent(inId, "w", 959502));
        if (StateOps.cargoMass(q, key) > FuelTrack.MAX_MASS || !bernalSupported(cs) || !holdsAfterFlight(cs)) return false;
        StateOps.syncFuelDry(q, key);
        Engines.Handle e = routes.bestEngine(c, me, key);
        return e != null && e.net() >= params.homeBernal.minNetThrust;
    }

    /** Does stack {@code key}, with the support {@code outUid} out (null: none) and the Hand card {@code inId} in, reach a free Home Orbit? */
    boolean reachesHome(GameState g, int me, String key, Integer outUid, String inId) {
        GameState c = Sim.copy(g);
        Player q = c.players.get(me);
        Stack cs = q.stacks.get(key);
        if (outUid != null) cs.cards.removeIf(x -> outUid.equals(x.uid));
        cs.cards.add(CardInst.patent(inId, "w", 959500));
        q.hand.remove(inId);
        if (StateOps.cargoMass(q, key) > FuelTrack.MAX_MASS || !bernalSupported(cs) || !holdsAfterFlight(cs)) return false;
        StateOps.syncFuelDry(q, key);
        Engines.Handle e = routes.bestEngine(c, me, key);
        return e != null && e.net() >= params.homeBernal.minNetThrust && routes.homeRoute(c, me, key, e) != null;
    }

    /**
     * Change 122: the spare cards of Bernal Stack {@code key} whose shedding makes it fly (net thrust at least {@code minNetThrust}), found
     * greedily (a card that makes it fly at once, else the heaviest spare one and again); null when no shedding does. Seed 109 P1 Y19-Y84
     * (2026-11-09): Mass 17 and net -1 at LEO, the heaviest spare card (Pebble Bed Fission) left net -1 and nothing more to shed; the
     * assessment priced the shed as the way home (7) and its result as the write-off (8), so the shed was never done, the write-off never
     * asked for, and the Bernal stood at LEO for 65 years: no Home Bernal in the game.
     */
    List<Integer> flyingShed(GameState g, int me, String key) {
        Stack s = g.players.get(me).stacks.get(key);
        if (s == null) return null;
        Map<Object, Object> m = memo();
        Object mk = List.of("homeShed", me, key, com.hf4all.game.model.StateCopy.fingerprint(s), g.cyclePos);
        if (m != null && m.containsKey(mk)) return m.get(mk) instanceof List<?> l ? castInts(l) : null;
        List<Integer> out = null;
        GameState c = Sim.copy(g);
        Stack cs = c.players.get(me).stacks.get(key);
        List<Integer> shed = new ArrayList<>();
        search:
        for (int step = 0; step < 4; step++) {
            List<Integer> cand = shedCandidates(cs);
            if (cand.isEmpty()) break;
            for (int uid : cand) if (fliesWithout(c, me, key, uid)) { shed.add(uid); out = shed; break search; }
            int heaviest = cand.get(0);
            cs.cards.removeIf(x -> Integer.valueOf(heaviest).equals(x.uid));
            StateOps.syncFuelDry(c.players.get(me), key);
            shed.add(heaviest);
        }
        if (m != null) m.put(mk, out == null ? Boolean.FALSE : List.copyOf(out));
        return out;
    }

    private static List<Integer> castInts(List<?> l) {
        List<Integer> out = new ArrayList<>();
        for (Object o : l) out.add((Integer) o);
        return out;
    }

    /** Does Bernal Stack {@code key} of state {@code g} fly (net thrust at least {@code minNetThrust}) without its card {@code uid}? */
    private boolean fliesWithout(GameState g, int me, String key, int uid) {
        GameState c = Sim.copy(g);
        Player q = c.players.get(me);
        Stack cs = q.stacks.get(key);
        cs.cards.removeIf(x -> Integer.valueOf(uid).equals(x.uid));
        if (!bernalSupported(cs)) return false;
        StateOps.syncFuelDry(q, key);
        Engines.Handle e = routes.bestEngine(c, me, key);
        return e != null && e.net() >= params.homeBernal.minNetThrust;
    }

    /** Is the Bernal of stack {@code bs} supported and Operational with card {@code c} added (its fountains after their first use)? */
    static boolean makesItFly(Stack bs, CardInst c) {
        Stack with = Stack.at(bs.node);
        with.cards.addAll(bs.cards);
        with.cards.add(c);
        return holdsAfterFlight(with) && bernalSupported(with);
    }

    /** Is the Bernal card of stack {@code s} supported and Operational where it stands? */
    static boolean bernalSupported(Stack s) {
        int bi = BernalStack.indexOfCard(s.cards);
        if (bi < 0) return false;
        Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(s.cards), GameData.get().map.zoneOf(s.node));
        return an.supported[bi] && Cards.operational(an, bi);
    }

    /**
     * Is the Bernal card of stack {@code s} still Operational with its heatsink fountains on their light side? The flight flips a fountain that
     * had to cool it (Movement, Orientation c), and a Bernal not Operational at the end of it cannot anchor (seed 23 P1 Y20, seed 19 P0 Y26: Li
     * Heatsink Fountain, 5 Therms and 1 once used: the Bernal reached GEO with the Crew and no fuel, one radiator short, for the rest of the game).
     */
    static boolean holdsAfterFlight(Stack s) {
        List<CardInst> cards = new ArrayList<>();
        for (CardInst c : s.cards) cards.add(FactoryKitGoal.afterFirstUse(c));
        int bi = BernalStack.indexOfCard(cards);
        if (bi < 0) return false;
        Cards.Analysis an = Cards.analyze(cards, GameData.get().map.zoneOf(s.node));
        return an.supported[bi] && Cards.operational(an, bi);
    }

    /**
     * Change 127: would the Bernal Stack {@code key}, with Hand card {@code cardId} aboard on its White-Side, be Operational and still too
     * weak to fly (its best engine below {@code homeBernal.minNetThrust}, read on one dirt tank) with no spare card to shed? Then boosting the
     * card is no way home: the stack is the write-off. Seed 109 fix119 P1 Y17-Y84: L3 Lofstrom Loop (thrust 3, Mass 10) with In-core
     * Thermionic and Lyman Alpha Trap at LEO, a radiator short; with Bubble Membrane aboard it is Operational at net 0, so every boost of a
     * radiator scored a loss (the card lost, the distance the same), "boost a radiator" stood as the stage for 55 years, no write-off, no
     * other Bernal.
     */
    boolean tooWeakWith(GameState g, int me, String key, String cardId) {
        GameState c = com.hf4all.game.bot.Sim.asCurrent(g, me);
        Player cp = c.players.get(me);
        Stack cs = cp.stacks.get(key);
        if (cs == null) return false;
        cs.cards.add(CardInst.patent(cardId, "w", com.hf4all.game.engine.Operations.newUid(c)));
        StateOps.syncFuelDry(cp, key);
        if (!bernalSupported(cs) || !shedCandidates(cs).isEmpty()) return false;
        Engines.Handle eng = routes.bestEngine(c, me, key);
        return eng == null ? heavyNoEngine(cs) : eng.net() < params.homeBernal.minNetThrust;
    }

    /** The Bernal card of {@code s} has a triangle of its own (no engine read from it then means its weight hides it, change 87). */
    static boolean heavyNoEngine(Stack s) {
        int bi = BernalStack.indexOfCard(s.cards);
        return bi >= 0 && Cards.hasThrust(FactoryKitGoal.afterFirstUse(s.cards.get(bi)));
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
            Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(rest), zone);
            if (bi >= 0 && an.supported[bi] && Cards.operational(an, bi)) spare.add(c);
        }
        spare.sort(java.util.Comparator.comparingInt((CardInst c) -> Cards.massOf(c)).reversed());
        for (CardInst c : spare) out.add(c.uid);
        return out;
    }

    static String missingInStack(GameState g, Player p, Stack s) {
        CardDb db = GameData.get().cards;
        Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(s.cards), GameData.get().map.zoneOf(s.node));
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

    /**
     * A Hand card of {@code deck} that would do for the Bernal Stack {@code s} (a good generator for a generator; a reactor of a type a
     * card of {@code s} waits for, when {@code s} is given), or -1. Change 88: seed 81 P0 Y29-Y48, 2026-11-08, AMTEC Thermoelectric asked
     * for a stationary reactor and Project Orion, Lyman Alpha Trap, Mini-Mag RF Paul Trap and D-D Fusion (burst, exotic) went aboard
     * one after another, none of them a support of it, until the stack was too heavy for its engine.
     */
    static int supportInHand(GameState g, Player p, String deck, Stack s) {
        CardDb db = GameData.get().cards;
        List<String> wanted = "reactor".equals(deck) && s != null ? reactorsWanted(s) : null;
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id) || !deck.equals(db.deckOf(id))) continue;
            if ("generator".equals(deck) && !BernalKit.goodGenerator(g, p, id)) continue;
            if (wanted != null && !wanted.isEmpty() && !Cards.provides(Cards.stats(CardInst.patent(id, "w", 0)), "reactor", wanted)) continue;
            if (Cards.stats(CardInst.patent(id, "w", 0)).ab("fountain")) continue; // dead after the flight it cools (holdsAfterFlight)
            return i;
        }
        return -1;
    }

    /**
     * How many support cards the Bernal card of {@code s} is still short of (change 89), at most 3: the Hand's card for each missing deck
     * added in turn ({@link #supportInHand}); a deck with none in the Hand ends the count, with its radiators ({@link #radiatorsShort}) or 1.
     */
    static int supportsShort(GameState g, Player p, Stack s) {
        Stack with = Stack.at(s.node);
        with.cards.addAll(s.cards);
        List<String> hand = p.hand;
        p.hand = new ArrayList<>(hand); // the Hand's cards used up one by one, restored below
        try {
            int n = 0;
            Set<Integer> used = new java.util.HashSet<>();
            while (n < 3 && !bernalSupported(with)) {
                String deck = missingInStack(g, p, with);
                int hi = supportInHand(g, p, deck, with);
                // Change 126: a card of the deck waiting in the Rocket or in LEO (a ferry's cargo) counts like a Hand card, so the supports still
                // short after it count too (seed 103 P1 Y40-Y58, fix17 2026-11-09: the reactor aboard the Rocket beside the Bernal at 96, its
                // hand-over scored 0 because the radiator it then needs was not counted before it: 18 years of Fundraises).
                if (hi < 0) {
                    CardInst waiting = null;
                    for (String k : List.of("rocket", "leo")) {
                        Stack st = p.stacks.get(k);
                        if (st == null || waiting != null) continue;
                        for (CardInst c : st.cards)
                            if (c.crew == null && c.uid != null && !used.contains(c.uid) && deck.equals(GameData.get().cards.deckOf(c.id))
                                    && (!"generator".equals(deck) || BernalKit.goodGenerator(g, p, c.id)) && (c.isLight() || !Cards.stats(c).ab("fountain")) && fills(g, p, with, c, deck)) { waiting = c; break; }
                    }
                    if (waiting != null) {
                        used.add(waiting.uid);
                        with.cards.add(waiting);
                        n++;
                        continue;
                    }
                }
                if (hi < 0) return Math.min(3, n + ("radiator".equals(deck) ? Math.max(1, radiatorsShort(g, p, with)) : 1));
                with.cards.add(CardInst.patent(p.hand.remove(hi), "w", 959000 + n));
                n++;
            }
            return n;
        } finally {
            p.hand = hand;
        }
    }

    /**
     * How many radiators the Bernal card of {@code s} is still short of (change 89): its chain's Therm deficit over the Therms of the best
     * radiator in the Hand, else of 2 a card; 0 when the Bernal is not supported or not short of Therms, at most 3.
     */
    static int radiatorsShort(GameState g, Player p, Stack s) {
        int bi = BernalStack.indexOfCard(s.cards);
        if (bi < 0) return 0;
        Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(s.cards), GameData.get().map.zoneOf(s.node));
        if (!an.supported[bi]) return 0;
        int deficit = Cards.chainTherms(an, Cards.chain(an, bi, null)) - an.therms;
        if (deficit <= 0) return 0;
        int per = 2;
        int hi = supportInHand(g, p, "radiator", s);
        if (hi >= 0) {
            Integer th = Cards.stats(FactoryKitGoal.afterFirstUse(CardInst.patent(p.hand.get(hi), "w", 0))).therms;
            if (th != null && th > 0) per = th;
        }
        return Math.min(3, (deficit + per - 1) / per);
    }

    /** The reactor types the cards of {@code s} still wait for (a card not supported for want of a reactor), empty when none. */
    static List<String> reactorsWanted(Stack s) {
        Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(s.cards), GameData.get().map.zoneOf(s.node));
        List<String> out = new ArrayList<>();
        for (int j = 0; j < s.cards.size(); j++) {
            CardInst c = s.cards.get(j);
            if (c.crew != null || an.supported[j] || !String.join(" ", an.reasons.get(j)).contains("reactor")) continue;
            for (String type : Cards.stats(FactoryKitGoal.afterFirstUse(c)).reqList("reactor")) if (!out.contains(type)) out.add(type);
        }
        return out;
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
        if (ferriesTheSupport(g, me, cardId)) return 50; // above a support of the lacked deck (40): Budget Cuts take a second generator first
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

    /**
     * Change 203: a thruster in the Hand while our Bernal Stack stands away from the Bank short of a support: the ferry without the Crew flies on
     * it (sold as a spare card, the ferry would wait for the next research).
     */
    private boolean ferriesTheSupport(GameState g, int me, String cardId) {
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        if (s == null || StateOps.atBank(p, s.node) || !"thruster".equals(GameData.get().cards.deckOf(cardId)) || !p.hand.contains(cardId)) return false;
        Engines.Handle e = routes.bestEngine(g, me, BernalKit.keyOf(p, s));
        return (e == null || e.net() < params.homeBernal.minNetThrust) && missingInStack(g, p, s) != null;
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
