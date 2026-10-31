package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AnchorLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.BuildBernalLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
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
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A second Bernal anchored next to our Factories (WNIOSKI 9, 2A5a): the Factories Adjacent to its Space become its Dirtsides and
 * their hydration scores. Active with a Home Bernal anchored, a Factory of ours, a free Bernal figure, a Bernal to be had (one in
 * the Hand or the deck not empty) and at least {@code dirtside.minYearsLeft} years left.
 * <p>
 * <b>The distance</b> (BOT-KONCEPCJA-3, section 2) is coarse: {@code vp(dirtside.stageValue[stage])} summed over the stages not
 * yet done ({@link #stagesLeft}) - {@code card} (a second Bernal card in the Hand), {@code built} (constructed at the Home Bernal,
 * its figure scores, 2D2), {@code atAnchorage} (it stands on the anchorage, ready to anchor), {@code anchored} (its dome, the
 * Dirtsides' hydration and the Representation delegate). A stack that cannot reach any anchorage counts every stage (its
 * write-off). The research, the supports, the construction's Aquas and the flight are priced by the leaves and the transport.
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

    /** The coarse stages of the distance, in order ({@code dirtside.stageValue}). */
    public static final List<String> STAGES = List.of("card", "built", "atAnchorage", "anchored");

    /** The coarse distance: {@code vp(stageValue)} summed over {@link #stagesLeft}. */
    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (String stage : stagesLeft(g, me)) d += cur.vp(params.dirtside.stage(stage));
        return d;
    }

    /** The stages not yet done ({@link #STAGES}). */
    public List<String> stagesLeft(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        if (s == null) return BernalKit.handIndex(p, "bernal") >= 0 ? STAGES.subList(1, 4) : STAGES;
        String key = BernalKit.keyOf(p, s);
        for (Anchorage a : anchorages(g, me)) if (a.node().equals(s.node) && BernalStack.anchorOpt(g, p, key, false).ok) return List.of("anchored");
        Engines.Handle e = RocketKit.bestEngine(g, me, key, ctx);
        if (e != null && e.net() >= params.homeBernal.minNetThrust && route(g, me, key) == null) return STAGES; // no anchorage in reach: the write-off
        return STAGES.subList(2, 4);
    }

    @Override public String status(GameState g, int me) {
        List<Anchorage> as = anchorages(g, me);
        return as.isEmpty() ? null : String.format(java.util.Locale.ROOT, "anchorage %s (hydration %d) (distance %.2f, left %s)", as.get(0).node(), as.get(0).hydration(), distance(g, me), stagesLeft(g, me));
    }

    /** The route of the unanchored Bernal Stack {@code key} to the richest anchorage it reaches (fuel loaded at the Bank). */
    RoutePlan route(GameState g, int me, String key) {
        RocketKit.Ship ship = RocketKit.shipOf(g, me, key, ctx);
        if (ship == null) return null;
        if (ctx != null) for (Anchorage a : anchorages(g, me)) { // the flight in progress continues on its route
            RoutePlan m = ctx.remembered(key, ship.node(), ship.fuelSteps(), g.cyclePos, a.node());
            if (m != null) return m;
        }
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), 2 * params.homeBernal.maxFuelTanks) : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        if (rt == null) return null;
        for (Anchorage a : anchorages(g, me)) {
            RoutePlan r = rt.best(a.node(), com.hf4all.game.bot.BeltRisk.riskAware(g.players.get(me).stacks.get(key).cards, params));
            if (r != null) return r;
        }
        return null;
    }

    /* ---------------------------------------------------------------- the asks to the leaves and the proposals */

    @Override public java.util.Set<String> boostsTo() {
        return java.util.Set.of(BoostLeaf.NAME, TransportGoal.NAME, AcquireCardLeaf.NAME, AnchorLeaf.NAME, TransferLeaf.NAME, BuildBernalLeaf.NAME, GlitchRepairGoal.ID);
    }

    /**
     * The asks: its anchoring at an anchorage it stands on, the supports and an Industrialist from the Home Bernal into it; for
     * the second Bernal's stack without a usable engine a support boosted to the Home Bernal
     * and moved into it in the same macro-action (the boost alone moves no distance: it scored nothing, 7 P2 Y50-Y84); for a
     * stack that flies its transport toward the richest anchorage it reaches (the tanks loaded at the Bank first); with a Bernal card
     * its construction at the Home Bernal, else the research of one. The goal proposes nothing itself.
     */
    private List<Boost> asks(GameState g, int me) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        String home = BernalStack.homeKey(p);
        CardDb db = GameData.get().cards;
        if (s != null) {
            String key = BernalKit.keyOf(p, s);
            for (Anchorage a : anchorages(g, me)) if (a.node().equals(s.node)) out.add(Asks.anchor(this, params, key, s.node, "anchor the second Bernal at " + GameData.get().map.name(s.node)));
            Engines.Handle e = RocketKit.bestEngine(g, me, key, ctx);
            Stack hs = home == null ? null : p.stacks.get(home);
            if (hs != null && hs.node.equals(s.node)) out.addAll(fromHome(g, me, hs, home, key, e == null || e.net() < params.homeBernal.minNetThrust));
            if (e == null || e.net() < params.homeBernal.minNetThrust) {
                if (hs != null && hs.node.equals(s.node)) for (String id : p.hand) {
                    if (Contracts.isContract(id)) continue;
                    String d = db.deckOf(id);
                    if (("generator".equals(d) && BernalKit.goodGenerator(g, p, id)) || "reactor".equals(d) || "radiator".equals(d)) {
                        out.add(Asks.boost(this, params, List.of(id), "home", key, 0, "boost a " + d + " into the second Bernal"));
                        break;
                    }
                }
            } else if (!StateOps.hasMoved(g, key)) {
                RoutePlan r = route(g, me, key);
                RocketKit.Ship ship = RocketKit.shipOf(g, me, key, ctx);
                if (r != null && ship != null) {
                    int tanks = ship.atBank() && r.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), r.fuelSpent) : 0;
                    out.add(Asks.transport(this, params, TransportGoal.args("bernal", key, r.end, null), TransportGoal.Plan.flight(FlightLeaf.Plan.of(r, tanks, null)),
                            "fly the second Bernal toward " + GameData.get().map.name(r.end)));
                }
            }
            return out;
        }
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi >= 0) out.add(Asks.to(this, params, BuildBernalLeaf.NAME, Map.of("card", p.hand.get(bi)), "construct the second Bernal at the Home Bernal"));
        else if (AcquireCardLeaf.researchable(g, me, "bernal")) out.add(Asks.research(this, params, "bernal", false, "research a second Bernal"));
        return out;
    }

    /**
     * From the Home Bernal into the second Bernal standing with it: its supports while the stack has no usable engine (never the
     * Rocket kit's generator), and an Industrialist of ours (its free anchoring at the anchorage, spec section 5.2).
     */
    private List<Boost> fromHome(GameState g, int me, Stack hs, String home, String key, boolean supports) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        java.util.Set<String> kit = new java.util.HashSet<>();
        if (this.ctx != null) for (Goal goal : this.ctx.goals()) if (goal instanceof GoodRocketGoal rg) kit.addAll(rg.kitIds(g, me));
        List<Integer> uids = new ArrayList<>(), colonists = new ArrayList<>();
        for (CardInst c : hs.cards) {
            if (c.crew != null || BernalStack.isBernalCard(c) || kit.contains(c.id) || c.uid == null) continue;
            String d = db.deckOf(c.id);
            if (supports && ("generator".equals(d) || "reactor".equals(d) || "radiator".equals(d))) uids.add(c.uid);
            if (com.hf4all.game.engine.Colonists.isColonist(c) && "industrialist".equals(com.hf4all.game.engine.Cards.stats(c).profession)) colonists.add(c.uid);
        }
        if (!uids.isEmpty()) out.add(Asks.transfer(this, params, home, key, uids, "supports from the Home Bernal into the second Bernal"));
        if (!colonists.isEmpty()) out.add(Asks.transfer(this, params, home, key, colonists, "the Industrialist into the second Bernal"));
        return out;
    }


    /** A Bernal card is worth keeping for this goal while it is pursued. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !active(g, me)) return 0;
        return "bernal".equals(GameData.get().cards.deckOf(cardId)) ? 50 : 0;
    }

    /** Glitch dependency of the second Bernal's stack ({@link Glitches#boost}) and the asks ({@link #asks}). */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) {
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        List<Boost> out = new ArrayList<>(s == null ? List.of() : Glitches.boost(g, me, this, params, BernalKit.keyOf(p, s)));
        out.addAll(asks(g, me));
        return out;
    }
}
