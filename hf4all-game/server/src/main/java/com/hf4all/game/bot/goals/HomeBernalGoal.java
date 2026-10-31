package com.hf4all.game.bot.goals;

import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.RoutePlanner;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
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

/**
 * The Home Bernal anchored early (WNIOSKI 1): research a Bernal, complete its supports, boost the bundle that flies, load
 * dirt fuel, fly to the first free Home Orbit and anchor. The distance is the sum of the shares of the stages still ahead
 * (all in {@link Currency}):
 * <ol>
 *   <li>no Bernal: {@code turns(1) + aquas(assumedCost)} for the research, then the shares below for the visible top Bernal
 *       (three missing supports when no Bernal is visible);</li>
 *   <li>a Bernal in the Hand without a flyable bundle: {@code turns(1) + aquas(assumedCost)} per missing support deck
 *       ({@link #missingChain}: each deck's visible top assumed taken, then the Bernal re-checked), {@code turns(1)} more when
 *       the first deck's visible top card is useless (the deck is cycled by research-and-sell first);</li>
 *   <li>the boost: {@code turns(1) + aquas(max(0, cost + fuelMoney - aquas - spare))} (spare = {@code aquas.spareCardValue} per
 *       spare Hand card: the research-to-sell income, {@link AquasGoal}); the bundle is validated by its route ({@link #bundle}:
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
 * A Bernal Stack that is not Operational (an event took a support) counts the missing support like stages 2-3 while it
 * stands at the Bank in LEO; away from LEO the Crew's Rocket ferries it ({@link #ferryAssessment}). The Crew rides in the Bernal Stack from LEO (no Glitch event can target it) when the route has no radiation belt; a glitched stack adds {@link Glitches#penalty}. Importance: {@code bernal.priority}
 * x a time factor of 1.0 up to {@code bernal.maxYear}, falling linearly to {@code bernal.importanceAtAbandon} at
 * {@code bernal.abandonAfterYear}.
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

    /** Where the goal stands: the stage (1-5, 0 done, -1 the repair of a stack on the map), its distance and a short reading for the log. */
    public record Assessment(int stage, double distance, String detail, String missingDeck, String key) {}

    /** The best route of the Bernal Stack to a free Home Orbit with the tanks it needs. */
    /** {@code pLoss}: the probability that a Belt Roll of the route takes a card of the stack ({@link com.hf4all.game.bot.BeltRisk}). */
    record HomeRoute(String orbit, RoutePlan plan, int load, Engines.Handle engine, List<Integer> uids, double pLoss) {
        /** The card uid of the engine a leg activates ({@code RoutePlan.Leg.engine} indexes the request's engines). */
        Integer uidOf(RoutePlan.Leg leg) { return leg.engine() >= 0 && leg.engine() < uids.size() ? uids.get(leg.engine()) : engine.uid(); }
    }

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public HomeBernalGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 1 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    private Map<Object, Object> memo() { return ctx == null ? null : ctx.memo(); }

    @Override public boolean active(GameState g, int me) {
        Player p = g.players.get(me);
        return !BernalStack.hasHome(p) && StateOps.hasModule(g, "m2") && g.year <= params.bernal.abandonAfterYear && g.config.cycles * 12 - g.year >= 6;
    }

    @Override public double importance(GameState g, int me) { return params.bernal.priority * timeFactor(g.year); }

    /** 1.0 up to {@code bernal.maxYear}, then linear down to {@code bernal.importanceAtAbandon} at {@code bernal.abandonAfterYear}. */
    double timeFactor(int year) {
        BotParams.Bernal b = params.bernal;
        if (year <= b.maxYear) return 1.0;
        if (year >= b.abandonAfterYear || b.abandonAfterYear <= b.maxYear) return b.importanceAtAbandon;
        return 1.0 - (1.0 - b.importanceAtAbandon) * (year - b.maxYear) / (double) (b.abandonAfterYear - b.maxYear);
    }

    /** The dependency on the Glitch repair for the Bernal Stack (and the Crew's Rocket during a ferry, {@link Glitches#boost}). */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) {
        if (com.hf4all.game.bot.FreeActions.glitched(g, me).isEmpty()) return List.of();
        Assessment a = assess(g, me);
        return Glitches.boost(g, me, this, () -> importance(g, me), params, a.key(), a.stage() == -1 ? "rocket" : null);
    }

    /** The stage's distance plus the Glitch penalty of the Bernal Stack (and of the Crew's Rocket during a ferry, {@link Glitches}). */
    @Override public double distance(GameState g, int me) {
        Assessment a = assess(g, me);
        return a.distance() + Glitches.penalty(g, me, cur, params, a.key(), a.stage() == -1 ? "rocket" : null);
    }

    /* ---------------------------------------------------------------- the stages */

    private int fuelMoney() { return 2 + params.economy.reserveAquas; }

    /**
     * The fuel money of the bundle's flight: the tanks its route to the best free Home Orbit loads (the bundle boosted on a copy,
     * no dice) plus the reserve; {@link #fuelMoney()} when no route is known. Memoised per plan.
     */
    int fuelMoney(GameState g, int me, BernalKit.Bundle b) {
        Player p = g.players.get(me);
        if (ctx == null || ctx.routes() == null || BernalStack.freeFigures(p).isEmpty()) return fuelMoney();
        StringBuilder taken = new StringBuilder();
        for (String o : params.bernal.homeOrbits) if (taken(g, o, me)) taken.append(o).append(',');
        Object mk = List.of("bernalFuel", me, List.copyOf(p.hand), b.handIdxs(), g.cyclePos, taken.toString());
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return (Integer) m.get(mk);
        int money = fuelMoney();
        try {
            GameState c = Sim.asCurrent(g, me);
            Player cp = c.players.get(me);
            cp.aquas = 999;
            String fig = BernalStack.freeFigures(cp).get(0);
            List<Operations.BoostItem> items = new ArrayList<>();
            for (int i : b.handIdxs()) items.add(new Operations.BoostItem(i, null));
            Operations.boost(c, items, fig, false, null);
            cp.aquas = p.aquas;
            Engines.Handle eng = bestEngine(c, me, fig);
            HomeRoute r = eng == null ? null : homeRoute(c, me, fig, eng);
            if (r != null) money = r.load() + params.economy.reserveAquas;
        } catch (RuntimeException e) {
            // keep the estimate
        }
        if (m != null) m.put(mk, money);
        return money;
    }

    private double boostShare(Player p, int cost) { return cur.turns(1) + cur.aquas(Math.max(0, cost + fuelMoney() - p.aquas)); }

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
            Engines.Handle eng = bestEngine(g, me, key);
            if (eng != null && eng.net() >= params.bernal.minNetThrust) {
                if (BernalStack.isHomeOrbit(s.node) && BernalStack.anchorOpt(g, p, key, false).ok) return new Assessment(5, anchor, "at " + s.node + ", anchor", null, key);
                HomeRoute r = homeRoute(g, me, key, eng);
                String refused = lastRefusal;
                if (r == null && refused != null) // a safe route may come with another season or another free orbit: wait with the fuel (house rule)
                    return new Assessment(4, cur.turns(FLIGHT_TURNS) + cur.aquas(FLIGHT_TANKS) + anchor, "waiting: every route to a free Home Orbit crosses a belt (" + refused + ")", null, key);
                if (r == null && FuelTrack.fuelSteps(s.fuel) == 0 && !StateOps.atBank(p, s.node)) return fuelFerryAssessment(g, me, s, key, eng, anchor);
                if (r == null) return new Assessment(4, rebuild(g, me, key), "no free Home Orbit reachable from " + s.node + ": write-off", null, key);
                int shortBy = Math.max(0, r.load() - (p.aquas - params.economy.reserveAquas));
                return new Assessment(4, cur.turns(r.plan().turns) + cur.aquas(r.load() + shortBy) + beltRisk(r.pLoss()) + anchor, "fly " + s.node + " -> " + r.orbit() + " in " + r.plan().turns + " Turns, load " + r.load()
                        + (r.pLoss() > 0 ? String.format(java.util.Locale.ROOT, ", belt loss p=%.2f", r.pLoss()) : ""), null, key);
            }
            // Not Operational (or too weak): the missing support, boosted to LEO and transferred into the stack.
            String deck = missingInStack(g, p, s);
            if (!StateOps.atBank(p, s.node)) return ferryAssessment(g, me, s, key, deck, anchor);
            int hi = supportInHand(g, p, deck);
            if (hi >= 0) return new Assessment(-1, boostShare(p, quote(g, me, List.of(hi))) + fly + anchor, "boost a " + deck + " into the Bernal at LEO", deck, key);
            return new Assessment(-1, researchShare(g, p, deck) + boostShare(p, SUPPORT_COST) + fly + anchor, "research a " + deck + " for the Bernal at LEO", deck, key);
        }
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi >= 0) {
            BernalKit.Bundle b = bundle(g, me);
            if (b != null) {
                int fm = fuelMoney(g, me, b);
                int need = b.cost() + fm;
                double spare = params.aquas.spareCardValue * AquasGoal.spareCount(g, me, ctx);
                String wait = p.aquas >= need ? "" : ": waiting for " + (need - p.aquas) + " Aquas, research and sell";
                return new Assessment(3, cur.turns(1) + cur.aquas(Math.max(0, need - p.aquas - spare)) + cur.turns(FLIGHT_TURNS) + cur.aquas(Math.max(0, fm - params.economy.reserveAquas)) + anchor, /* the tanks are spent in stage 4 too */ "boost " + b.names() + " for " + b.cost() + " + " + fm + " fuel money, have " + p.aquas + wait, null, null);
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
        return "stage " + a.stage() + ": " + a.detail() + String.format(java.util.Locale.ROOT, " (distance %.2f)", a.distance());
    }

    /* ---------------------------------------------------------------- proposals */

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        boolean opFree = g.turn.op == null;
        Assessment a = assess(g, me);
        switch (a.stage()) {
            case 1 -> {
                if (opFree && researchable(g, me, "bernal")) out.add(research(me, "bernal", "research a Bernal"));
                else if (opFree && !Operations.canBid(g, me)) addSale(g, me, out, "under the academia limit");
            }
            case 2 -> {
                String d = a.missingDeck();
                if (opFree && researchable(g, me, d)) {
                    if (!BernalKit.uselessTop(g, p, d)) out.add(research(me, d, "research a " + d + " for the Bernal"));
                    else if (Contracts.patentHand(p) < 3) out.add(research(me, d, "cycle the " + d + " deck (research the useless " + BernalKit.topName(g, d) + " to sell)"));
                }
                if (opFree) addSale(g, me, out, "money for the Bernal");
            }
            case 3 -> {
                BernalKit.Bundle b = bundle(g, me);
                int fm = b == null ? 0 : fuelMoney(g, me, b); // fuel for the flight too: a Bernal left in LEO waits exposed to Pad Explosions
                if (opFree && b != null && p.aquas >= b.cost() + fm && !BernalStack.freeFigures(p).isEmpty()) out.add(boostAndFly(me, b));
                if (opFree && b != null && p.aquas < b.cost() + fm) {
                    addSale(g, me, out, "money for the Bernal boost");
                    out.addAll(AquasGoal.researchToSell(this, g, me, ctx, params, 1)); // "never wait while you can buy cards"
                }
            }
            case 4 -> {
                if (a.detail().contains("write-off") || a.distance() >= rebuild(g, me, a.key()) - 1e-9) { // no route: the write-off is the alternative
                    MacroAction w = WriteOff.action(g, me, a.key(), this, a.detail());
                    if (w != null) out.add(w);
                }
                if (FUEL.equals(a.missingDeck())) {
                    out.add(fuelFerry(me, a.key()));
                    break;
                }
                if (!StateOps.hasMoved(g, a.key())) {
                    out.add(flyAction(me, a.key(), BernalKit.bernalStack(p).node));
                    Engines.Handle e = bestEngine(g, me, a.key());
                    HomeRoute fast = e == null ? null : homeRoute(g, me, a.key(), e, true, false);
                    HomeRoute safe = e == null ? null : homeRoute(g, me, a.key(), e, true, true);
                    if (fast != null && safe != null && !fast.plan().toString().equals(safe.plan().toString()))
                        out.add(flyAction(me, a.key(), BernalKit.bernalStack(p).node, true));
                }
            }
            case 5 -> {
                if (opFree) out.add(MacroAction.of("anchor the Home Bernal at " + BernalKit.bernalStack(p).node, this, Cmd.of("ops.anchor", a.key(), Map.of(), false, false)));
            }
            case -1 -> {
                MacroAction w = WriteOff.action(g, me, a.key(), this, a.detail());
                if (w != null) out.add(w); // the alternative to every ferry: give the stack up and rebuild
                int hi = supportInHand(g, p, a.missingDeck());
                Stack bs = p.stacks.get(a.key());
                boolean away = bs != null && !StateOps.atBank(p, bs.node);
                boolean underway = ferried(g, me, a.missingDeck()) != null;
                if (away && (hi >= 0 || underway)) out.add(ferry(me, a.key(), a.missingDeck()));
                else if (opFree && hi >= 0) out.add(repair(me, a.key(), a.missingDeck()));
                else if (opFree && hi < 0 && researchable(g, me, a.missingDeck())) out.add(research(me, a.missingDeck(), "research a " + a.missingDeck() + " for the Bernal"));
            }
            default -> { }
        }
        return out.size() > ctx.maxProposals() ? out.subList(0, ctx.maxProposals()) : out;
    }

    private static boolean researchable(GameState g, int me, String deck) {
        return deck != null && g.decks.get(deck) != null && !g.decks.get(deck).isEmpty() && Operations.bidBlock(g, me, deck) == null;
    }

    private MacroAction research(int me, String deck, String label) {
        Cmd c = Cmd.of("ops.startAuction", deck);
        return new MacroAction(label, this, ops -> ops.exec(c.labeled(label)), (g, pi) -> {
            if (g.turn.op != null) return "the Operation is used";
            return researchable(g, pi, deck) ? null : "cannot research " + deck + ": " + Operations.bidBlock(g, pi, deck);
        }, Map.of(com.hf4all.game.bot.GoalPlanner.EV_RESEARCH, true));
    }

    /** Sell the Hand card no goal values (value 0), the least useful first. */
    private void addSale(GameState g, int me, List<MacroAction> out, String why) {
        int idx = spareCard(g, me, ctx);
        if (idx < 0) return;
        String name = GameData.get().cards.def(g.players.get(me).hand.get(idx)).front().name;
        out.add(MacroAction.of("sell " + name + " (" + why + ")", this, Cmd.of("ops.sellHand", idx)));
    }

    /** A sellable Hand card every goal values at 0, or -1. */
    static int spareCard(GameState g, int me, GoalContext ctx) {
        Player p = g.players.get(me);
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (AquasGoal.neverSpare(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
            if (ctx == null || ctx.cardValue(g, me, id) <= 0) return i;
        }
        return -1;
    }

    /** Boost the cheapest flyable bundle; in the same macro-action load fuel and fly the first leg while the Turn allows. */
    private MacroAction boostAndFly(int me, BernalKit.Bundle planned) {
        String label = "boost the Bernal bundle " + planned.names() + " for " + planned.cost() + " Aquas, then fly";
        return new MacroAction(label, this, ops -> {
            GameState g = ops.state();
            Player p = g.players.get(me);
            BernalKit.Bundle b = bundle(g, me);
            if (b == null || BernalStack.freeFigures(p).isEmpty() || p.aquas < b.cost()) return false;
            String fig = BernalStack.freeFigures(p).get(0);
            List<Map<String, Integer>> items = new ArrayList<>();
            for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
            if (!ops.exec(Cmd.of("ops.boost", items, fig).labeled("boost the Bernal bundle " + b.names() + " for " + b.cost() + " Aquas"))) return false;
            flyAndAnchor(ops, fig, true); // the first leg on the route with the least expected belt loss (a fresh stack: nothing to gain by risking it)
            return true;
        }, (g, pi) -> {
            if (g.turn.op != null) return "the Operation is used";
            BernalKit.Bundle b = bundle(g, pi);
            if (b == null) return "no flyable bundle in the Hand";
            int fm = fuelMoney(g, pi, b);
            return g.players.get(pi).aquas < b.cost() + fm ? "the bundle costs " + b.cost() + " Aquas and its flight " + fm : null;
        }, null);
    }

    /** Load fuel and fly the next leg toward the best free Home Orbit; anchor when there with the Operation free. */
    private MacroAction flyAction(int me, String key, String from) { return flyAction(me, key, from, false); }

    /** {@code safe}: the route with the least expected belt loss; proposed besides the fastest when the two differ. */
    private MacroAction flyAction(int me, String key, String from, boolean safe) {
        return new MacroAction("fly the Bernal from " + from + " toward a Home Orbit" + (safe ? " (the safest route)" : ""), this, ops -> flyAndAnchor(ops, key, safe), (g, pi) -> {
            Stack s = g.players.get(pi).stacks.get(key);
            if (s == null || !from.equals(s.node)) return "the Bernal Stack is not at " + from;
            if (StateOps.hasMoved(g, key)) return "the Bernal Stack moved this Turn";
            Engines.Handle eng = bestEngine(g, pi, key);
            return eng == null || eng.net() < params.bernal.minNetThrust ? "the Bernal Stack has no usable engine" : null;
        }, null);
    }

    /** Boost the missing support to LEO and transfer it into the Bernal Stack standing there. */
    private MacroAction repair(int me, String key, String deck) {
        return new MacroAction("boost a " + deck + " and transfer it into the Bernal", this, ops -> {
            GameState g = ops.state();
            Player p = g.players.get(me);
            int hi = supportInHand(g, p, deck);
            if (hi < 0) return false;
            String id = p.hand.get(hi);
            if (!ops.exec(Cmd.of("ops.boost", List.of(Map.of("handIdx", hi))).labeled("boost the " + deck + " to LEO for the Bernal"))) return false;
            g = ops.state();
            p = g.players.get(me);
            Stack leo = p.stacks.get("leo");
            int at = -1;
            if (leo != null) for (int i = leo.cards.size() - 1; i >= 0; i--) if (id.equals(leo.cards.get(i).id)) { at = i; break; }
            if (at >= 0) ops.exec(Cmd.of("actions.transfer", "leo", key, List.of(at), 0, 0).labeled("transfer the " + deck + " into the Bernal"));
            return true;
        }, (g, pi) -> {
            Player p = g.players.get(pi);
            Stack s = p.stacks.get(key);
            if (s == null || !StateOps.atBank(p, s.node)) return "the Bernal Stack is not at the Bank";
            if (g.turn.op != null) return "the Operation is used";
            return supportInHand(g, p, deck) < 0 ? "no " + deck + " in the Hand" : null;
        }, null);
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

    /** The Aquas the bundle's boost and its flight wait for (stage 3), 0 otherwise. */
    @Override public int aquasShort(GameState g, int me) {
        if (!active(g, me) || BernalKit.bernalStack(g.players.get(me)) != null || BernalKit.handIndex(g.players.get(me), "bernal") < 0) return 0;
        BernalKit.Bundle b = bundle(g, me);
        return b == null ? 0 : Math.max(0, b.cost() + fuelMoney(g, me, b) - g.players.get(me).aquas);
    }

    /** Sets already logged as rejected (each once per game). */
    private final java.util.Set<String> rejectedLogged = new java.util.HashSet<>();

    /** Bundles tried by their route before the goal gives up on the Hand's sets and asks for another generator. */
    private static final int BUNDLE_TRIES = 6;

    /**
     * The cheapest flyable bundle whose boosted stack reaches a free Home Orbit with the fuel its flight loads ({@link #homeRoute}
     * on a copy: the route search applies the weight class with the fuel aboard and the supports' thrust modifiers, the
     * engine's own numbers). A set that flies empty but not loaded (11 P1: L2 Collimator + Photon Tether Rectenna, net 1 empty,
     * 0 with 6 tanks) is rejected and the next one tried; null when none of the first {@link #BUNDLE_TRIES} passes. Without a
     * route planner the cheapest flyable set. Memoised per plan.
     */
    BernalKit.Bundle bundle(GameState g, int me) {
        List<BernalKit.Bundle> all = BernalKit.bundles(g, me);
        if (all.isEmpty() || ctx == null || ctx.routes() == null) return all.isEmpty() ? null : all.get(0);
        Player p = g.players.get(me);
        StringBuilder taken = new StringBuilder();
        for (String o : params.bernal.homeOrbits) if (taken(g, o, me)) taken.append(o).append(',');
        Object mk = List.of("validBundle", me, List.copyOf(p.hand), BernalStack.freeFigures(p), g.cyclePos, taken.toString());
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof BernalKit.Bundle b ? b : null; }
        BernalKit.Bundle ok = null;
        for (int i = 0; i < all.size() && i < BUNDLE_TRIES && ok == null; i++) {
            BernalKit.Bundle b = all.get(i);
            String why = rejection(g, me, b);
            if (why == null) { ok = b; break; }
            if (ctx.log() != null && g.sim == null && rejectedLogged.add(b.names().toString())) ctx.log().note(g, me, ID + ": set " + b.names() + " rejected: " + why);
        }
        if (m != null) m.put(mk, ok == null ? "none" : ok);
        return ok;
    }

    /** Why the bundle's boosted stack cannot fly home (no free Home Orbit with any fuel load), or null when it can. */
    private String rejection(GameState g, int me, BernalKit.Bundle b) {
        try {
            GameState c = Sim.asCurrent(g, me);
            Player cp = c.players.get(me);
            cp.aquas = 999;
            String fig = BernalStack.freeFigures(cp).get(0);
            List<Operations.BoostItem> items = new ArrayList<>();
            for (int i : b.handIdxs()) items.add(new Operations.BoostItem(i, null));
            Operations.boost(c, items, fig, false, null);
            c.turn = com.hf4all.game.model.Turn.fresh();
            Engines.Handle eng = bestEngine(c, me, fig);
            if (eng != null && eng.net() >= params.bernal.minNetThrust && homeRoute(c, me, fig, eng) != null) return null;
            // The reading for the log: the Bernal's triangle with the flight's fuel aboard.
            String wc = "";
            try {
                com.hf4all.game.api.Rpc.call(c, "actions.loadFuel", Cmd.of("actions.loadFuel", "leo", FLIGHT_TANKS, "water", fig).args());
                for (var pl : com.hf4all.game.engine.Movement.thrustOptions(c, null, fig))
                    if (pl.ok) { wc = ", net " + pl.net + " at weight class " + pl.weightClass + " with " + FLIGHT_TANKS + " tanks"; break; }
            } catch (RuntimeException e) {
                // no loaded reading
            }
            return "net " + (eng == null ? 0 : eng.net()) + " empty" + wc + ": no free Home Orbit in reach";
        } catch (RuntimeException e) {
            return "the boost fails on a copy: " + e.getMessage();
        }
    }

    /* ---------------------------------------------------------------- the fuel ferry: water FTs to a Bernal Stack with an empty tank */

    /** The {@code missingDeck} marker of an Assessment whose Bernal Stack waits for fuel by ferry. */
    static final String FUEL = "fuel";

    /**
     * The fewest water FTs that, turned into dirt fuel in the Bernal Stack ({@code actions.ftToFuel}, a Bernal is a dirt rocket),
     * let it reach a free Home Orbit from where it stands; with that route. Null when no amount up to twice
     * {@code bernal.maxFuelTanks} does.
     */
    record FuelNeed(int fts, HomeRoute route) {}

    FuelNeed fuelNeed(GameState g, int me, String key, Engines.Handle eng) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        Object mk = List.of("fuelNeed", me, key, Json.write(s), g.cyclePos, String.valueOf(g.sites.size()));
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return m.get(mk) instanceof FuelNeed f ? f : null;
        FuelNeed out = null;
        for (int t = 2; t <= 2 * params.bernal.maxFuelTanks && out == null; t += 2) {
            GameState c = Sim.asCurrent(g, me);
            Stack cs = c.players.get(me).stacks.get(key);
            if (cs.fuel == null) cs.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(c.players.get(me), key)));
            FuelTrack.addFuel(cs.fuel, t, "dirt");
            HomeRoute r = homeRoute(c, me, key, eng, false, true);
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
        int full = RocketKit.stepsAfter(0, loaded.wetStep(), params.claimsGlory.maxFuelTanks);
        RoutePlan out = route(g, loaded, leo, s.node, full);
        if (out == null) return new Assessment(4, rebuild(g, me, key), "the Crew's Rocket with " + need.fts() + " FTs cannot reach the Bernal at " + s.node, FUEL, key);
        int tanks = RocketKit.tanksFor(dry, FuelTrack.stepToPos(loaded.wetStep()).mass(), out.fuelSpent);
        int money = need.fts() + tanks;
        d += toLeo + cur.turns(out.turns) + cur.aquas(money + Math.max(0, money - (p.aquas - params.economy.reserveAquas)));
        return new Assessment(4, d, "ferry " + need.fts() + " FTs of fuel to the Bernal at " + s.node + " (" + tanks + " tanks for the Rocket)", FUEL, key);
    }

    /**
     * The fuel ferry, as far as the Turn allows: the Crew to LEO when it is elsewhere; at LEO the Crew boards the Rocket with the
     * FTs as cargo and the Rocket's own tanks; the flight; at the Bernal the FTs are handed over and turned into dirt fuel.
     */
    private MacroAction fuelFerry(int me, String key) {
        return new MacroAction("ferry fuel to the Bernal", this, ops -> {
            boolean did = false;
            GameState g = ops.state();
            Player p = g.players.get(me);
            Stack bs = p.stacks.get(key);
            if (bs == null) return false;
            Engines.Handle eng = bestEngine(g, me, key);
            FuelNeed need = eng == null ? null : fuelNeed(g, me, key, eng);
            if (need == null) return false;
            String leo = GameData.get().map.leo;
            DecisionLog log = ctx == null ? null : ctx.log();
            StateOps.CrewLoc loc = RocketKit.crew(g, me);
            if (loc == null) return false;
            Stack rocket = p.stacks.rocket;
            int aboard = rocket != null && "rocket".equals(loc.key()) ? rocket.ftsOr0() : 0;
            if (aboard < need.fts() && !leo.equals(loc.node())) { // fetch the Crew to LEO first
                RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
                if (ship == null || ship.key() == null || StateOps.hasMoved(g, "rocket")) return false;
                return RocketKit.flyTo(ops, log, "rocket", route(g, ship, ship.node(), leo, ship.fuelSteps()), ship.engine()) != Flight.Outcome.NOT_STARTED;
            }
            if (aboard < need.fts()) { // at LEO: the Crew into the Rocket, the FTs as cargo, the Rocket's tanks
                if (!"rocket".equals(loc.key())) {
                    if (!RocketKit.assemble(ops, c -> false)) return false;
                    did = true;
                }
                if (!ops.exec(Cmd.of("actions.transfer", "leo", "rocket", List.of(), need.fts() - aboard, 0).labeled(need.fts() + " FTs as cargo for the Bernal"))) return did;
                did = true;
                g = ops.state();
                p = g.players.get(me);
                RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
                if (ship == null) return did;
                RoutePlan out = route(g, ship, ship.node(), bs.node, RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.claimsGlory.maxFuelTanks));
                if (out == null) return did;
                int tanks = out.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), out.fuelSpent) : 0;
                if (tanks > 0 && (p.aquas - params.economy.reserveAquas < tanks || !RocketKit.loadFuel(ops, "rocket", tanks))) return did;
            }
            g = ops.state();
            RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
            if (ship == null) return did;
            if (!ship.node().equals(bs.node) && !StateOps.hasMoved(g, "rocket")) {
                if (RocketKit.flyTo(ops, log, "rocket", route(g, ship, ship.node(), bs.node, ship.fuelSteps()), ship.engine()) != Flight.Outcome.NOT_STARTED) did = true;
            }
            g = ops.state();
            p = g.players.get(me);
            Stack r = p.stacks.rocket;
            Stack b = p.stacks.get(key);
            if (r != null && b != null && r.node.equals(b.node) && g.move == null && r.ftsOr0() > 0) {
                int n = Math.min(r.ftsOr0(), need.fts());
                if (ops.exec(Cmd.of("actions.transfer", "rocket", key, List.of(), n, 0).labeled("hand " + n + " FTs to the Bernal"))
                        && ops.exec(Cmd.of("actions.ftToFuel", n, "water", key).labeled("the FTs become the Bernal's dirt fuel"))) did = true;
            }
            return did;
        }, null, null);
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
            int full = RocketKit.stepsAfter(0, FuelTrack.massToStep(ship.dry()), params.claimsGlory.maxFuelTanks);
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
     * The ferry, as far as the Turn allows: the Crew comes to LEO when it is elsewhere, the support is boosted to LEO
     * (Operation), the Crew's Rocket takes it there with the fuel of the trip, flies to the Bernal's Space and transfers it into
     * the Bernal Stack; then anchors.
     */
    private MacroAction ferry(int me, String key, String deck) {
        return new MacroAction("ferry a " + deck + " to the Bernal", this, ops -> {
            boolean did = false;
            GameState g = ops.state();
            Player p = g.players.get(me);
            String leo = GameData.get().map.leo;
            Stack bs = p.stacks.get(key);
            if (bs == null) return false;
            DecisionLog log = ctx == null ? null : ctx.log();
            StateOps.CrewLoc loc = RocketKit.crew(g, me);
            if (loc == null) return false;
            // The Crew elsewhere without the card: fly it to LEO first.
            if (!leo.equals(loc.node()) && !"rocket".equals(ferried(g, me, deck))) {
                RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
                if (ship == null || ship.key() == null || StateOps.hasMoved(g, "rocket")) return false;
                return RocketKit.flyTo(ops, log, "rocket", route(g, ship, ship.node(), leo, ship.fuelSteps()), ship.engine()) != Flight.Outcome.NOT_STARTED;
            }
            // The card from the Hand to LEO.
            if (ferried(g, me, deck) == null) {
                int hi = supportInHand(g, p, deck);
                if (hi < 0 || g.turn.op != null) return false;
                if (!ops.exec(Cmd.of("ops.boost", List.of(Map.of("handIdx", hi))).labeled("boost the " + deck + " to LEO for the Bernal at " + bs.node))) return false;
                did = true;
            }
            // At LEO: the Crew and the card into the Rocket, the fuel of the trip.
            g = ops.state();
            p = g.players.get(me);
            if ("leo".equals(ferried(g, me, deck))) {
                Stack leoStack = p.stacks.get("leo");
                String cardId = leoStack.cards.get(supportIn(g, p, leoStack, deck)).id;
                boolean[] taken = new boolean[1];
                if (RocketKit.assemble(ops, c -> {
                    if (!taken[0] && c.id.equals(cardId)) { taken[0] = true; return true; }
                    return false;
                })) did = true;
                g = ops.state();
                p = g.players.get(me);
                RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
                if (ship == null) return did;
                RoutePlan out = route(g, ship, ship.node(), bs.node, RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.claimsGlory.maxFuelTanks));
                if (out == null) return did;
                int tanks = out.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), out.fuelSpent) : 0;
                if (tanks > 0 && ship.atBank()) {
                    if (p.aquas - params.economy.reserveAquas < tanks) return did;
                    if (!RocketKit.loadFuel(ops, "rocket", tanks)) return did;
                    did = true;
                }
            }
            // The Rocket with the card flies to the Bernal and hands it over.
            g = ops.state();
            RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
            if (ship == null || !"rocket".equals(ferried(g, me, deck))) return did;
            Stack target = g.players.get(me).stacks.get(key);
            if (!ship.node().equals(target.node) && !StateOps.hasMoved(g, "rocket")) {
                Flight.Outcome o = RocketKit.flyTo(ops, log, "rocket", route(g, ship, ship.node(), target.node, ship.fuelSteps()), ship.engine());
                if (o != Flight.Outcome.NOT_STARTED) did = true;
            }
            g = ops.state();
            p = g.players.get(me);
            Stack r = p.stacks.rocket;
            Stack b = p.stacks.get(key);
            if (r != null && b != null && r.node.equals(b.node) && g.move == null) {
                int idx = supportIn(g, p, r, deck);
                if (idx >= 0 && ops.exec(Cmd.of("actions.transfer", "rocket", key, List.of(idx), 0, 0).labeled("hand the " + deck + " to the Bernal"))) {
                    did = true;
                    g = ops.state();
                    p = g.players.get(me);
                    if (g.turn.op == null && BernalStack.isHomeOrbit(b.node) && BernalStack.anchorOpt(g, p, key, false).ok)
                        ops.exec(Cmd.of("ops.anchor", key, Map.of(), false, false).labeled("anchor the Home Bernal at " + GameData.get().map.name(b.node)));
                }
            }
            return did;
        }, null, null);
    }

    /** The flight and the anchoring, on the real game or the simulation; true when any command was accepted. */
    boolean flyAndAnchor(GameOps ops, String key) { return flyAndAnchor(ops, key, false); }

    /** {@code safe}: the route with the least expected belt loss ({@link BeltRisk#riskAware}) instead of the fastest. */
    boolean flyAndAnchor(GameOps ops, String key, boolean safe) {
        GameState g = ops.state();
        int me = ops.me();
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        DecisionLog log = ctx == null ? null : ctx.log();
        if (s == null || g.current != me || g.move != null || g.pending != null) return false;
        boolean did = boardCrew(ops, key);
        g = ops.state();
        p = g.players.get(me);
        s = p.stacks.get(key);
        if (!BernalStack.isHomeOrbit(s.node) || !BernalStack.anchorOpt(g, p, key, false).ok) {
            if (StateOps.hasMoved(g, key)) return did;
            Engines.Handle eng = bestEngine(g, me, key);
            if (eng == null || eng.net() < params.bernal.minNetThrust) return did;
            HomeRoute r = homeRoute(g, me, key, eng, true, safe);
            if (r == null) { if (log != null && g.sim == null) log.note(g, me, ID + ": no free Home Orbit reachable from " + s.node); return did; }
            RoutePlan.Leg leg = r.plan().movingLegs().isEmpty() ? null : r.plan().movingLegs().get(0);
            if (leg == null) return did;
            if (r.load() > 0) {
                if (!ops.exec(Cmd.of("actions.loadFuel", "leo", r.load(), "water", key).labeled("dirt fuel for the Bernal: " + r.load() + " tanks"))) return did;
                did = true;
            }
            Flight.Outcome out = Flight.fly(ops, log, key, leg, r.uidOf(leg));
            if (log != null && g.sim == null) log.note(ops.state(), me, ID + ": flight " + out + " (" + leg.from() + " -> " + leg.to() + ", target " + r.orbit() + ")");
            if (out == Flight.Outcome.LOST) return true;
            if (out != Flight.Outcome.NOT_STARTED) did = true;
        }
        g = ops.state();
        p = g.players.get(me);
        s = p.stacks.get(key);
        if (s != null && g.turn.op == null && g.move == null && BernalStack.isHomeOrbit(s.node)) {
            BernalStack.AnchorOpt o = BernalStack.anchorOpt(g, p, key, false);
            if (o.ok && ops.exec(Cmd.of("ops.anchor", key, Map.of(), false, false).labeled("anchor the Home Bernal at " + o.place))) did = true;
        }
        return did;
    }

    /**
     * The Crew boards the Bernal Stack when both stand in LEO and the Crew is in the Bank stack: a stack with a Colocated Human
     * is never the target of a Glitch event (K2b), the Crew repairs a Glitch on the same Space (G7), and anchoring in a Home
     * Orbit takes it into the Home Bernal anyway; aboard, its triangle coasts the stack through a radiation belt. Only when the
     * Bernal still flies with the Crew's mass aboard and its route's worst Belt Roll is no worse than without the Crew.
     */
    private boolean boardCrew(GameOps ops, String key) {
        GameState g = ops.state();
        int me = ops.me();
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (s == null || loc == null || !"leo".equals(loc.key()) || !GameData.get().map.leo.equals(s.node) || StateOps.hasMoved(g, key)) return false;
        GameState trial = Sim.asCurrent(g, me);
        try {
            Rpc.call(trial, "actions.transfer", Cmd.of("actions.transfer", "leo", key, List.of(loc.idx()), 0, 0).args());
            Engines.Handle e = bestEngine(trial, me, key);
            HomeRoute r = e == null || e.net() < params.bernal.minNetThrust ? null : homeRoute(trial, me, key, e, true, true);
            Engines.Handle e0 = bestEngine(g, me, key);
            HomeRoute r0 = e0 == null ? null : homeRoute(g, me, key, e0, true, true);
            // Aboard, the Crew's triangle can coast the Bernal through a belt (net 12-14: no card lost); never board for a worse belt.
            if (r == null || (r0 != null && r.plan().worstBelt > r0.plan().worstBelt)) return false;
        } catch (RuntimeException ex) {
            return false;
        }
        return ops.exec(Cmd.of("actions.transfer", "leo", key, List.of(loc.idx()), 0, 0).labeled("the Crew boards the Bernal Stack"));
    }

    /* ---------------------------------------------------------------- engines and routes */

    /**
     * The Bernal card's engine (never the triangle of a Crew riding in the stack), read on a copy where we are current with a fresh
     * Turn and some fuel (memoised).
     */
    Engines.Handle bestEngine(GameState g, int me, String key) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null) return null;
        Object mk = List.of("engine", me, key, Json.write(s), g.cyclePos);
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return (Engines.Handle) m.get(mk);
        GameState c = Sim.asCurrent(g, me);
        Stack cs = c.players.get(me).stacks.get(key);
        if (FuelTrack.fuelSteps(cs.fuel) == 0) { // an empty tank hides the engine: read it with one tank of dirt fuel
            if (cs.fuel == null) cs.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(c.players.get(me), key)));
            FuelTrack.addFuel(cs.fuel, 1, "dirt");
        }
        Engines.Handle best = null, crew = null;
        for (Engines.Handle h : Engines.of(c, key)) {
            // The Bernal card's triangle is the dirt rocket; a Crew riding along has its own, used only to coast (crewEngine).
            if (h.idx() < cs.cards.size() && cs.cards.get(h.idx()).crew != null) { crew = h; continue; }
            if (h.idx() >= cs.cards.size() || !BernalStack.isBernalCard(cs.cards.get(h.idx()))) continue;
            if (best == null || h.net() > best.net()) best = h;
        }
        if (m != null) { m.put(mk, best); m.put(List.of("crewEngine", mk), crew == null ? "none" : crew); }
        return best;
    }

    /** The triangle of a Crew riding in the Bernal Stack (coast only for the planner), or null. */
    Engines.Handle crewEngine(GameState g, int me, String key) {
        Stack s = g.players.get(me).stacks.get(key);
        if (s == null || s.cards.stream().noneMatch(c -> c.crew != null)) return null;
        bestEngine(g, me, key);
        Map<Object, Object> m = memo();
        Object v = m == null ? null : m.get(List.of("crewEngine", List.of("engine", me, key, Json.write(s), g.cyclePos)));
        return v instanceof Engines.Handle h ? h : null;
    }

    /** The fastest route to a free Home Orbit with the fuel the stack has or (at the Bank) can load; null when none is reachable. */
    HomeRoute homeRoute(GameState g, int me, String key, Engines.Handle eng) { return homeRoute(g, me, key, eng, false); }

    /** {@code affordable}: only the tanks the Bank's Aquas pay for now (above {@code economy.reserveAquas}), for the real flight. */
    HomeRoute homeRoute(GameState g, int me, String key, Engines.Handle eng, boolean affordable) { return homeRoute(g, me, key, eng, affordable, false); }

    /**
     * {@code safe}: rank by the expected belt loss weighed against Turns ({@link BeltRisk#riskAware}) instead of belt-free first,
     * then the fewest Turns. The planner gets the Bernal's engine and, with the Crew aboard, the Crew's coast-only triangle.
     */
    HomeRoute homeRoute(GameState g, int me, String key, Engines.Handle eng, boolean affordable, boolean safe) {
        RoutePlanner planner = ctx == null ? null : ctx.routes();
        if (planner == null) return null;
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        int dry = s.fuel != null ? s.fuel.dry : Math.max(1, StateOps.cargoMass(p, key));
        int fuelSteps = FuelTrack.fuelSteps(s.fuel);
        int wetStep = s.fuel != null ? s.fuel.wet : FuelTrack.massToStep(dry);
        int wetMass = FuelTrack.stepToPos(wetStep).mass();
        boolean atBank = StateOps.atBank(p, s.node);
        // At the Bank: a few tank counts up to twice bernal.maxFuelTanks (a heavy Bernal needs more fuel, but more fuel is heavier).
        int max = 2 * params.bernal.maxFuelTanks;
        int cap = affordable ? Math.min(max, p.aquas - params.economy.reserveAquas) : max;
        cap = atBank ? Math.max(0, Math.min(cap, FuelTrack.MAX_MASS - wetMass)) : 0;
        java.util.TreeSet<Integer> options = new java.util.TreeSet<>();
        if (fuelSteps > 0) options.add(0);
        for (int t = 2; t < cap; t += 2) options.add(t);
        if (cap > 0) options.add(cap);
        HomeRoute best = null;
        Engines.Handle crew = crewEngine(g, me, key);
        List<com.hf4all.planner.api.EngineSpec> specs = crew == null ? List.of(eng.spec()) : List.of(eng.spec(), Engines.coastOnly(crew.spec()));
        List<Integer> uids = crew == null ? java.util.Collections.singletonList(eng.uid()) : java.util.Arrays.asList(eng.uid(), crew.uid());
        boolean crewAboard = s.cards.stream().anyMatch(c -> c.crew != null);
        String preferred = preferredOrbit(s);
        lastGame = g;
        lastMe = me;
        double bestCost = Double.MAX_VALUE;
        String refused = null;
        for (int tanks : options) {
            int steps = fuelSteps + (FuelTrack.massToStep(wetMass + tanks) - wetStep);
            if (steps <= 0) continue;
            Routes routes = ctx.routes(new RoutePlanner.Query(s.node, specs, dry, steps, g.cyclePos % 12));
            for (String orbit : orbits(preferred)) {
                if (!BernalStack.isHomeOrbit(orbit) || taken(g, orbit, me)) continue;
                for (RoutePlan r : routes.all(orbit)) {
                    double pLoss = com.hf4all.game.bot.BeltRisk.pFailOfWorst(s.cards, r.worstBelt);
                    if (crewAboard && pLoss >= params.bernal.maxBeltLossP) { // never gamble the Home Bernal with the Crew aboard
                        if (refused == null) refused = "home flight to " + orbit + " via a belt refused: belt loss p=" + String.format(java.util.Locale.ROOT, "%.2f", pLoss);
                        continue;
                    }
                    RoutePlan.Leg leg = r.movingLegs().isEmpty() ? null : r.movingLegs().get(0);
                    int need = Math.max(1, r.fuelSpent + (leg != null && leg.afterburn() ? eng.abSteps() : 0));
                    int load = 0;
                    if (need > fuelSteps) {
                        if (!atBank) continue;
                        Integer wet = FuelTrack.requiredWet(dry, need);
                        load = wet == null ? tanks : Math.min(tanks, Math.max(1, wet - wetMass));
                    }
                    // The price: Turns, tanks, the belt risk to the whole Home; the card's own orbit first (a Turn's worth).
                    double cost = cur.turns(r.turns) + cur.aquas(load) + beltRisk(pLoss) + (orbit.equals(preferred) ? -cur.turns(1) : 0)
                            + (safe ? beltRisk(pLoss) : 0);
                    if (best == null || cost < bestCost - 1e-9 || (Math.abs(cost - bestCost) < 1e-9 && Routes.SAFEST_FASTEST.compare(r, best.plan()) < 0)) {
                        best = new HomeRoute(orbit, r, load, eng, uids, pLoss);
                        bestCost = cost;
                    }
                }
            }
        }
        lastRefusal = best == null ? refused : null;
        return best;
    }

    /** Why the last {@link #homeRoute} found nothing although routes exist (every one crosses a belt too risky with the Crew aboard), or null. */
    private String lastRefusal;

    /** The belt risk of a home flight: {@code riskWeight x P(loss) x bernal.homeValue} (the whole Home is at stake). */
    double beltRisk(double pLoss) { return params.planner.riskWeight * pLoss * cur.vp(params.bernal.homeValue); }

    /** The Home Orbit the stack's Bernal card prefers ({@code bernal.cardOrbits}), or null. */
    private String preferredOrbit(Stack s) {
        for (CardInst c : s.cards) {
            if (!BernalStack.isBernalCard(c)) continue;
            String name = GameData.get().cards.def(c.id).front().name;
            return params.bernal.cardOrbits == null ? null : params.bernal.cardOrbits.get(name);
        }
        return null;
    }

    /** {@code bernal.homeOrbits}, the preferred one first. */
    private List<String> orbits(String preferred) {
        List<String> out = new ArrayList<>();
        if (preferred != null) out.add(preferred);
        for (String o : params.bernal.homeOrbits) if (!o.equals(preferred) && (!params.bernal.remoteOrbits.contains(o) || sitesInReach(o))) out.add(o);
        return out;
    }

    /**
     * From a remote orbit, does the Crew's own engine (fuel loaded at the Bank) reach some Site within {@code planner.maxTurns}?
     * A Home there with no target in reach leaves the Crew idle (7 P1 on 957). Memoised per plan.
     */
    private boolean sitesInReach(String orbit) {
        if (ctx == null || ctx.routes() == null || lastGame == null) return true;
        GameState g = lastGame;
        int me = lastMe;
        Map<Object, Object> m = memo();
        Object mk = List.of("sitesInReach", me, orbit, g.cyclePos);
        if (m != null && m.containsKey(mk)) return (Boolean) m.get(mk);
        boolean ok = false;
        RocketKit.EngineInfo crew = RocketKit.crewOnly(g, me, ctx);
        if (crew != null) {
            int fuel = RocketKit.stepsAfter(0, FuelTrack.massToStep(crew.dry()), params.claimsGlory.maxFuelTanks);
            RocketKit.Ship ship = new RocketKit.Ship("rocket", orbit, crew.engine(), crew.dry(), fuel, FuelTrack.massToStep(crew.dry()), true);
            com.hf4all.game.bot.Routes rt = RocketKit.routes(ctx, ship, orbit, fuel, g.cyclePos);
            if (rt != null) for (String n : rt.reachable()) {
                com.hf4all.game.data.GameMap.Node node = GameData.get().map.node(n);
                if (node == null || !node.isSite()) continue;
                RoutePlan r = rt.best(n);
                if (r != null && r.turns <= params.planner.maxTurns) { ok = true; break; }
            }
        }
        if (m != null) m.put(mk, ok);
        return ok;
    }

    /** The position {@link #homeRoute} prices (for {@link #sitesInReach}). */
    private GameState lastGame;
    private int lastMe;

    /** An orbit with an Anchored Bernal, or with a rival's Bernal Stack that will anchor there first. */
    private static boolean taken(GameState g, String orbit, int me) {
        for (Player q : g.players) for (String k : BernalStack.KEYS) {
            Stack t = q.stacks.get(k);
            if (t == null || !orbit.equals(t.node)) continue;
            if (BernalStack.isAnchored(t) || (q.idx != me && BernalStack.holdsCard(t))) return true;
        }
        return false;
    }

    /* ---------------------------------------------------------------- supports */

    /** What the Bernal Stack lacks to be Operational: "generator", "reactor" or "radiator" (a generator when unclear). */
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
     * the Hand needs one. Once a bundle is chosen (stage 3) the supports outside it are spare: their sale pays for the boost.
     */
    @Override public double cardValue(GameState g, int me, String cardId) {
        Player p = g.players.get(me);
        if (!active(g, me) || Contracts.isContract(cardId)) return 0;
        int at = p.hand.indexOf(cardId);
        if (at >= 0 && !"bernal".equals(GameData.get().cards.deckOf(cardId)) && BernalKit.handIndex(p, "bernal") >= 0 && BernalKit.bernalStack(p) == null) {
            BernalKit.Bundle b = bundle(g, me);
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
}
