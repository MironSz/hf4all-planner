package com.hf4all.game.bot.goals;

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
 *   <li>the boost: {@code turns(1) + aquas(max(0, cost + fuelMoney - aquas))}, fuelMoney = the tanks of the bundle's route to a free Home Orbit (boosted on a copy) + {@code economy.reserveAquas}, 2 + reserve before the bundle is complete;
 *       the cost is the bundle's, or before the bundle is complete the quote of the Bernal and its supports in the Hand plus
 *       {@link #SUPPORT_COST} per missing support ({@link #BERNAL_COST} before any Bernal is known);</li>
 *   <li>the flight: {@code turns(route Turns to the best free Home Orbit) + aquas(tanks still to load + tanks the Aquas above
 *       the reserve do not pay for)} once the stack is
 *       on the map ({@link #FLIGHT_TURNS} as the estimate before), unreachable = {@link Currency#UNREACHABLE};</li>
 *   <li>the anchoring: {@code turns(1)}.</li>
 * </ol>
 * A Bernal Stack that is not Operational (an event took a support) counts the missing support like stages 2-3 while it
 * stands at the Bank in LEO; away from LEO the ferry is not modelled yet (unreachable). Importance: {@code bernal.priority}
 * x a time factor of 1.0 up to {@code bernal.maxYear}, falling linearly to {@code bernal.importanceAtAbandon} at
 * {@code bernal.abandonAfterYear}.
 */
public final class HomeBernalGoal implements Goal {

    /** Turns the flight to a Home Orbit is assumed to take before the stack is on the map. */
    public static final int FLIGHT_TURNS = 3;
    /** Aquas a missing support is assumed to add to the boost. */
    public static final int SUPPORT_COST = 3;
    /** Aquas the Bernal card is assumed to cost to boost before any Bernal is visible. */
    public static final int BERNAL_COST = 11;

    public static final String ID = "home-bernal";

    /** Where the goal stands: the stage (1-5, 0 done, -1 the repair of a stack on the map), its distance and a short reading for the log. */
    public record Assessment(int stage, double distance, String detail, String missingDeck, String key) {}

    /** The best route of the Bernal Stack to a free Home Orbit with the tanks it needs. */
    record HomeRoute(String orbit, RoutePlan plan, int load, Engines.Handle engine) {}

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public HomeBernalGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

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

    @Override public double distance(GameState g, int me) { return assess(g, me).distance(); }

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
        double fly = cur.turns(FLIGHT_TURNS), anchor = cur.turns(1);
        Stack s = BernalKit.bernalStack(p);
        if (s != null) {
            String key = BernalKit.keyOf(p, s);
            Engines.Handle eng = bestEngine(g, me, key);
            if (eng != null && eng.net() >= params.bernal.minNetThrust) {
                if (BernalStack.isHomeOrbit(s.node) && BernalStack.anchorOpt(g, p, key, false).ok) return new Assessment(5, anchor, "at " + s.node + ", anchor", null, key);
                HomeRoute r = homeRoute(g, me, key, eng);
                if (r == null) return new Assessment(4, Currency.UNREACHABLE, "no free Home Orbit reachable from " + s.node, null, key);
                int shortBy = Math.max(0, r.load() - (p.aquas - params.economy.reserveAquas));
                return new Assessment(4, cur.turns(r.plan().turns) + cur.aquas(r.load() + shortBy) + anchor, "fly " + s.node + " -> " + r.orbit() + " in " + r.plan().turns + " Turns, load " + r.load(), null, key);
            }
            // Not Operational (or too weak): the missing support, boosted to LEO and transferred into the stack.
            String deck = missingInStack(g, p, s);
            if (!StateOps.atBank(p, s.node)) return new Assessment(-1, Currency.UNREACHABLE, "the Bernal at " + s.node + " lacks a " + deck + " away from LEO (ferry not modelled)", deck, key);
            int hi = supportInHand(g, p, deck);
            if (hi >= 0) return new Assessment(-1, boostShare(p, quote(g, me, List.of(hi))) + fly + anchor, "boost a " + deck + " into the Bernal at LEO", deck, key);
            return new Assessment(-1, researchShare(g, p, deck) + boostShare(p, SUPPORT_COST) + fly + anchor, "research a " + deck + " for the Bernal at LEO", deck, key);
        }
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi >= 0) {
            BernalKit.Bundle b = BernalKit.bestBundle(g, me, memo());
            if (b != null) {
                int fm = fuelMoney(g, me, b);
                return new Assessment(3, cur.turns(1) + cur.aquas(Math.max(0, b.cost() + fm - p.aquas)) + fly + anchor, "boost " + b.names() + " for " + b.cost() + " + " + fm + " fuel money, have " + p.aquas, null, null);
            }
            List<String> missing = missingChain(g, p, p.hand, bi);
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
                BernalKit.Bundle b = BernalKit.bestBundle(g, me, memo());
                int fm = b == null ? 0 : fuelMoney(g, me, b); // fuel for the flight too: a Bernal left in LEO waits exposed to Pad Explosions
                if (opFree && b != null && p.aquas >= b.cost() + fm && !BernalStack.freeFigures(p).isEmpty()) out.add(boostAndFly(me, b));
                if (opFree && b != null && p.aquas < b.cost() + fm) addSale(g, me, out, "money for the Bernal boost");
            }
            case 4 -> {
                if (!StateOps.hasMoved(g, a.key())) out.add(flyAction(me, a.key(), BernalKit.bernalStack(p).node));
            }
            case 5 -> {
                if (opFree) out.add(MacroAction.of("anchor the Home Bernal at " + BernalKit.bernalStack(p).node, this, Cmd.of("ops.anchor", a.key(), Map.of(), false, false)));
            }
            case -1 -> {
                if (a.distance() >= Currency.UNREACHABLE) {
                    if (ctx.log() != null && g.sim == null) ctx.log().note(g, me, ID + ": " + a.detail());
                    break;
                }
                int hi = supportInHand(g, p, a.missingDeck());
                if (opFree && hi >= 0) out.add(repair(me, a.key(), a.missingDeck()));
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
        }, null);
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
            if (Contracts.isContract(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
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
            BernalKit.Bundle b = BernalKit.bestBundle(g, me, memo());
            if (b == null || BernalStack.freeFigures(p).isEmpty() || p.aquas < b.cost()) return false;
            String fig = BernalStack.freeFigures(p).get(0);
            List<Map<String, Integer>> items = new ArrayList<>();
            for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
            if (!ops.exec(Cmd.of("ops.boost", items, fig).labeled("boost the Bernal bundle " + b.names() + " for " + b.cost() + " Aquas"))) return false;
            flyAndAnchor(ops, fig);
            return true;
        }, (g, pi) -> {
            if (g.turn.op != null) return "the Operation is used";
            BernalKit.Bundle b = BernalKit.bestBundle(g, pi, memo());
            if (b == null) return "no flyable bundle in the Hand";
            int fm = fuelMoney(g, pi, b);
            return g.players.get(pi).aquas < b.cost() + fm ? "the bundle costs " + b.cost() + " Aquas and its flight " + fm : null;
        }, null);
    }

    /** Load fuel and fly the next leg toward the best free Home Orbit; anchor when there with the Operation free. */
    private MacroAction flyAction(int me, String key, String from) {
        return new MacroAction("fly the Bernal from " + from + " toward a Home Orbit", this, ops -> flyAndAnchor(ops, key), (g, pi) -> {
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

    /** The flight and the anchoring, on the real game or the simulation; true when any command was accepted. */
    boolean flyAndAnchor(GameOps ops, String key) {
        GameState g = ops.state();
        int me = ops.me();
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        DecisionLog log = ctx == null ? null : ctx.log();
        if (s == null || g.current != me || g.move != null || g.pending != null) return false;
        boolean did = false;
        if (!BernalStack.isHomeOrbit(s.node) || !BernalStack.anchorOpt(g, p, key, false).ok) {
            if (StateOps.hasMoved(g, key)) return false;
            Engines.Handle eng = bestEngine(g, me, key);
            if (eng == null || eng.net() < params.bernal.minNetThrust) return false;
            HomeRoute r = homeRoute(g, me, key, eng, true);
            if (r == null) { if (log != null && g.sim == null) log.note(g, me, ID + ": no free Home Orbit reachable from " + s.node); return false; }
            RoutePlan.Leg leg = r.plan().movingLegs().isEmpty() ? null : r.plan().movingLegs().get(0);
            if (leg == null) return false;
            if (r.load() > 0) {
                if (!ops.exec(Cmd.of("actions.loadFuel", "leo", r.load(), "water", key).labeled("dirt fuel for the Bernal: " + r.load() + " tanks"))) return false;
                did = true;
            }
            Flight.Outcome out = Flight.fly(ops, log, key, leg, eng.uid());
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

    /* ---------------------------------------------------------------- engines and routes */

    /** The engine with the best net thrust of the Bernal Stack, read on a copy where we are current with a fresh Turn and some fuel (memoised). */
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
        Engines.Handle best = null;
        for (Engines.Handle h : Engines.of(c, key)) if (best == null || h.net() > best.net()) best = h;
        if (m != null) m.put(mk, best);
        return best;
    }

    /** The fastest route to a free Home Orbit with the fuel the stack has or (at the Bank) can load; null when none is reachable. */
    HomeRoute homeRoute(GameState g, int me, String key, Engines.Handle eng) { return homeRoute(g, me, key, eng, false); }

    /** {@code affordable}: only the tanks the Bank's Aquas pay for now (above {@code economy.reserveAquas}), for the real flight. */
    HomeRoute homeRoute(GameState g, int me, String key, Engines.Handle eng, boolean affordable) {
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
        for (int tanks : options) {
            int steps = fuelSteps + (FuelTrack.massToStep(wetMass + tanks) - wetStep);
            if (steps <= 0) continue;
            Routes routes = ctx.routes(new RoutePlanner.Query(s.node, List.of(eng.spec()), dry, steps, g.cyclePos % 12));
            for (String orbit : params.bernal.homeOrbits) {
                if (!BernalStack.isHomeOrbit(orbit) || taken(g, orbit, me)) continue;
                RoutePlan r = routes.best(orbit);
                if (r == null) continue;
                RoutePlan.Leg leg = r.movingLegs().isEmpty() ? null : r.movingLegs().get(0);
                int need = Math.max(1, r.fuelSpent + (leg != null && leg.afterburn() ? eng.abSteps() : 0));
                int load = 0;
                if (need > fuelSteps) {
                    if (!atBank) continue;
                    Integer wet = FuelTrack.requiredWet(dry, need);
                    load = wet == null ? tanks : Math.min(tanks, Math.max(1, wet - wetMass));
                }
                if (best == null || r.turns < best.plan().turns || (r.turns == best.plan().turns && load < best.load())) best = new HomeRoute(orbit, r, load, eng);
            }
        }
        return best;
    }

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

    /** Bernal 100; a good generator 40; a radiator 15 while a Bernal is owned and not anchored; a reactor 10 while a generator in the Hand needs one. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        Player p = g.players.get(me);
        if (!active(g, me) || Contracts.isContract(cardId)) return 0;
        return switch (GameData.get().cards.deckOf(cardId)) {
            case "bernal" -> 100;
            case "generator" -> BernalKit.goodGenerator(g, p, cardId) ? 40 : 0;
            case "radiator" -> BernalKit.ownsBernal(p) ? 15 : 0;
            case "reactor" -> BernalKit.generatorNeedsReactor(p) ? 10 : 0;
            default -> 0;
        };
    }
}
