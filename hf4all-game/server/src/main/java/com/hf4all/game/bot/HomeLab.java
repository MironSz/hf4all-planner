package com.hf4all.game.bot;

import com.hf4all.game.bot.goals.DirtsideBernalGoal;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.data.Rules;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Home Bernal upgraded into a Lab ({@code homeLab.*}, used by {@link HybridBot}): a committed multi-Turn plan run before the
 * {@link GoalBot}'s Turn.
 * <ol>
 *   <li><b>Start</b>: our Home Bernal unpromoted, a Space next to a Colony of ours of its dome type (2A3b) where it may anchor (2A5a) and,
 *       under Module 4, whose Colony becomes its Dirtside (4C7e); the supports that make it Operational there (and a spare set for the way
 *       back, when the return is planned: anchoring decommissions the chain and every radiator, 2A5b) boosted to the Home Bernal (2B3e);
 *       then it unanchors with a full Fuel Strip of free dirt (2B6c) and flies on its own triangle.</li>
 *   <li><b>Out</b>: one leg a Turn along the planner's route; on the Space it anchors (an Operation, or the Industrialist's free action).</li>
 *   <li><b>Promote</b>: the promotion (an Operation, or the Prospector's free action) at the Colony of its dome.</li>
 *   <li><b>Decide</b>: back to a free Home Orbit (unanchor, fly, anchor: the promoted Home Bernal keeps its HOME Ability, 2B3i) when that is
 *       worth more than staying as a Dirtside Bernal (its Dirtsides' hydration against the Home's 6 and its yearly profit).</li>
 * </ol>
 * While the Bernal is ours to fly the {@link com.hf4all.game.bot.goals.HomeBernalGoal} is muted; a trip that makes no progress for
 * {@code homeLab.maxStuckTurns} Turns is given back to the goals (the Home Bernal goal brings a stranded Bernal home).
 */
final class HomeLab {

    enum Phase { IDLE, OUT, PROMOTE, BACK, DONE }

    private final int pi;
    private final BotParams params;
    private final DecisionLog log;

    private Phase phase = Phase.IDLE;
    private String key;
    private String target;
    private boolean wantReturn;
    private int stuck;
    private int lastYear = -1;
    private String lastNode;
    private String turnKey = "";

    HomeLab(int pi, BotParams params, DecisionLog log) {
        this.pi = pi;
        this.params = params;
        this.log = log;
    }

    Phase phase() { return phase; }

    /** The Home Bernal goal stays out of the way: the Bernal is unanchored on our trip, or anchored away awaiting its promotion and return. */
    boolean muting() { return phase == Phase.OUT || phase == Phase.BACK || phase == Phase.PROMOTE; }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    private static GameMap map() { return GameData.get().map; }

    private void note(GameState g, String s) { if (log != null) log.note(g, pi, "home-lab: " + s); }

    /** Once per Turn, before the goals: start, continue or end the trip. */
    void turn(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        String tk = g.year + ":" + g.turnNo + ":" + g.current;
        if (tk.equals(turnKey)) return;
        turnKey = tk;
        if (!params.homeLab.enabled || !StateOps.hasModule(g, "m2") || phase == Phase.DONE) return;
        try {
            switch (phase) {
                case IDLE -> start(ops, routes);
                case OUT -> out(ops, routes);
                case PROMOTE -> promote(ops, routes);
                case BACK -> back(ops, routes);
                default -> { }
            }
        } catch (RuntimeException e) {
            note(ops.state(), "error " + e + " - the trip ends here");
            phase = Phase.DONE;
        }
        if (ops.state().pending != null) turnKey = ""; // a decision opened (an exomigration): the step resumes once it is made
    }

    /* ------------------------------------------------------------------ start */

    /** A Space where the Bernal may anchor next to a Colony of ours of its dome type, with the hydration of the Factories that become its Dirtsides. */
    record Target(String node, int hydration, int dirtsides) {}

    static List<Target> targets(GameState g, int me, CardDb.Dome dome) {
        List<Target> out = new ArrayList<>();
        if (dome == null) return out;
        Set<String> taken = new HashSet<>();
        for (BernalStack.Dirtside d : BernalStack.dirtsides(g)) taken.add(d.site());
        Set<String> seen = new HashSet<>();
        for (String id : StateOps.siteIds(g)) {
            Site st = g.sites.get(id);
            if (st == null || !st.factory || !st.colony || st.claim == null || st.claim != me || taken.contains(id) || Operations.isLuna(id)) continue;
            if (Promotion.colonyKind(dome, map().node(id)) == null) continue;
            for (String n : DirtsideBernalGoal.anchorSpaces(id)) {
                if (!seen.add(n) || !legal(g, n) || !map().adjacentSites(n).contains(id)) continue;
                int hyd = 0, ds = 0;
                for (String s : map().adjacentSites(n)) {
                    Site t = g.sites.get(s);
                    if (t == null || !t.factory || taken.contains(s) || Operations.isLuna(s)) continue;
                    hyd += map().node(s).water;
                    ds++;
                }
                out.add(new Target(n, hyd, ds));
            }
        }
        return out;
    }

    private static boolean legal(GameState g, String node) {
        GameMap.Node n = map().node(node);
        if (n == null || n.isSite() || n.land > 0 || n.haz != null || "radhaz".equals(n.t) || "decorative".equals(n.t) || BernalStack.isHomeOrbit(node)) return false;
        for (Player q : g.players) for (String k : BernalStack.KEYS) {
            Stack t = q.stacks.get(k);
            if (t != null && BernalStack.isAnchored(t) && node.equals(t.node)) return false;
        }
        return true;
    }

    /** The free Home Orbits (no Anchored Bernal there). */
    static List<String> freeHomeOrbits(GameState g) {
        List<String> out = new ArrayList<>();
        for (Rules.HomeOrbit h : GameData.get().rules.homeOrbits) if (legalHome(g, h.node())) out.add(h.node());
        return out;
    }

    private static boolean legalHome(GameState g, String node) {
        for (Player q : g.players) for (String k : BernalStack.KEYS) {
            Stack t = q.stacks.get(k);
            if (t != null && BernalStack.isAnchored(t) && node.equals(t.node)) return false;
        }
        return true;
    }

    private static boolean supportDeck(String id) {
        String d = GameData.get().cards.deckOf(id);
        return "generator".equals(d) || "reactor".equals(d) || "radiator".equals(d);
    }

    private static boolean operational(List<CardInst> cards, String zone, boolean pushed, boolean anchoring) {
        int bi = BernalStack.indexOfCard(cards);
        if (bi < 0) return false;
        Cards.Analysis an = Cards.analyze(cards, zone, pushed, anchoring);
        return Cards.operational(an, bi);
    }

    /** The smallest set of Hand supports (indices) that, with {@code base}, makes the Bernal Operational at home and at {@code zone}; null if none. */
    private static List<Integer> supportSet(Player p, List<CardInst> base, Set<Integer> exclude, String homeZone, String zone, boolean pushed, boolean noRadiators) {
        if (operational(base, homeZone, pushed, true) && operational(base, zone, pushed, true)) return List.of();
        List<Integer> cand = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (exclude.contains(i) || Contracts.isContract(id) || !supportDeck(id)) continue;
            if (noRadiators && "radiator".equals(GameData.get().cards.deckOf(id))) continue;
            cand.add(i);
        }
        List<Integer> best = null;
        int bestMass = Integer.MAX_VALUE;
        int n = cand.size();
        for (int mask = 1; mask < (1 << Math.min(n, 8)); mask++) {
            if (Integer.bitCount(mask) > 3) continue;
            List<Integer> pick = new ArrayList<>();
            List<CardInst> cards = new ArrayList<>(base);
            int mass = 0;
            for (int b = 0; b < Math.min(n, 8); b++) if ((mask & (1 << b)) != 0) {
                int hi = cand.get(b);
                pick.add(hi);
                CardInst c = CardInst.patent(p.hand.get(hi), "w", -1 - hi);
                cards.add(c);
                mass += Cards.stats(c).massOr0();
            }
            if (mass >= bestMass) continue;
            if (operational(cards, homeZone, pushed, true) && operational(cards, zone, pushed, true)) { best = pick; bestMass = mass; }
        }
        return best;
    }

    private void start(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        Player p = g.players.get(pi);
        if (g.move != null || g.pending != null || g.turn.op != null) return;
        if (yearsLeft(g) < params.homeLab.minYearsLeft) return;
        String hk = BernalStack.homeKey(p);
        if (hk == null) return;
        Stack hs = p.stacks.get(hk);
        int bi = BernalStack.indexOfCard(hs.cards);
        if (bi < 0 || Promotion.isPromoted(hs.cards.get(bi))) return;
        if (StateOps.hasMoved(g, hk)) return;
        // What flies with it: everything but the Crew (2B6d: the Crew goes to LEO with the Bank); other cards only up to maxExtraMass.
        List<CardInst> base = new ArrayList<>();
        int extra = 0;
        for (CardInst c : hs.cards) {
            if (c.crew != null && c.crew.equals(p.crew)) continue;
            base.add(c);
            if (c == hs.cards.get(bi) || Colonists.isColonist(c) || c.crew != null) continue;
            extra += Cards.stats(c).massOr0();
        }
        if (extra > params.homeLab.maxExtraMass) return;
        CardDb.Dome dome = Cards.stats(hs.cards.get(bi)).dome;
        List<Target> ts = targets(g, pi, dome);
        if (ts.isEmpty()) return;
        boolean pushed = StateOps.hasPowersat(g, p);
        String homeZone = map().zoneOf(hs.node);
        int years = yearsLeft(g);
        BotParams.HomeLab hl = params.homeLab;
        String cardName = Cards.stats(hs.cards.get(bi)).name;
        boolean perDirtside = cardName != null && (cardName.contains("Climate") || cardName.contains("Tourism"));

        double bestNet = Double.NEGATIVE_INFINITY;
        Target bestT = null;
        List<Integer> bestOut = null, bestSpare = null;
        boolean bestReturn = false;
        RoutePlan bestRoute = null;
        List<String> notes = new ArrayList<>();
        for (Target t : ts) {
            String zone = map().zoneOf(t.node());
            List<Integer> outSet = supportSet(p, base, Set.of(), homeZone, zone, pushed, false);
            if (outSet == null) { notes.add(t.node() + ": no supports"); continue; }
            // The spare set for the way back: Operational again on the Dirtside and at home without the out set's chain and radiators.
            List<CardInst> afterAnchor = new ArrayList<>();
            for (CardInst c : base) if (BernalStack.isBernalCard(c) || Colonists.isColonist(c) || c.crew != null) afterAnchor.add(c);
            List<Integer> spare = supportSet(p, afterAnchor, new HashSet<>(outSet), homeZone, zone, pushed, true);
            List<Integer> cargo = new ArrayList<>(outSet);
            // The route: simulate the boost and the unanchoring, then ask the planner.
            RoutePlan rp = simulateRoute(g, routes, hk, cargo, t.node());
            if (rp == null) { notes.add(t.node() + ": no route"); continue; }
            int cost = boostCost(g, cargo);
            if (cost > p.aquas - params.economy.reserveAquas) { notes.add(t.node() + ": boost " + cost + " Aquas"); continue; }
            double trip = rp.turns * hl.turnCost + cost * hl.aquaValue + (rp.worstBelt > 0 ? hl.beltCost : 0);
            double stay = t.hydration() + (perDirtside ? 2.0 * t.dirtsides() : 0) + hl.stayBias - (6 + hl.homeYearValue * Math.max(0, years - rp.turns));
            double ret = Double.NEGATIVE_INFINITY;
            if (spare != null) {
                int spareCost = boostCost(g, concat(outSet, spare)) - cost;
                ret = -(rp.turns + 1) * hl.turnCost - spareCost * hl.aquaValue - (rp.worstBelt > 0 ? hl.beltCost : 0);
                if (boostCost(g, concat(outSet, spare)) > p.aquas - params.economy.reserveAquas) ret = Double.NEGATIVE_INFINITY;
            }
            boolean back = ret > stay;
            double net = hl.promoValue + hl.colonistValue + Math.max(stay, ret) - trip;
            notes.add(String.format(java.util.Locale.ROOT, "%s: hyd %d, %d turns, boost %d, stay %.1f, return %.1f, net %.1f", t.node(), t.hydration(), rp.turns, cost, stay, ret, net));
            if (net > bestNet) {
                bestNet = net; bestT = t; bestOut = outSet; bestSpare = back ? spare : List.of(); bestReturn = back; bestRoute = rp;
            }
        }
        if (bestT == null || bestNet < hl.minGain) {
            if (!notes.isEmpty() && g.sim == null && g.year % 4 == 0) note(g, "no start (" + String.join("; ", notes) + ")");
            return;
        }
        List<Integer> cargo = concat(bestOut, bestSpare);
        note(g, "start: " + cardName + " to " + map().name(bestT.node()) + " (" + bestRoute.turns + " Turns, " + (bestReturn ? "then home" : "stays as a Dirtside Bernal") + "; " + String.join("; ", notes) + ")");
        if (!cargo.isEmpty()) {
            List<Map<String, Object>> items = new ArrayList<>();
            for (int hi : cargo) items.add(Map.of("handIdx", hi));
            if (!ops.exec(Cmd.of("ops.boost", items, null, true).labeled("home-lab: the Bernal's supports to the Home Bernal"))) {
                note(ops.state(), "the boost was refused: " + ops.lastRefusal());
                return;
            }
        }
        g = ops.state();
        p = g.players.get(pi);
        int tanks = BernalStack.maxDirtTanks(p, hk);
        if (!ops.exec(Cmd.of("actions.unanchor", hk, tanks).labeled("home-lab: unanchor the Home Bernal with " + tanks + " dirt tanks"))) {
            note(ops.state(), "the unanchoring was refused: " + ops.lastRefusal());
            phase = Phase.DONE;
            return;
        }
        key = hk;
        target = bestT.node();
        wantReturn = bestReturn;
        phase = Phase.OUT;
        stuck = 0;
        lastNode = null;
        out(ops, routes);
    }

    private static List<Integer> concat(List<Integer> a, List<Integer> b) {
        List<Integer> out = new ArrayList<>(a);
        for (int x : b) if (!out.contains(x)) out.add(x);
        return out;
    }

    private static int boostCost(GameState g, List<Integer> hand) {
        if (hand.isEmpty()) return 0;
        List<Operations.BoostItem> items = new ArrayList<>();
        for (int hi : hand) items.add(new Operations.BoostItem(hi, null));
        try {
            GameState c = Sim.asCurrent(g, g.current);
            return Operations.boostQuote(c, items, true, null);
        } catch (RuntimeException e) {
            return Integer.MAX_VALUE / 4;
        }
    }

    /** The route the Bernal would fly from its Home Orbit to {@code node} after the boost of {@code cargo} and the unanchoring. */
    private RoutePlan simulateRoute(GameState real, RoutePlanner routes, String hk, List<Integer> cargo, String node) {
        Simulator sim = new Simulator(real, pi, params);
        if (!cargo.isEmpty()) {
            List<Map<String, Object>> items = new ArrayList<>();
            for (int hi : cargo) items.add(Map.of("handIdx", hi));
            if (!sim.exec(Cmd.of("ops.boost", items, null, true))) return null;
        }
        Player sp = sim.state().players.get(pi);
        if (!sim.exec(Cmd.of("actions.unanchor", hk, BernalStack.maxDirtTanks(sp, hk)))) return null;
        return route(sim.state(), routes, hk, List.of(node), null);
    }

    /** The best route of stack {@code key} to one of {@code nodes} within maxTripTurns (fewest Turns, belts priced); its engine uid in {@code eng[0]}. */
    private RoutePlan route(GameState g, RoutePlanner routes, String k, List<String> nodes, Integer[] eng) {
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(k);
        if (s == null) return null;
        GameState c = Sim.asCurrent(g, pi);
        int dry = Math.max(1, StateOps.cargoMass(p, k));
        int fuel = s.fuel == null ? 0 : FuelTrack.fuelSteps(s.fuel);
        RoutePlan best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (Engines.Handle h : Engines.of(c, k)) {
            Routes rt = routes.routes(new RoutePlanner.Query(s.node, List.of(h.spec()), dry, fuel, g.cyclePos));
            if (rt == null) continue;
            for (String n : nodes) {
                for (RoutePlan r : rt.all(n)) {
                    if (r.turns > params.homeLab.maxTripTurns) continue;
                    double score = r.turns + r.hazards * 0.5 + (r.worstBelt > 0 ? 2 + r.worstBelt : 0);
                    if (score < bestScore) { bestScore = score; best = r; if (eng != null) eng[0] = h.uid(); }
                }
            }
        }
        return best;
    }

    /* ------------------------------------------------------------------ the flights */

    /** Fly one leg toward {@code nodes} (the first reachable of them); true when the stack stands on one of them. */
    private boolean flyToward(GameOps ops, RoutePlanner routes, List<String> nodes) {
        GameState g = ops.state();
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null) return false;
        if (nodes.contains(s.node)) return true;
        if (StateOps.hasMoved(g, key)) return false;
        Integer[] eng = new Integer[1];
        RoutePlan rp = route(g, routes, key, nodes, eng);
        if (rp == null || rp.movingLegs().isEmpty()) { note(g, "no route from " + s.node + " to " + nodes); return false; }
        RoutePlan.Leg leg = rp.movingLegs().get(0);
        Flight.Outcome o = Flight.fly(ops, log, key, leg, eng[0]);
        GameState now = ops.state();
        Stack ns = now.players.get(pi).stacks.get(key);
        note(now, "flight " + o + " " + leg.from() + " -> " + (ns == null ? "lost" : ns.node) + " (route " + rp.turns + " Turns to " + rp.end + ")");
        if (o == Flight.Outcome.LOST || ns == null) { phase = Phase.DONE; return false; }
        if (o == Flight.Outcome.FLOWN && rp.end.equals(ns.node)) target = ns.node;
        return nodes.contains(ns.node);
    }

    private void progress(GameState g) {
        Stack s = g.players.get(pi).stacks.get(key);
        String node = s == null ? null : s.node;
        if (node != null && !node.equals(lastNode)) { stuck = 0; lastNode = node; }
        else if (++stuck >= params.homeLab.maxStuckTurns) {
            note(g, "no progress for " + stuck + " Turns at " + node + " - the trip is given back to the goals");
            phase = Phase.DONE;
        }
    }

    private boolean anchorHere(GameOps ops, String why) {
        GameState g = ops.state();
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null) return false;
        BernalStack.AnchorOpt o = BernalStack.anchorOpt(g, p, key, false);
        if (!o.ok) { note(g, "cannot anchor at " + s.node + ": " + o.reason); return false; }
        boolean free = Colonists.freeUnused(g, p, s.node, "industrialist") != null;
        if (!free && g.turn.op != null) return false;
        boolean push = StateOps.hasPowersat(g, p);
        return ops.exec(Cmd.of("ops.anchor", key, Map.of("push", push), free, false).labeled("home-lab: anchor the Bernal at " + o.place + " (" + why + ")"));
    }

    private void out(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        if (g.pending != null) return;
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null || BernalStack.indexOfCard(s.cards) < 0) { note(g, "the Bernal is gone"); phase = Phase.DONE; return; }
        if (BernalStack.isAnchored(s)) { phase = Phase.PROMOTE; promote(ops, routes); return; }
        // A target taken meanwhile (another Bernal anchored there, the Colony lost): the nearest other one.
        int bi = BernalStack.indexOfCard(s.cards);
        List<String> goals = new ArrayList<>();
        for (Target t : targets(g, pi, Cards.stats(s.cards.get(bi)).dome)) goals.add(t.node());
        if (goals.isEmpty()) { note(g, "no anchorage left for the Bernal"); phase = Phase.DONE; return; }
        if (target != null && goals.remove(target)) goals.add(0, target);
        boolean there = flyToward(ops, routes, goals);
        if (phase == Phase.DONE) return;
        if (there && anchorHere(ops, "its Lab promotion")) {
            phase = Phase.PROMOTE;
            stuck = 0;
            promote(ops, routes);
            return;
        }
        progress(ops.state());
    }

    private void promote(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        if (g.pending != null) return;
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null || BernalStack.indexOfCard(s.cards) < 0) { phase = Phase.DONE; return; }
        int bi = BernalStack.indexOfCard(s.cards);
        if (!Promotion.isPromoted(s.cards.get(bi))) {
            List<Promotion.Opt> opts = Promotion.options(g);
            int pick = -1;
            for (int i = 0; i < opts.size(); i++) {
                Promotion.Opt o = opts.get(i);
                if (key.equals(o.key) && o.idx == bi && o.owner == null && o.block == null) { pick = i; break; }
            }
            if (pick < 0) { note(g, "no promotion option at " + s.node); progressOrEnd(g); return; }
            boolean free = Colonists.freeUnused(g, p, s.node, "prospector") != null;
            if (!free && g.turn.op != null) return;
            if (!ops.exec(Cmd.of("ops.promote", pick, null, free).labeled("home-lab: promote the Bernal into a Lab"))) { note(ops.state(), "the promotion was refused: " + ops.lastRefusal()); progressOrEnd(ops.state()); return; }
            g = ops.state();
            p = g.players.get(pi);
            s = p.stacks.get(key);
        }
        // The decision, read again now: home when the spare supports fly it there and home is worth more.
        decideReturn(ops, routes);
    }

    private void progressOrEnd(GameState g) {
        if (++stuck >= params.homeLab.maxStuckTurns) { note(g, "the promotion did not come - the Bernal stays a Dirtside Bernal"); phase = Phase.DONE; }
    }

    private void decideReturn(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (!wantReturn || BernalStack.hasHome(p)) { note(g, "the Lab stays a Dirtside Bernal at " + map().name(s.node)); phase = Phase.DONE; return; }
        List<String> homes = freeHomeOrbits(g);
        if (homes.isEmpty()) { note(g, "no free Home Orbit - the Lab stays"); phase = Phase.DONE; return; }
        // The spare supports must make it Operational without the dome's anchoring: checked on a simulated unanchoring.
        Simulator sim = new Simulator(g, pi, params);
        Player sp = sim.state().players.get(pi);
        if (!sim.exec(Cmd.of("actions.unanchor", key, BernalStack.maxDirtTanks(sp, key)))) { note(g, "the return's unanchoring would be refused - the Lab stays"); phase = Phase.DONE; return; }
        RoutePlan rp = route(sim.state(), routes, key, homes, null);
        if (rp == null) { note(g, "no way home - the Lab stays a Dirtside Bernal"); phase = Phase.DONE; return; }
        if (StateOps.hasMoved(g, key)) return;
        int tanks = BernalStack.maxDirtTanks(p, key);
        if (!ops.exec(Cmd.of("actions.unanchor", key, tanks).labeled("home-lab: unanchor the Lab for the way home"))) { note(ops.state(), "the unanchoring was refused: " + ops.lastRefusal()); phase = Phase.DONE; return; }
        phase = Phase.BACK;
        stuck = 0;
        lastNode = null;
        target = rp.end;
        back(ops, routes);
    }

    private void back(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        if (g.pending != null) return;
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null || BernalStack.indexOfCard(s.cards) < 0) { note(g, "the Bernal is gone"); phase = Phase.DONE; return; }
        if (BernalStack.isAnchored(s)) { phase = Phase.DONE; return; }
        List<String> homes = freeHomeOrbits(g);
        if (homes.isEmpty()) { note(g, "no free Home Orbit"); phase = Phase.DONE; return; }
        if (target != null && homes.remove(target)) homes.add(0, target);
        boolean there = flyToward(ops, routes, homes);
        if (phase == Phase.DONE) return;
        if (there && anchorHere(ops, "home again")) { note(ops.state(), "the promoted Home Bernal is anchored at " + map().name(ops.state().players.get(pi).stacks.get(key).node)); phase = Phase.DONE; return; }
        progress(ops.state());
    }
}
