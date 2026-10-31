package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Claims and glory (WNIOSKI 6, 18): VP that come almost free with the Crew's Rocket. Two kinds of target, priced as a round
 * trip from where the Crew is (the planner's routes with up to {@code claimsGlory.maxFuelTanks} loaded at the Bank, the way
 * back to the Bank from the Site with the fuel left), the goal chases the cheapest:
 * <ul>
 *   <li>glory: a Site no Human visited in a zone whose glory chit is on the map:
 *       {@code turns(out + back + 1 for the parade) + aquas(tanks + FINAO per Hazard + the Aquas short)};</li>
 *   <li>a Claim: a Site with Hydration at least the Crew's ISRU, neither claimed nor busted (Luna only as the 1st Player):
 *       {@code turns(out + back) + aquas(tanks + FINAO + short) + turns(expected Size Rolls - 1)}, expected rolls = 6 / Size;</li>
 *   <li>the Crew carrying a chit: the way home only ({@code turns(back + 1) + aquas(FINAO)}); the parade at the Bank scores it.</li>
 * </ul>
 * Importance: {@code claimsGlory.priority} x the chased target's VP (the zone's glory VP, {@code claimsGlory.claimVp}).
 * An action that completes a target (a parade, a Claim) scores by hand ({@link #manualScore}) what the switch to the next
 * target adds to the distance, so completing never looks like a loss. Inactive while a contract is held, in the last
 * {@code claimsGlory.minYearsLeft} years, and while the Home Bernal is about to be boosted, flown or anchored (stages 3-5:
 * the Crew stays home, WNIOSKI 1) unless the Crew is already away.
 */
public final class ClaimsGloryGoal implements Goal {

    public static final String ID = "claims-glory";

    /** A target with its price: the Site, "glory" / "claim" / "home", its VP, the distance, the routes and the tanks to load. */
    public record Target(String node, String kind, double vp, double distance, RoutePlan out, RoutePlan back, int tanks) {
        public String describe() {
            String name = "home".equals(kind) ? "the Bank" : GameData.get().map.name(node);
            return kind + " " + name + String.format(java.util.Locale.ROOT, " (%.1f VP, distance %.2f%s)", vp, distance,
                    out != null ? ", out " + out.turns + " back " + (back == null ? 0 : back.turns) + " Turns, " + tanks + " tanks" : "");
        }
    }

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public ClaimsGloryGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 1 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    @Override public boolean active(GameState g, int me) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null || p.contract != null) return false;
        if (g.config.cycles * 12 - g.year < params.claimsGlory.minYearsLeft) return false;
        boolean away = !StateOps.bankNode(p).equals(loc.node());
        if (away) return true;
        if (ctx != null) for (Goal goal : ctx.goals()) {
            if (goal instanceof HomeBernalGoal hb && hb.active(g, me)) {
                int stage = hb.assess(g, me).stage();
                if (stage >= 3 && stage <= 5) return false;
            }
        }
        return true;
    }

    @Override public double importance(GameState g, int me) {
        Target t = chase(g, me);
        return params.claimsGlory.priority * (t == null ? params.claimsGlory.claimVp : t.vp());
    }

    @Override public double distance(GameState g, int me) { return raw(g, me) + Glitches.penalty(g, me, cur, params, "rocket"); }

    /** The dependency on the Glitch repair for the stacks this goal relies on ({@link Glitches#boost}). */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) { return Glitches.boost(g, me, this, () -> importance(g, me), params, "rocket"); }

    /** The distance without the Glitch penalty of the stacks the goal relies on ({@link Glitches}). */
    double raw(GameState g, int me) {
        Target t = chase(g, me);
        return t == null ? cur.turns(params.planner.horizon) : t.distance(); // no target within reach: bounded (the horizon)
    }

    /**
     * A completed target (a glory parade, a new Claim): the jump of the distance to the next target is not a loss. A Crew that
     * died with a glory chit (a write-off) scored its low side: the VP lost, {@code vp(full - 1)}, is a loss.
     */
    @Override public double manualScore(GameState before, GameState after, MacroAction a, int me) {
        Player pb = before.players.get(me), pa = after.players.get(me);
        CardInst crewBefore = RocketKit.crewCard(pb);
        if (crewBefore != null && crewBefore.glory != null && pa.glories.size() > pb.glories.size() && pa.glories.get(pa.glories.size() - 1).vp <= 1) {
            int full = GameData.get().rules.zone(crewBefore.glory).gloryVp();
            return -cur.vp(Math.max(0, full - 1));
        }
        boolean done = pa.glories.size() > pb.glories.size() || StateOps.counts(after, me).claims() > StateOps.counts(before, me).claims();
        if (!done) return 0;
        return Math.min(10, Currency.capped(distance(after, me)));
    }

    @Override public String status(GameState g, int me) {
        Target t = chase(g, me);
        return t == null ? "no target reachable" : "chasing " + t.describe();
    }

    /* ---------------------------------------------------------------- the targets */

    /** Sites a stuck goal gave up (re-target). */
    private final java.util.Set<String> banned = new java.util.HashSet<>();

    /** Stuck: give up the chased Site and chase the next one. */
    @Override public boolean retarget(GameState g, int me, GoalContext ctx) {
        Target t = chase(g, me);
        if (t == null || "home".equals(t.kind())) return false;
        banned.add(t.node());
        if (ctx != null) ctx.memo().clear();
        return true;
    }

    /** The cheapest target now (memoised per position of the Crew's craft), or null. */
    public Target chase(GameState g, int me) {
        List<Target> all = targets(g, me);
        return all.isEmpty() ? null : all.get(0);
    }

    /** Every priced target, cheapest first. */
    public List<Target> targets(GameState g, int me) {
        Player p = g.players.get(me);
        RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
        if (ship == null) return List.of();
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("claimsTargets", me, ship.node(), ship.fuelSteps(), ship.dry(), ship.engine().spec().toString(), g.cyclePos, p.aquas,
                String.valueOf(g.glory), String.valueOf(g.turn.gloryEligible), g.turn.op == null, claimsSignature(g), String.valueOf(crewGlory(p)));
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<Target> hit = (List<Target>) m.get(mk);
            return hit;
        }
        List<Target> out = new ArrayList<>(compute(g, me, ship, null));
        out.removeIf(t -> banned.contains(t.node()) && !"home".equals(t.kind()));
        out.sort(Comparator.comparingDouble(Target::distance));
        if (m != null) m.put(mk, out);
        return out;
    }

    private static String crewGlory(Player p) { CardInst c = RocketKit.crewCard(p); return c == null ? null : c.glory; }

    private static String claimsSignature(GameState g) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Site> e : g.sites.entrySet()) if (e.getValue().claim != null || e.getValue().busted) b.append(e.getKey()).append(',');
        return b.toString();
    }

    /** The price of the targets at one Site (glory or Claim, whatever it offers), cheapest first; empty when it offers none or is out of reach. */
    public List<Target> price(GameState g, int me, String node) {
        RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
        if (ship == null) return List.of();
        List<Target> out = new ArrayList<>();
        for (Target t : compute(g, me, ship, node)) if (t.node().equals(node)) out.add(t);
        out.sort(Comparator.comparingDouble(Target::distance));
        return out;
    }

    /** The targets; {@code onlyNode}: price only this Site (no cut to the nearest candidates). */
    private List<Target> compute(GameState g, int me, RocketKit.Ship ship, String onlyNode) {
        Player p = g.players.get(me);
        GameMap map = GameData.get().map;
        CardInst crew = RocketKit.crewCard(p);
        int finao = Actions.finaoCost(g, p);
        int purse = Math.max(0, p.aquas - params.economy.reserveAquas);
        List<Target> out = new ArrayList<>();
        // The Crew carries a chit: home is the only target.
        if (crew.glory != null) {
            double vp = GameData.get().rules.zone(crew.glory).gloryVp();
            if (ship.atBank()) { out.add(new Target(ship.node(), "home", vp, 0, null, null, 0)); return out; }
            RoutePlan back = RocketKit.returnHome(g, me, ctx, ship);
            if (back == null) { out.add(new Target(ship.node(), "home", vp, WriteOff.cost(g, me, ship.key(), cur, params), null, null, 0)); return out; }
            out.add(new Target(back.end, "home", vp, cur.turns(back.turns + 1) + cur.aquas(back.hazards * finao), back, null, 0));
            return out;
        }
        // Landed on a Site this Turn as the first Humans: the chit is there to take.
        if (g.turn.gloryEligible != null && g.turn.gloryEligible.equals(ship.node()) && Boolean.TRUE.equals(g.glory.get(map.zoneOf(ship.node())))) {
            RoutePlan back = RocketKit.returnHome(g, me, ctx, ship);
            double vp = GameData.get().rules.zone(map.zoneOf(ship.node())).gloryVp();
            out.add(new Target(ship.node(), "glory", vp, cur.turns(1) + (back == null ? WriteOff.cost(g, me, ship.key(), cur, params) : cur.turns(back.turns + 1) + cur.aquas(back.hazards * finao)), null, back, 0));
        }
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.claimsGlory.maxFuelTanks) : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        CardStats crewStats = Cards.stats(crew);
        int isru = crewStats.isru == null ? 99 : crewStats.isru.r;
        // The liftoff reserve the fuel-for-return invariant asks (WNIOSKI 5), plus one Burn of margin: the planner and the game may count a step differently.
        int reserve = (int) Math.ceil(ship.engine().fuelCons() - 1e-9) * (params.landing.minBurnsReserve + 1);
        // Standing on a Site that can be claimed: the prospect is the next step.
        if (map.isSite(ship.node()) && claimable(g, me, ship.node(), isru)) {
            RoutePlan back = RocketKit.returnHome(g, me, ctx, ship);
            int size = Math.max(1, map.node(ship.node()).size);
            double tries = size >= 6 ? 1 : 6.0 / size;
            out.add(new Target(ship.node(), "claim", params.claimsGlory.claimVp, cur.turns(tries) + (back == null ? WriteOff.cost(g, me, ship.key(), cur, params) : cur.turns(back.turns) + cur.aquas(back.hazards * finao)), null, back, 0));
        }
        if (rt != null) {
            record Cand(String node, String kind, RoutePlan plan) {}
            List<Cand> cands = new ArrayList<>();
            for (String node : rt.reachable()) {
                GameMap.Node n = map.node(node);
                if (n == null || !n.isSite() || node.equals(ship.node()) || (onlyNode != null && !onlyNode.equals(node))) continue;
                Site site = g.sites.get(node);
                boolean visited = site != null && !site.visited.isEmpty();
                boolean glory = !visited && Boolean.TRUE.equals(g.glory.get(n.z));
                boolean claim = claimable(g, me, node, isru);
                if (!glory && !claim) continue;
                RoutePlan plan = ctx == null ? null : ctx.remembered(ship.key(), ship.node(), ship.fuelSteps(), g.cyclePos, node); // the flight in progress
                if (plan != null && plan.fuelLeft < reserve) plan = null;
                if (plan == null) for (RoutePlan c : rt.all(node)) {
                    if (c.fuelLeft < reserve) continue; // WNIOSKI 5: fuel for the liftoff
                    if (plan == null || Routes.SAFEST_FASTEST.compare(c, plan) < 0) plan = c;
                }
                if (plan == null) continue;
                cands.add(new Cand(node, glory ? "glory" : "claim", plan));
            }
            cands.sort(Comparator.comparingInt((Cand c) -> c.plan().turns).thenComparingInt(c -> c.plan().hazards));
            for (Cand c : cands.subList(0, Math.min(cands.size(), params.claimsGlory.candidates))) {
                Routes home = RocketKit.routes(ctx, ship, c.node(), c.plan().fuelLeft, g.cyclePos + c.plan().turns);
                if (home == null) continue;
                RoutePlan back = null;
                for (String node : List.of(StateOps.bankNode(p), map.leo)) {
                    RoutePlan r = home.best(node);
                    if (r != null && (back == null || Routes.SAFEST_FASTEST.compare(r, back) < 0)) back = r;
                }
                Site there = g.sites.get(c.node());
                boolean ownFactory = there != null && there.factory && there.claim != null && there.claim == me; // a sure fuel source (a factory refuel)
                double stranded = 0;
                if (back == null && !ownFactory) stranded = WriteOff.cost(g, me, "rocket", cur, params) + WriteOff.crewCost(g, p, cur, params); // never "for free"
                int spent = c.plan().fuelSpent + (back == null ? 0 : back.fuelSpent);
                int tanks = 0;
                if (spent > ship.fuelSteps()) {
                    if (!ship.atBank()) continue;
                    tanks = RocketKit.tanksFor(ship.dry(), ship.wetMass(), spent);
                    if (tanks > params.claimsGlory.maxFuelTanks) continue;
                }
                int money = tanks + finao * (c.plan().hazards + (back == null ? 0 : back.hazards));
                int shortBy = Math.max(0, money - purse);
                double base = cur.turns(c.plan().turns + (back == null ? 0 : back.turns)) + cur.aquas(money + shortBy) + stranded;
                if (c.kind().equals("glory")) {
                    double vp = GameData.get().rules.zone(map.zoneOf(c.node())).gloryVp();
                    out.add(new Target(c.node(), "glory", vp, base + cur.turns(1), c.plan(), back, tanks));
                } else {
                    int size = Math.max(1, map.node(c.node()).size);
                    double tries = size >= 6 ? 1 : 6.0 / size;
                    out.add(new Target(c.node(), "claim", params.claimsGlory.claimVp, base + cur.turns(tries - 1), c.plan(), back, tanks));
                }
            }
        }
        // Nothing to do out there: the way home.
        if (out.isEmpty() && !ship.atBank()) {
            RoutePlan back = RocketKit.returnHome(g, me, ctx, ship);
            out.add(new Target(back == null ? ship.node() : back.end, "home", 0, back == null ? WriteOff.cost(g, me, ship.key(), cur, params) : cur.turns(back.turns) + cur.aquas(back.hazards * finao), back, null, 0));
        }
        return out;
    }

    /** A Site the Crew can claim: Hydration at least its ISRU, no Claim, not busted; Luna only as the 1st Player (WNIOSKI 18). */
    private static boolean claimable(GameState g, int me, String node, int isru) {
        GameMap.Node n = GameData.get().map.node(node);
        if (n == null || !n.isSite()) return false;
        Site site = g.sites.get(node);
        if (site != null && (site.claim != null || site.busted)) return false;
        if (Operations.isLuna(node) && g.firstPlayer != me) return false;
        return Operations.siteWater(g, g.players.get(me), node) >= isru;
    }

    /* ---------------------------------------------------------------- proposals */

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null) return out;
        // At the Site: the free glory chit, the prospect.
        if (g.turn.gloryEligible != null && g.turn.gloryEligible.equals(loc.node()) && RocketKit.crewCard(p).glory == null
                && Boolean.TRUE.equals(g.glory.get(GameData.get().map.zoneOf(loc.node())))) {
            out.add(MacroAction.of("take the glory chit at " + GameData.get().map.name(loc.node()), this, Cmd.of("actions.loadGlory")));
        }
        if (ctx.stuck(ID) && !StateOps.atBank(p, loc.node())) { // stuck away from the Bank: the Crew's write-off (Suicide, E7c)
            MacroAction w = WriteOff.crewAction(g, me, this, "claims-glory stuck");
            if (w != null) out.add(w);
        }
        Cmd prospect = prospectCmd(g, me, loc.node());
        if (prospect != null) out.add(MacroAction.of("prospect " + GameData.get().map.name(loc.node()) + " for a Claim", this, prospect));
        boolean moved = StateOps.hasMoved(g, "rocket");
        if (!moved) {
            for (Target t : targets(g, me)) {
                if (out.size() >= ctx.maxProposals()) break;
                if (t.out() == null && !"home".equals(t.kind())) continue;
                if ("home".equals(t.kind()) && t.out() == null) continue;
                String node = t.node();
                String label = ("home".equals(t.kind()) ? "fly the Crew home" : "fly the Crew to " + GameData.get().map.name(node) + " for " + t.kind());
                String from = loc.node();
                out.add(new MacroAction(label, this, ops -> go(ops, node, t.kind()), (gg, pi) -> {
                    StateOps.CrewLoc l = RocketKit.crew(gg, pi);
                    if (l == null || !l.node().equals(from)) return "the Crew is not at " + from;
                    if (StateOps.hasMoved(gg, "rocket")) return "the Rocket moved this Turn";
                    return null;
                }, null));
            }
        }
        return out.size() > ctx.maxProposals() ? new ArrayList<>(out.subList(0, ctx.maxProposals())) : out;
    }

    /** The prospect of the Site the Crew stands on, when it is claimable and the Operation is free; null otherwise. */
    private Cmd prospectCmd(GameState g, int me, String node) {
        if (g.turn.op != null || !GameData.get().map.isSite(node)) return null;
        if (Operations.isLuna(node) && g.firstPlayer != me) return null;
        List<Operations.ProspectOpt> opts = Operations.prospectOptions(g);
        for (int i = 0; i < opts.size(); i++) if (opts.get(i).targets.contains(node)) return Cmd.of("ops.prospect", i, List.of(node), false);
        return null;
    }

    /** Assemble the Rocket with the Crew when needed, load the round trip's tanks, fly the next leg toward {@code node}, then act at the Site. */
    boolean go(GameOps ops, String node, String kind) {
        int me = ops.me();
        DecisionLog log = ctx == null ? null : ctx.log();
        boolean did = false;
        StateOps.CrewLoc loc = RocketKit.crew(ops.state(), me);
        if (loc == null) return false;
        if (!"rocket".equals(loc.key())) {
            if (!RocketKit.assemble(ops, c -> false)) return false;
            did = true;
        }
        GameState g = ops.state();
        Target t = null;
        for (Target x : targets(g, me)) if (x.node().equals(node) && x.kind().equals(kind)) { t = x; break; }
        if (t == null || t.out() == null) return did;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship == null) return did;
        Player p = g.players.get(me);
        if (t.tanks() > 0 && ship.atBank()) {
            int load = Math.min(t.tanks(), Math.max(0, p.aquas - params.economy.reserveAquas));
            if (load < t.tanks()) {
                if (log != null && g.sim == null) log.note(g, me, ID + ": the round trip to " + GameData.get().map.name(node) + " needs " + t.tanks() + " tanks, the Bank pays for " + load);
                return did;
            }
            if (!RocketKit.loadFuel(ops, "rocket", load)) return did;
            did = true;
        }
        Flight.Outcome res = RocketKit.flyTo(ops, ctx, "rocket", t.out(), ship.engine());
        if (log != null && ops.state().sim == null) log.note(ops.state(), me, ID + ": flight " + res + " toward " + GameData.get().map.name(node) + " (" + kind + ")");
        if (res == Flight.Outcome.NOT_STARTED) return did;
        did = true;
        afterLanding(ops);
        return did;
    }

    /** On a Site: take the glory chit (free) and prospect when the Site is claimable and the Operation is free. */
    private void afterLanding(GameOps ops) {
        int me = ops.me();
        GameState g = ops.state();
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null || g.move != null || !GameData.get().map.isSite(loc.node())) return;
        Player p = g.players.get(me);
        if (g.turn.gloryEligible != null && g.turn.gloryEligible.equals(loc.node()) && RocketKit.crewCard(p).glory == null
                && Boolean.TRUE.equals(g.glory.get(GameData.get().map.zoneOf(loc.node())))) {
            ops.exec(Cmd.of("actions.loadGlory").labeled("take the glory chit"));
        }
        g = ops.state();
        Cmd prospect = prospectCmd(g, me, loc.node());
        if (prospect != null) ops.exec(prospect.labeled("prospect for a Claim"));
    }
}
