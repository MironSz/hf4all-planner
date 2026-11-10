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
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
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
import java.util.Set;

/**
 * Claim tours (change 103, the user's rule of 2026-11-08): with a Prospector Colonist of ours in play (Module 2), the Rocket carries it to the
 * nearby unclaimed Sites its engine can land on and the Prospector prospects them as its free action (2C1b) - the Operation stays free for the
 * research, the boosts and the money. A sail (no Fuel) makes the tour free: the goal asks for one. It never comes before the Factory flights:
 * active only while the factory network does not need the Rocket (its kit still to research, or the kit waiting for its money) and the kit is
 * not aboard; importance = {@code claimTour.share} x {@code factoryNetwork.priority}.
 * <pre>
 *   distance   = vp(claimValue) x claims left - gain of the best stop + vp(sailValue) without a sail aboard (half with one in the Hand)
 *   gain       = max(0, min(claims left, expected Claims) x vp(claimValue) - stop price)
 *   claims left = claimTour.maxClaims - our Claims (Factories included)
 *   stop price = turns(1 + the route's Turns) + aquas(the tanks it loads) [+ turns(1): the Operation, without the Prospector aboard]
 *   expected Claims = the Size Roll chances (ProspectOdds.chance, with the modifiers) of the Sites one prospect takes there, summed
 * </pre>
 * Stops (2026-11-08, the user's rules): the Spaces the Rocket reaches within {@code claimTour.maxTurns} on half the Fuel aboard (the way back in
 * the rest; a sail burns none), in a zone where some engine still has net thrust above 0 with the Fuel left (never end a move where the Rocket
 * cannot burn away: a sail far from the Sun, a heavy stack); a Site only landed on (Size below the landing net thrust), and with a raygun aboard
 * also any Space Adjacent to Sites (I6a: from orbit, every Adjacent non-Atmospheric Site in one prospect). Targets: hydrated to the ISRU,
 * no Claim, not busted (Luna only as the 1st Player).
 * Boosts: the Prospector aboard and a better robonaut with the supports it needs (a raygun first, then the lower ISRU; {@code transfer} from
 * our stack where the Rocket stands, only while the Rocket keeps net thrust above 0 there with them), the research of a sail
 * ({@code acquire-card[deck=thruster, feature=sail]}) and its boost into the Rocket at the Bank, the flight to the best stop, the Claim there.
 */
public final class ClaimTourGoal implements Goal {

    public static final String ID = "claim-tour";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public ClaimTourGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }
    @Override public Set<String> boostsTo() { return Set.of(AcquireCardLeaf.NAME, BoostLeaf.NAME, TransferLeaf.NAME, FlightLeaf.NAME, ClaimLeaf.NAME); }

    /* ---------------------------------------------------------------- the Prospector and the sail */

    static boolean isProspector(CardInst c) { return c != null && "prospector".equals(Cards.stats(c).profession); }

    /** A card that flies with no Fuel: a sail, or a Prospector with a sail of its own (Calypso 2 Seed Sail). */
    public static boolean isSail(CardStats s) {
        return s != null && (Boolean.TRUE.equals(s.sail) || Boolean.TRUE.equals(s.magSail) || s.thrust != null && s.thrust.f == 0 && s.isSolar());
    }

    /** Our Prospector Colonists in play: their stacks and cards. */
    static List<Colonists.Held> prospectors(GameState g, int me) {
        List<Colonists.Held> out = new ArrayList<>();
        for (Colonists.Held h : Colonists.inPlay(g.players.get(me))) if (isProspector(h.card())) out.add(h);
        return out;
    }

    private static boolean prospectorAboard(GameState g, int me) {
        for (Colonists.Held h : prospectors(g, me)) if ("rocket".equals(h.key())) return true;
        return false;
    }

    private static boolean sailAboard(GameState g, int me) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null) return false;
        for (CardInst c : r.cards) if (isSail(Cards.stats(c))) return true;
        return false;
    }

    /** The Hand index of a sail thruster, or -1. */
    private static int sailInHand(GameState g, int me) {
        Player p = g.players.get(me);
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id) || !"thruster".equals(GameData.get().cards.deckOf(id))) continue;
            if (isSail(Cards.stats(CardInst.patent(id, "w", 0)))) return i;
        }
        return -1;
    }

    /** The best (lowest) ISRU reading of the Prospectors and robonauts aboard the Rocket; 99 with none. */
    private static int isruAboard(GameState g, int me) { return isruOf(g.players.get(me).stacks.rocket, false); }

    /** The best ISRU reading of the raygun platforms aboard the Rocket (I6a: prospects from orbit, every Adjacent Site); 99 with none. */
    private static int raygunAboard(GameState g, int me) { return isruOf(g.players.get(me).stacks.rocket, true); }

    private static int isruOf(Stack r, boolean raygunOnly) {
        int best = 99;
        if (r != null) for (CardInst c : r.cards) {
            CardStats s = Cards.stats(c);
            if (s.isru == null || raygunOnly && !raygun(s)) continue;
            if (isProspector(c) || isRobonaut(c)) best = Math.min(best, s.isru.r);
        }
        return best;
    }

    static boolean isRobonaut(CardInst c) { return c != null && "robonaut".equals(GameData.get().cards.deckOf(c.id)); }

    /** A raygun platform (the kind "raygun", alone or among others: "raygun+missile"). */
    static boolean raygun(CardStats s) { return s != null && s.isru != null && s.isru.k != null && s.isru.k.contains("raygun"); }

    /* ---------------------------------------------------------------- thrust in a zone */

    /**
     * The net thrust of engine {@code h} in {@code zone} with the Wet Mass chit at {@code wetStep} (H3: base + weight class + the zone's
     * solar modifier); {@link Integer#MIN_VALUE} for a solar engine in the Neptune zone (not Operational there without a push).
     */
    static int netIn(Engines.Handle h, String zone, int wetStep) {
        int solar = 0;
        if (h.spec().solarPowered()) {
            Integer sm = GameData.get().rules.zone(zone).solar();
            if (sm == null) return Integer.MIN_VALUE;
            solar = sm;
        }
        return h.spec().baseThrust() + FuelTrack.weightClass(wetStep).mod() + solar;
    }

    /** Some engine of the ship leaves {@code zone} again with the Wet Mass chit at {@code wetStep} (net thrust above 0). */
    static boolean movesIn(RocketKit.Ship ship, String zone, int wetStep) {
        for (Engines.Handle h : ship.engines()) if (netIn(h, zone, wetStep) > 0) return true;
        return false;
    }

    /** The Rocket with {@code added} aboard still has net thrust above 0 where it stands (one tank aboard, as {@link RocketKit#enginesOfExactly}). */
    static boolean fliesWith(GameState g, int me, List<CardInst> added) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null) return false;
        List<CardInst> cards = new ArrayList<>(r.cards);
        cards.addAll(added);
        for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, cards, r.node)) if (e.net() > 0) return true;
        return false;
    }

    /* ---------------------------------------------------------------- the robonaut and its supports */

    /** A robonaut of a stack of ours where the Rocket stands, with the supports from that stack it needs aboard the Rocket. */
    record Robonaut(String from, List<CardInst> cards, boolean raygun, int isru, int mass) {
        List<Integer> uids() { return cards.stream().map(c -> c.uid).toList(); }
    }

    private static final Set<String> SUPPORT_DECKS = Set.of("generator", "reactor", "radiator");
    private static final int MAX_SUPPORT_POOL = 8;

    /**
     * The best robonaut to bring aboard (a raygun first, then the lower ISRU, then the lighter), or null: only one better than the
     * prospecting cards aboard (a raygun where none is, or a lower ISRU), Operational on the Rocket with the fewest supports of its
     * stack, and the Rocket still with net thrust above 0 where it stands with it (and {@code alsoAboard}, a Prospector handed over too).
     */
    static Robonaut robonautToTake(GameState g, int me, List<CardInst> alsoAboard) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null) return null;
        int isruNow = isruOf(r, false);
        boolean rayNow = isruOf(r, true) < 99;
        String zone = GameData.get().map.zoneOf(r.node);
        Robonaut best = null;
        for (String key : StateOps.STACKS) {
            Stack s = p.stacks.get(key);
            if ("rocket".equals(key) || s == null || !r.node.equals(StateOps.stackNode(p, key))) continue;
            List<CardInst> pool = new ArrayList<>();
            for (CardInst c : s.cards) {
                String deck = c.uid == null ? null : GameData.get().cards.deckOf(c.id); // null for a card of no deck (a Crew, a Bernal): Set.of(...).contains(null) throws
                if (deck != null && SUPPORT_DECKS.contains(deck) && pool.size() < MAX_SUPPORT_POOL) pool.add(c);
            }
            for (CardInst c : s.cards) {
                CardStats st = Cards.stats(c);
                if (c.uid == null || !isRobonaut(c) || st.isru == null) continue;
                boolean ray = raygun(st);
                if (!(ray && !rayNow || st.isru.r < isruNow)) continue;
                List<CardInst> taken = withSupports(r.cards, c, pool, zone);
                if (taken == null) continue;
                List<CardInst> all = new ArrayList<>(alsoAboard);
                all.addAll(taken);
                if (!fliesWith(g, me, all)) continue;
                int mass = taken.stream().mapToInt(x -> Cards.stats(x).massOr0()).sum();
                Robonaut cand = new Robonaut(key, taken, ray, st.isru.r, mass);
                if (best == null || better(cand, best)) best = cand;
            }
        }
        return best;
    }

    private static boolean better(Robonaut a, Robonaut b) {
        if (a.raygun() != b.raygun()) return a.raygun();
        if (a.isru() != b.isru()) return a.isru() < b.isru();
        return a.mass() < b.mass();
    }

    /** The robonaut with the fewest (then lightest) supports of {@code pool} that make it Operational beside {@code aboard}, or null. */
    static List<CardInst> withSupports(List<CardInst> aboard, CardInst robonaut, List<CardInst> pool, String zone) {
        List<CardInst> best = null;
        int bestMass = Integer.MAX_VALUE;
        for (int size = 0; size <= Math.min(3, pool.size()) && best == null; size++) {
            for (List<CardInst> sub : subsets(pool, size)) {
                List<CardInst> cards = new ArrayList<>(aboard);
                cards.add(robonaut);
                cards.addAll(sub);
                if (!Cards.operational(Cards.analyze(cards, zone), aboard.size())) continue;
                int mass = sub.stream().mapToInt(x -> Cards.stats(x).massOr0()).sum();
                if (mass < bestMass) {
                    bestMass = mass;
                    best = new ArrayList<>();
                    best.add(robonaut);
                    best.addAll(sub);
                }
            }
        }
        return best;
    }

    private static List<List<CardInst>> subsets(List<CardInst> pool, int size) {
        List<List<CardInst>> out = new ArrayList<>();
        subsets(pool, size, 0, new ArrayList<>(), out);
        return out;
    }

    private static void subsets(List<CardInst> pool, int size, int from, List<CardInst> cur, List<List<CardInst>> out) {
        if (cur.size() == size) { out.add(new ArrayList<>(cur)); return; }
        for (int i = from; i < pool.size(); i++) {
            cur.add(pool.get(i));
            subsets(pool, size, i + 1, cur, out);
            cur.remove(cur.size() - 1);
        }
    }

    /* ---------------------------------------------------------------- activity */

    /** The factory network lets the Rocket go: its kit still to research, or the kit waiting for its money; never with the kit aboard. */
    private boolean rocketFree(GameState g, int me) {
        if (FactoryNetworkGoal.kitAboard(g, me)) return false;
        if (ctx == null) return true;
        for (Goal goal : ctx.goals()) {
            if (!(goal instanceof FactoryNetworkGoal fn) || !fn.active(g, me)) continue;
            FactoryNetworkGoal.Assessment a = fn.assess(g, me);
            if (a.detail().startsWith(FactoryNetworkGoal.MADE)) return false;
            return a.stage() <= 1 || a.stage() == 2 && fn.waiting(g, me);
        }
        return true;
    }

    private int claimsLeft(GameState g, int me) {
        int n = 0;
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s != null && s.claim != null && s.claim == me) n++;
        }
        return Math.max(0, params.claimTour.maxClaims - n);
    }

    @Override public boolean active(GameState g, int me) {
        Player p = g.players.get(me);
        return StateOps.hasModule(g, "m2") && p.stacks.rocket != null && !prospectors(g, me).isEmpty() && claimsLeft(g, me) > 0 && rocketFree(g, me);
    }

    @Override public double importance(GameState g, int me) { return params.claimTour.share * params.factoryNetwork.priority; }

    /* ---------------------------------------------------------------- the tour */

    /**
     * A stop of the tour: the Space, the route there (null when the Rocket stands on it), its tanks, its price, the Sites one prospect takes
     * there (the Site landed on; with a raygun aboard every Adjacent non-Atmospheric one too, I6a) and the Claims expected (their Size Roll chances summed).
     */
    record Stop(String node, RoutePlan route, int tanks, double price, List<String> targets, double expected) {}

    /** What a stop is worth: the expected Claims (at most the ones left) at {@code claimTour.claimValue} each, less its price; never below 0. */
    private double gain(Stop s, int left) { return Math.max(0, Math.min(left, s.expected()) * cur.vp(params.claimTour.claimValue) - s.price()); }

    /** The best stop for the Rocket with its prospecting cards aboard, or null; memoised per plan. */
    Stop best(GameState g, int me) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("claimTour", RocketKit.stateKey(g, me), g.cyclePos, FactoryNetworkGoal.claimsSignature(g));
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof Stop s ? s : null; }
        Stop out = bestNow(g, me);
        if (m != null) m.put(mk, out == null ? "none" : out);
        return out;
    }

    private Stop bestNow(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        int isru = isruAboard(g, me);
        if (r == null || isru >= 99) return null;
        int ray = raygunAboard(g, me);
        int left = claimsLeft(g, me);
        double op = prospectorAboard(g, me) ? 0 : cur.turns(1); // without the Prospector aboard the prospect takes the Operation
        GameMap map = GameData.get().map;
        List<String> here = targets(g, me, r.node, map.isSite(r.node), isru, ray);
        Stop best = here.isEmpty() ? null : new Stop(r.node, null, 0, op, here, expected(g, me, r.node, here, ray));
        if (StateOps.hasMoved(g, "rocket")) return best;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship == null) return best;
        boolean bank = StateOps.atBank(p, r.node);
        int fuel = bank ? Math.max(ship.fuelSteps(), params.claimTour.bankFuelSteps) : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel / 2, g.cyclePos);
        if (rt == null) return best;
        RoutePrice price = RoutePrice.of(g, me, ctx, ship, params);
        for (String node : rt.reachable()) {
            GameMap.Node n = map.node(node);
            if (n == null || node.equals(r.node)) continue;
            RoutePlan route = price.best(rt, node);
            if (route == null || route.turns > params.claimTour.maxTurns) continue;
            if (n.isSite() && ship.landing(route).net() <= n.size) continue; // a Site is a stop only landed on; a raygun works from orbit
            List<String> ts = targets(g, me, node, n.isSite(), isru, ray);
            if (ts.isEmpty()) continue;
            int tanks = bank ? Math.max(0, RocketKit.tanksFor(ship.dry(), ship.wetMass(), 2 * route.fuelSpent)) : 0;
            if (tanks == Integer.MAX_VALUE) continue;
            int wetStart = tanks == 0 ? ship.wetStep() : FuelTrack.massToStep(Math.min(FuelTrack.MAX_MASS, ship.wetMass() + tanks));
            int wetEnd = Math.max(FuelTrack.massToStep(ship.dry()), wetStart - route.fuelSpent);
            if (!movesIn(ship, map.zoneOf(node), wetEnd)) continue; // never end the move in a zone where the Rocket has no net thrust
            double pr = op + cur.turns(1 + price.turns(route)) + cur.aquas(tanks) + (n.isSite() ? cur.vp(Sungrazer.penalty(g, node)) : 0); // change 171: no landing on the Kreutz Sungrazer to prospect it
            Stop s = new Stop(node, route, tanks, pr, ts, expected(g, me, node, ts, ray));
            if (best == null || gain(s, left) > gain(best, left)) best = s;
        }
        return best;
    }

    /**
     * The Sites one prospect from {@code node} takes: the Site the Rocket stands on (the best ISRU aboard, {@code isru}) and, with a raygun
     * aboard (its ISRU {@code ray}), every Adjacent Site that is not Atmospheric (I6a: opaque atmospheres at range zero only).
     */
    static List<String> targets(GameState g, int me, String node, boolean onSite, int isru, int ray) {
        GameMap map = GameData.get().map;
        List<String> out = new ArrayList<>();
        if (onSite && FactoryNetworkGoal.claimable(g, me, node, isru)) out.add(node);
        if (ray < 99) for (String id : map.adjacentSites(node))
            if (!out.contains(id) && !map.node(id).atmo && FactoryNetworkGoal.claimable(g, me, id, ray)) out.add(id);
        return out;
    }

    private static double expected(GameState g, int me, String node, List<String> ids, int ray) {
        double e = 0;
        for (String id : ids) e += chance(g, me, id, !id.equals(node) || ray < 99);
        return e;
    }

    /** The Size Roll's chance on the Site with the Rocket's modifiers ({@link ProspectOdds#chance}). */
    private static double chance(GameState g, int me, String site, boolean raygun) {
        GameMap.Node n = GameData.get().map.node(site);
        if (Operations.sureProspect(n)) return 1;
        Player p = g.players.get(me);
        return ProspectOdds.chance(n.size, Operations.sizeRollMod(g, p, p.stacks.rocket.node, site, raygun)); // the Rocket's cards as they will stand there
    }

    @Override public double distance(GameState g, int me) {
        int left = claimsLeft(g, me);
        if (left == 0) return 0;
        double v = cur.vp(params.claimTour.claimValue);
        double sail = sailAboard(g, me) ? 0 : sailInHand(g, me) >= 0 ? cur.vp(params.claimTour.sailValue) / 2 : cur.vp(params.claimTour.sailValue);
        Stop s = isruAboard(g, me) < 99 ? best(g, me) : null;
        return v * left - (s == null ? 0 : gain(s, left)) + sail;
    }

    @Override public String status(GameState g, int me) {
        Stop s = isruAboard(g, me) < 99 ? best(g, me) : null;
        return (prospectorAboard(g, me) ? "Prospector aboard" : "Prospector not aboard") + (raygunAboard(g, me) < 99 ? ", raygun aboard" : "") + (sailAboard(g, me) ? ", sail aboard" : "")
                + (s == null ? ", no stop" : ", next " + GameData.get().map.name(s.node()) + String.format(java.util.Locale.ROOT, " (%d Sites, %.2f, expected %.2f)", s.targets().size(), s.price(), s.expected()));
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null) return out;
        // The Prospector aboard: from our stack where the Rocket stands, the Rocket still with net thrust there.
        List<CardInst> handing = new ArrayList<>();
        if (!prospectorAboard(g, me)) {
            for (Colonists.Held h : prospectors(g, me))
                if (!"rocket".equals(h.key()) && r.node.equals(StateOps.stackNode(p, h.key())) && h.card().uid != null && fliesWith(g, me, List.of(h.card()))) {
                    out.add(Asks.to(this, params, TransferLeaf.NAME, TransferLeaf.args(h.key(), "rocket", List.of(h.card().uid)), "the Prospector aboard the Rocket for a Claim tour"));
                    handing.add(h.card());
                    break;
                }
        }
        // A robonaut with its supports (a raygun first) from our stack where the Rocket stands.
        Robonaut rob = robonautToTake(g, me, handing);
        if (rob != null)
            out.add(Asks.to(this, params, TransferLeaf.NAME, TransferLeaf.args(rob.from(), "rocket", rob.uids()),
                    (rob.raygun() ? "the raygun robonaut" : "a robonaut") + (rob.cards().size() > 1 ? " and its supports" : "") + " aboard the Rocket for a Claim tour"));
        // The sail: researched, then boosted into the Rocket at the Bank.
        if (!sailAboard(g, me)) {
            int hi = sailInHand(g, me);
            if (hi < 0) {
                if (AcquireCardLeaf.available(g, me, "thruster"))
                    out.add(Asks.to(this, params, AcquireCardLeaf.NAME, Map.of("deck", "thruster", "feature", "sail"), "research a sail for the Claim tour"));
            } else if (StateOps.atBank(p, r.node)) {
                out.add(Asks.to(this, params, BoostLeaf.NAME, BoostLeaf.args(List.of(p.hand.get(hi)), BernalStack.hasHome(p) ? "home" : "leo", "rocket"), "boost the sail into the Rocket for the Claim tour"));
            }
        }
        if (isruAboard(g, me) >= 99) return out;
        Stop s = best(g, me);
        if (s == null) return out;
        String at = GameData.get().map.name(s.node());
        if (s.route() == null) out.add(Asks.claim(this, params, "rocket", s.targets().get(0), (prospectorAboard(g, me) ? "the Prospector's Claim" : "the Claim") + (s.targets().size() > 1 ? "s from " : " of ") + at));
        else out.add(Asks.flight(this, params, "rocket", s.node(), null, FlightLeaf.Plan.of(s.route(), s.tanks(), null), "the Claim tour to " + at));
        return out;
    }
}
