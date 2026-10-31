package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A second Bernal anchored next to our Factories (WNIOSKI 9, 2A5a): the Factories Adjacent to its Space become its Dirtsides and
 * their hydration scores. Active with a Home Bernal anchored, a Factory of ours, a free Bernal figure, a Bernal to be had (one in
 * the Hand or the deck not empty) and at least {@code dirtside.minYearsLeft} years left. The distance sums the stages ahead:
 * <ol>
 *   <li>the research of a second Bernal: {@code turns(1) + aquas(assumedCost)}, then its missing supports as for the Home Bernal;</li>
 *   <li>the construction at the Home Bernal ({@code actions.buildBernal}, a free action): {@code turns(1) + aquas(max(0, 10 +
 *       supports boosted to the Home Bernal (double cost) - aquas))};</li>
 *   <li>the flight to the anchorage - the best Space next to a Factory that is no Dirtside yet (Luna's are never, 2A5a), priced by
 *       route from where the stack stands through the route cache; {@link HomeBernalGoal#FLIGHT_TURNS} Turns before the stack
 *       exists;</li>
 *   <li>the anchoring: {@code turns(1)}.</li>
 * </ol>
 * Plus {@code vp(what the second Bernal still has to score)}: its figure (1 token VP, 2D2) until it is built, then its dome (2), the
 * hydration of its Dirtsides (2B5) and the delegate its anchoring places (Representation, 1): building and anchoring lower the
 * distance (the construction scored 0.000 before, 7 P2 Y64).
 * Importance: {@code dirtside.priority x (hydration of the Factories that would become Dirtsides) / 10}, falling to 0 over
 * {@code dirtside.fadeYears} down to {@code minYearsLeft}.
 */
public final class DirtsideBernalGoal implements Goal {

    public static final String ID = "dirtside-bernal";

    /** An anchorage: the Space, the hydration of the Factories that would become its Dirtsides. */
    public record Anchorage(String node, int hydration) {}

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public DirtsideBernalGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 1 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    @Override public boolean active(GameState g, int me) {
        Player p = g.players.get(me);
        if (!StateOps.hasModule(g, "m2") || !BernalStack.hasHome(p) || yearsLeft(g) < params.dirtside.minYearsLeft) return false;
        if (anchorages(g, me).isEmpty()) return false;
        if (BernalKit.bernalStack(p) != null) return true;
        if (BernalStack.freeFigures(p).isEmpty()) return false;
        boolean card = BernalKit.handIndex(p, "bernal") >= 0 || (g.decks.get("bernal") != null && !g.decks.get("bernal").isEmpty() && Operations.limitBlock(p, "bernal") == null);
        return card;
    }

    @Override public double importance(GameState g, int me) {
        List<Anchorage> as = anchorages(g, me);
        int hyd = as.isEmpty() ? 0 : as.get(0).hydration();
        double f = (yearsLeft(g) - params.dirtside.minYearsLeft) / (double) Math.max(1, params.dirtside.fadeYears);
        return params.dirtside.priority * hyd / 10.0 * Math.max(0, Math.min(1, f));
    }

    /**
     * The Spaces next to our Factories where a Bernal may anchor (no Site, no lander burn, no Hazard, no Home Orbit, no Anchored
     * Bernal there), with the hydration of the Factories that would become Dirtsides; the richest first.
     */
    public List<Anchorage> anchorages(GameState g, int me) {
        GameMap map = GameData.get().map;
        List<String> ours = new ArrayList<>();
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s != null && s.factory && s.claim != null && s.claim == me) ours.add(id);
        }
        if (ours.isEmpty()) return List.of();
        List<String> taken = new ArrayList<>();
        for (BernalStack.Dirtside d : BernalStack.dirtsides(g)) taken.add(d.site());
        List<Anchorage> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String f : ours) for (String n : map.adj(f)) {
            if (!seen.add(n)) continue;
            GameMap.Node N = map.node(n);
            if (N == null || N.isSite() || N.land > 0 || N.haz != null || "radhaz".equals(N.t) || "decorative".equals(N.t) || BernalStack.isHomeOrbit(n)) continue;
            if (anchoredHere(g, n)) continue;
            int hyd = 0;
            for (String site : map.adjacentSites(n)) {
                Site st = g.sites.get(site);
                if (st == null || !st.factory || taken.contains(site) || Operations.isLuna(site)) continue;
                hyd += map.node(site).water;
            }
            boolean nextToOurs = map.adjacentSites(n).stream().anyMatch(x -> ours.contains(x) && !taken.contains(x) && !Operations.isLuna(x));
            if (nextToOurs) out.add(new Anchorage(n, hyd));
        }
        out.sort((a, b) -> Integer.compare(b.hydration(), a.hydration()));
        return out;
    }

    private static boolean anchoredHere(GameState g, String node) {
        for (Player q : g.players) for (String k : BernalStack.KEYS) {
            Stack t = q.stacks.get(k);
            if (BernalStack.isAnchored(t) && node.equals(t.node)) return true;
        }
        return false;
    }

    @Override public double distance(GameState g, int me) {
        Player pl = g.players.get(me);
        Stack bs = BernalKit.bernalStack(pl);
        return raw(g, me) + toScore(g, me) + (bs == null ? 0 : Glitches.penalty(g, me, cur, params, BernalKit.keyOf(pl, bs)));
    }

    /** The VP the second Bernal still has to score: its figure until built, then its dome, the Dirtsides' hydration, the delegate. */
    double toScore(GameState g, int me) {
        List<Anchorage> as = anchorages(g, me);
        int hyd = as.isEmpty() ? 0 : as.get(0).hydration();
        double vp = 2 + hyd + 1;
        if (BernalKit.bernalStack(g.players.get(me)) == null) vp += 1;
        return cur.vp(vp);
    }

    /** The distance without the Glitch penalty of the second Bernal's stack. */
    double raw(GameState g, int me) {
        double fly = cur.turns(HomeBernalGoal.FLIGHT_TURNS), anchor = cur.turns(1);
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        if (s != null) {
            String key = BernalKit.keyOf(p, s);
            for (Anchorage a : anchorages(g, me)) if (a.node().equals(s.node) && BernalStack.anchorOpt(g, p, key, false).ok) return anchor;
            Engines.Handle e = RocketKit.bestEngine(g, me, key, ctx);
            if (e == null || e.net() < params.bernal.minNetThrust) { // a support each: the generator first, then what it still lacks
                boolean gen = s.cards.stream().anyMatch(c -> c.crew == null && "generator".equals(GameData.get().cards.deckOf(c.id)));
                return (gen ? 1 : 2) * supportsShare(g, p) + fly + anchor;
            }
            RoutePlan r = route(g, me, key);
            return r == null ? WriteOff.cost(g, me, key, cur, params) + fly + anchor : cur.turns(r.turns) + anchor;
        }
        int bi = BernalKit.handIndex(p, "bernal");
        double research = 0;
        List<String> missing;
        if (bi >= 0) missing = HomeBernalGoal.missingChain(g, p, p.hand, bi);
        else {
            research = cur.turns(1) + cur.aquas(params.research.assumedCost);
            List<String> top = g.decks.get("bernal");
            List<String> hand = new ArrayList<>(p.hand);
            if (top != null && !top.isEmpty() && SimHooks.visible(g, top.get(0))) { hand.add(top.get(0)); missing = HomeBernalGoal.missingChain(g, p, hand, hand.size() - 1); }
            else missing = List.of("generator");
        }
        double supports = 0;
        for (int i = 0; i < missing.size(); i++) supports += cur.turns(1) + cur.aquas(params.research.assumedCost);
        int supportCost = 2 * HomeBernalGoal.SUPPORT_COST * missing.size();
        double build = cur.turns(1) + cur.aquas(Math.max(0, BernalStack.BUILD_COST + supportCost - p.aquas));
        return research + supports + build + fly + anchor;
    }

    private double supportsShare(GameState g, Player p) { return cur.turns(1) + cur.aquas(HomeBernalGoal.SUPPORT_COST * 2); }

    @Override public String status(GameState g, int me) {
        List<Anchorage> as = anchorages(g, me);
        return as.isEmpty() ? null : String.format(java.util.Locale.ROOT, "anchorage %s (hydration %d) (distance %.2f)", as.get(0).node(), as.get(0).hydration(), distance(g, me));
    }

    /** The route of the unanchored Bernal Stack {@code key} to the richest anchorage it reaches (fuel loaded at the Bank). */
    RoutePlan route(GameState g, int me, String key) {
        RocketKit.Ship ship = RocketKit.shipOf(g, me, key, ctx);
        if (ship == null) return null;
        if (ctx != null) for (Anchorage a : anchorages(g, me)) { // the flight in progress continues on its route
            RoutePlan m = ctx.remembered(key, ship.node(), ship.fuelSteps(), g.cyclePos, a.node());
            if (m != null) return m;
        }
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), 2 * params.bernal.maxFuelTanks) : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        if (rt == null) return null;
        for (Anchorage a : anchorages(g, me)) {
            RoutePlan r = rt.best(a.node(), com.hf4all.game.bot.BeltRisk.riskAware(g.players.get(me).stacks.get(key).cards, params));
            if (r != null) return r;
        }
        return null;
    }

    /* ---------------------------------------------------------------- proposals */

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        boolean opFree = g.turn.op == null;
        Stack s = BernalKit.bernalStack(p);
        String home = BernalStack.homeKey(p);
        CardDb db = GameData.get().cards;
        if (s != null) {
            String key = BernalKit.keyOf(p, s);
            for (Anchorage a : anchorages(g, me)) if (a.node().equals(s.node) && opFree && BernalStack.anchorOpt(g, p, key, false).ok)
                out.add(MacroAction.of("anchor the second Bernal at " + GameData.get().map.name(s.node), this, Cmd.of("ops.anchor", key, Map.of(), false, false)));
            Engines.Handle e = RocketKit.bestEngine(g, me, key, ctx);
            if (e == null || e.net() < params.bernal.minNetThrust) {
                // Supports at the Home Bernal into the new stack (never the Rocket kit's generator), else boost one there.
                Stack hs = home == null ? null : p.stacks.get(home);
                java.util.Set<String> kit = new java.util.HashSet<>();
                if (this.ctx != null) for (Goal goal : this.ctx.goals()) if (goal instanceof RocketGoal rg) kit.addAll(rg.kitIds(g, me));
                if (hs != null && hs.node.equals(s.node)) {
                    List<Integer> idxs = new ArrayList<>();
                    for (int i = 0; i < hs.cards.size(); i++) {
                        CardInst c = hs.cards.get(i);
                        if (c.crew != null || BernalStack.isBernalCard(c) || kit.contains(c.id)) continue;
                        String d = db.deckOf(c.id);
                        if ("generator".equals(d) || "reactor".equals(d) || "radiator".equals(d)) idxs.add(i);
                    }
                    if (!idxs.isEmpty()) out.add(MacroAction.of("supports from the Home Bernal into the second Bernal", this, Cmd.of("actions.transfer", home, key, idxs, 0, 0)));
                }
                // A support boosted to the Home Bernal and moved into the second Bernal in the same macro-action (the boost alone moves
                // no distance: it scored nothing, 7 P2 Y50-Y84).
                if (opFree && hs != null && hs.node.equals(s.node)) for (int i = 0; i < p.hand.size(); i++) {
                    String id = p.hand.get(i);
                    if (Contracts.isContract(id)) continue;
                    String d = db.deckOf(id);
                    if (("generator".equals(d) && BernalKit.goodGenerator(g, p, id)) || "reactor".equals(d) || "radiator".equals(d)) {
                        int hi = i;
                        out.add(new MacroAction("boost a " + d + " into the second Bernal", this, ops -> {
                            if (!ops.exec(Cmd.of("ops.boost", List.of(Map.of("handIdx", hi)), null, true).labeled("boost a " + d + " to the Home Bernal for the second Bernal"))) return false;
                            Stack h = ops.state().players.get(me).stacks.get(home);
                            int at = -1;
                            if (h != null) for (int k = h.cards.size() - 1; k >= 0; k--) if (id.equals(h.cards.get(k).id)) { at = k; break; }
                            if (at >= 0) ops.exec(Cmd.of("actions.transfer", home, key, List.of(at), 0, 0).labeled("the " + d + " into the second Bernal"));
                            return true;
                        }, null, null));
                        break;
                    }
                }
            } else if (!StateOps.hasMoved(g, key)) {
                RoutePlan r = route(g, me, key);
                if (r != null) out.add(new MacroAction("fly the second Bernal toward " + GameData.get().map.name(r.end), this, ops -> {
                    RocketKit.Ship ship = RocketKit.shipOf(ops.state(), me, key, this.ctx);
                    RoutePlan plan = route(ops.state(), me, key);
                    if (ship == null || plan == null || plan.movingLegs().isEmpty()) return false;
                    boolean did = false;
                    if (ship.atBank()) {
                        int need = plan.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), plan.fuelSpent) : 0;
                        if (need > 0) {
                            if (ops.state().players.get(me).aquas - params.economy.reserveAquas < need || !RocketKit.loadFuel(ops, key, need)) return false;
                            did = true;
                        }
                    }
                    Flight.Outcome o = RocketKit.flyTo(ops, this.ctx, key, plan, ship.engine());
                    return did || o != Flight.Outcome.NOT_STARTED;
                }, RocketKit.legValidity(key, s.node, null), null));
            }
            return out;
        }
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi >= 0 && p.aquas >= BernalStack.BUILD_COST && !BernalStack.freeFigures(p).isEmpty())
            out.add(MacroAction.of("construct the second Bernal at the Home Bernal", this, Cmd.of("actions.buildBernal", bi, BernalStack.freeFigures(p).get(0))));
        if (bi < 0 && opFree && g.decks.get("bernal") != null && !g.decks.get("bernal").isEmpty() && Operations.bidBlock(g, me, "bernal") == null)
            out.add(MacroAction.of("research a second Bernal", this, Cmd.of("ops.startAuction", "bernal").withEvidence(com.hf4all.game.bot.GoalPlanner.EV_RESEARCH, true)));
        return out;
    }

    /** A Bernal card is worth keeping for this goal while it is pursued. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !active(g, me)) return 0;
        return "bernal".equals(GameData.get().cards.deckOf(cardId)) ? 50 : 0;
    }

    /** Glitch dependency of the second Bernal's stack ({@link Glitches#boost}). */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) {
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        return s == null ? List.of() : Glitches.boost(g, me, this, () -> importance(g, me), params, BernalKit.keyOf(p, s));
    }
}
