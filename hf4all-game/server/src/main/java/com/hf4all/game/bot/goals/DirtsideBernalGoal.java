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
 * its figure scores, 2D2), {@code aboard} (the Bernal card and the supports that make it Operational loaded into the Rocket, 2B1b),
 * {@code atAnchorage} (unloaded into a free Bernal Figure on the anchorage, ready to anchor), {@code anchored} (its dome, the
 * Dirtsides' hydration and the Representation delegate). The research, the supports, the construction's Aquas and the flight are
 * priced by the leaves and the transport.
 * <p>
 * <b>Cargo only</b> (the user's rule of 2026-11-08): the second Bernal never flies itself. The Rocket carries it, on its engines of
 * at most {@link #CARRIER_FUEL} fuel per Burn (never the Bernal's own triangle). Without such an engine, or without a route on it,
 * the goal asks {@code good-rocket[fuel=2]} for one and the Bernal waits at the Home Bernal.
 * Importance: {@code dirtside.priority x (hydration of the Factories that would become Dirtsides) / 10}, falling to 0 over
 * {@code dirtside.fadeYears} down to {@code minYearsLeft}.
 */
public final class DirtsideBernalGoal implements Goal {

    public static final String ID = "dirtside-bernal";

    /** The fuel per Burn the Rocket carrying the second Bernal flies on at most (the user's rule of 2026-11-08). */
    public static final double CARRIER_FUEL = 2;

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
        if (BernalKit.bernalStack(p) != null || aboard(p)) return true;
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
    public static final List<String> STAGES = List.of("card", "built", "aboard", "atAnchorage", "anchored");

    /** The coarse distance: {@code vp(stageValue)} summed over {@link #stagesLeft}. */
    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (String stage : stagesLeft(g, me)) d += cur.vp(params.dirtside.stage(stage));
        return d;
    }

    /** Is a Bernal card aboard the Rocket (the second Bernal as its Cargo, 2B1b)? */
    static boolean aboard(Player p) { return p.stacks.rocket != null && BernalStack.holdsCard(p.stacks.rocket); }

    /** The stages not yet done ({@link #STAGES}). */
    public List<String> stagesLeft(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        if (s == null) {
            if (aboard(p)) return STAGES.subList(3, 5);
            return BernalKit.handIndex(p, "bernal") >= 0 ? STAGES.subList(1, 5) : STAGES;
        }
        String key = BernalKit.keyOf(p, s);
        for (Anchorage a : anchorages(g, me)) if (a.node().equals(s.node) && BernalStack.anchorOpt(g, p, key, false).ok) return List.of("anchored");
        return STAGES.subList(2, 5);
    }

    @Override public String status(GameState g, int me) {
        List<Anchorage> as = anchorages(g, me);
        return as.isEmpty() ? null : String.format(java.util.Locale.ROOT, "anchorage %s (hydration %d) (distance %.2f, left %s)", as.get(0).node(), as.get(0).hydration(), distance(g, me), stagesLeft(g, me));
    }

    /**
     * The Rocket carrying {@code extra} besides its own cards (none: the Rocket as it stands, wherever it is), flying on its engines of at
     * most {@link #CARRIER_FUEL} fuel per Burn and net thrust 1 or more, never on a Bernal card's triangle; null without such an engine.
     */
    RocketKit.Ship carrier(GameState g, int me, List<CardInst> extra) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null) return null;
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        List<Integer> ex = new ArrayList<>();
        for (CardInst c : extra) ex.add(c.uid);
        Object mk = List.of("dirtsideCarrier", me, com.hf4all.game.util.Json.write(r), ex, g.cyclePos);
        if (memo != null && memo.containsKey(mk)) return (RocketKit.Ship) memo.get(mk);
        List<CardInst> cards = new ArrayList<>(r.cards);
        cards.addAll(extra);
        List<RocketKit.EngineInfo> ok = new ArrayList<>();
        for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, cards, r.node)) {
            int i = e.engine().idx();
            if (e.fuelPerBurn() > CARRIER_FUEL + 1e-9 || e.net() < 1 || (i >= 0 && i < cards.size() && BernalStack.isBernalCard(cards.get(i)))) continue;
            ok.add(e);
        }
        RocketKit.Ship at = ok.isEmpty() ? null : RocketKit.shipAt(r.node, ok, r.fuel);
        RocketKit.Ship ship = at == null ? null
                : new RocketKit.Ship("rocket", r.node, at.engine(), at.dry(), at.fuelSteps(), at.wetStep(), RocketKit.sellsFuel(p, r.node), at.engines());
        if (memo != null) memo.put(mk, ship);
        return ship;
    }

    /** The route of the carrier {@code ship} with {@code cargo} aboard to the richest anchorage it reaches (tanks loaded at the Bank), or null. */
    RoutePlan carry(GameState g, int me, RocketKit.Ship ship, List<CardInst> cargo) {
        if (ship == null) return null;
        if (ctx != null) for (Anchorage a : anchorages(g, me)) { // the flight in progress continues on its route
            RoutePlan m = ctx.remembered("rocket", ship.node(), ship.fuelSteps(), g.cyclePos, a.node());
            if (m != null) return m;
        }
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), 2 * params.homeBernal.maxFuelTanks) : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        if (rt == null) return null;
        for (Anchorage a : anchorages(g, me)) {
            RoutePlan r = rt.best(a.node(), com.hf4all.game.bot.BeltRisk.riskAware(cargo, params));
            if (r != null) return r;
        }
        return null;
    }

    /** Is the Bernal card among {@code cards} Operational on {@code node} (its zone; the fountains after their first use)? */
    static boolean operationalAt(List<CardInst> cards, String node) {
        Stack t = Stack.at(node);
        t.cards.addAll(cards);
        return HomeBernalGoal.bernalSupported(t);
    }

    /** Is the second Bernal's stack Operational on some anchorage (the supports it needs are aboard)? */
    private boolean operationalOnAnAnchorage(GameState g, int me, List<CardInst> cards) {
        for (Anchorage a : anchorages(g, me)) if (operationalAt(cards, a.node())) return true;
        return false;
    }

    /**
     * The uids of the Rocket's cards to unload on {@code node}: the Bernal card and the fewest supports that make it Operational there,
     * the Rocket kit's own cards last; null when no set of up to 3 supports does.
     */
    List<Integer> unload(GameState g, int me, Stack r, String node) {
        CardDb db = GameData.get().cards;
        int bi = BernalStack.indexOfCard(r.cards);
        if (bi < 0 || r.cards.get(bi).uid == null) return null;
        java.util.Set<String> kit = new java.util.HashSet<>();
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof GoodRocketGoal rg) kit.addAll(rg.kitIds(g, me));
        List<CardInst> sup = new ArrayList<>();
        for (CardInst c : r.cards) {
            String d = db.deckOf(c.id);
            if (c.crew == null && c.uid != null && !BernalStack.isBernalCard(c) && ("generator".equals(d) || "reactor".equals(d) || "radiator".equals(d))) sup.add(c);
        }
        CardInst bern = r.cards.get(bi);
        List<CardInst> best = null;
        int bestKit = Integer.MAX_VALUE;
        for (int n = 0; n <= Math.min(3, sup.size()) && best == null; n++) {
            for (List<CardInst> set : subsets(sup, n)) {
                List<CardInst> with = new ArrayList<>(set);
                with.add(0, bern);
                if (!operationalAt(with, node)) continue;
                int k = 0;
                for (CardInst c : set) if (kit.contains(c.id)) k++;
                if (k < bestKit) { best = with; bestKit = k; }
            }
        }
        if (best == null) return null;
        List<Integer> out = new ArrayList<>();
        for (CardInst c : best) out.add(c.uid);
        return out;
    }

    private static List<List<CardInst>> subsets(List<CardInst> from, int n) {
        List<List<CardInst>> out = new ArrayList<>();
        if (n == 0) { out.add(List.of()); return out; }
        for (int i = 0; i < from.size(); i++)
            for (List<CardInst> rest : subsets(from.subList(i + 1, from.size()), n - 1)) {
                List<CardInst> l = new ArrayList<>();
                l.add(from.get(i));
                l.addAll(rest);
                out.add(l);
            }
        return out;
    }

    /* ---------------------------------------------------------------- the asks to the leaves and the proposals */

    @Override public java.util.Set<String> boostsTo() {
        return java.util.Set.of(BoostLeaf.NAME, TransportGoal.NAME, AcquireCardLeaf.NAME, AnchorLeaf.NAME, TransferLeaf.NAME, BuildBernalLeaf.NAME, GlitchRepairGoal.ID, GoodRocketGoal.NAME);
    }

    /**
     * The asks. The second Bernal's stack: its anchoring at an anchorage it stands on; the supports and an Industrialist from the Home
     * Bernal into it, and a Hand support boosted to the Home Bernal and moved into it, while it is not Operational on any anchorage;
     * once it is, its cards loaded into the Rocket standing with it (the Rocket's flight to it when away) when the carrier
     * ({@link #carrier}) has a route to an anchorage, else {@code good-rocket[fuel=2]}. The Bernal aboard the Rocket: unloaded into a
     * free Bernal Figure on an anchorage the Rocket stands on, else the Rocket's transport toward the richest anchorage it reaches on the
     * carrier's engines. With a Bernal card its construction at the Home Bernal, else the research of one. The goal proposes nothing itself.
     */
    private List<Boost> asks(GameState g, int me) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        Stack r = p.stacks.rocket;
        String home = BernalStack.homeKey(p);
        CardDb db = GameData.get().cards;
        GameMap map = GameData.get().map;
        if (s == null && aboard(p)) {
            List<String> free = BernalStack.freeFigures(p);
            for (Anchorage a : anchorages(g, me)) if (a.node().equals(r.node)) {
                List<Integer> uids = unload(g, me, r, a.node());
                if (uids != null && !free.isEmpty()) out.add(Asks.transfer(this, params, "rocket", free.get(0), uids, "unload the second Bernal at " + map.name(a.node())));
                return out;
            }
            if (!StateOps.hasMoved(g, "rocket")) {
                RocketKit.Ship ship = carrier(g, me, List.of());
                RoutePlan rp = carry(g, me, ship, r.cards);
                if (rp != null) {
                    int tanks = ship.atBank() && rp.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), rp.fuelSpent) : 0;
                    out.add(Asks.transport(this, params, TransportGoal.args("bernal", "rocket", rp.end, null), TransportGoal.Plan.flight(FlightLeaf.Plan.of(rp, tanks, null)),
                            "fly the second Bernal in the Rocket toward " + map.name(rp.end)));
                } else out.add(thrifty());
            }
            return out;
        }
        if (s != null) {
            String key = BernalKit.keyOf(p, s);
            for (Anchorage a : anchorages(g, me)) if (a.node().equals(s.node)) out.add(Asks.anchor(this, params, key, s.node, "anchor the second Bernal at " + map.name(s.node)));
            boolean supports = !operationalOnAnAnchorage(g, me, s.cards);
            Stack hs = home == null ? null : p.stacks.get(home);
            if (hs != null && hs.node.equals(s.node)) out.addAll(fromHome(g, me, hs, home, key, supports));
            if (supports) {
                if (hs != null && hs.node.equals(s.node)) for (String id : p.hand) {
                    if (Contracts.isContract(id)) continue;
                    String d = db.deckOf(id);
                    if (("generator".equals(d) && BernalKit.goodGenerator(g, p, id)) || "reactor".equals(d) || "radiator".equals(d)) {
                        out.add(Asks.boost(this, params, List.of(id), "home", key, 0, "boost a " + d + " into the second Bernal"));
                        break;
                    }
                }
            } else if (r != null && r.node.equals(s.node)) {
                RocketKit.Ship ship = carrier(g, me, s.cards);
                List<CardInst> all = new ArrayList<>(r.cards);
                all.addAll(s.cards);
                if (carry(g, me, ship, all) != null) {
                    List<Integer> uids = new ArrayList<>();
                    for (CardInst c : s.cards) if (c.uid != null) uids.add(c.uid);
                    out.add(Asks.transfer(this, params, key, "rocket", uids, "load the second Bernal into the Rocket"));
                } else out.add(thrifty());
            } else if (r != null && !StateOps.hasMoved(g, "rocket")) {
                out.add(Asks.transport(this, params, TransportGoal.args("bernal-pickup", "rocket", s.node, null), TransportGoal.Plan.flight(null),
                        "the Rocket to the second Bernal at " + map.name(s.node)));
            } else if (r == null) out.add(thrifty());
            return out;
        }
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi >= 0) out.add(Asks.to(this, params, BuildBernalLeaf.NAME, Map.of("card", p.hand.get(bi)), "construct the second Bernal at the Home Bernal"));
        else if (AcquireCardLeaf.available(g, me, "bernal")) out.add(Asks.research(this, params, "bernal", false, "research a second Bernal"));
        return out;
    }

    /** The ask for a Rocket engine of at most {@link #CARRIER_FUEL} fuel per Burn to carry the second Bernal. */
    private Boost thrifty() {
        return Asks.to(this, params, GoodRocketGoal.NAME, Map.of("fuel", String.valueOf((int) CARRIER_FUEL)), "a Rocket engine of at most 2 fuel per Burn to carry the second Bernal");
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
