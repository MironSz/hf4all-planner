package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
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
 * back to the Bank from the Site with the fuel left), the goal chases the one worth most after its price ({@code vp(target VP) - distance}):
 * <ul>
 *   <li>glory: a Site no Human visited in a zone whose glory chit is on the map:
 *       {@code turns(out + back + 1 for the parade) + aquas(tanks + FINAO per Hazard + the Aquas short)};</li>
 *   <li>a Claim: a Site with Hydration at least the Crew's ISRU, neither claimed nor busted (Luna only as the 1st Player):
 *       {@code turns(out + back) + aquas(tanks + FINAO + short) + turns(expected Size Rolls - 1)}, expected rolls = 6 / Size;</li>
 *   <li>the Crew carrying a chit: the way home only ({@code turns(back + 1) + aquas(FINAO)}); the parade at the Bank scores it.</li>
 * </ul>
 * The price (a target's {@code distance}) only chooses the target. <b>The goal's distance</b> (BOT-KONCEPCJA-3, section 2) is
 * coarse: {@code vp(claimsGlory.stageShare[stage])} summed over the stages of the chased target not yet done
 * ({@link #stagesLeft}): {@code reach} (the Crew stands on the Site, or carries the chit) and {@code score} (the parade at the
 * Bank, or the Claim); with no target, both. The route, the tanks and the FINAO are the flight's to price.
 * Importance: {@code claimsGlory.priority} x the chased target's VP (the zone's glory VP, {@code claimsGlory.claimVp}). The VP is
 * in the importance alone: read once per decision, so a move that makes a poorer target the chased one gains nothing by that.
 * An action that completes a target (a parade, a Claim) scores by hand ({@link #manualScore}) what the switch to the next
 * target adds to the distance, so completing never looks like a loss. Inactive while a contract is held, in the last
 * {@code claimsGlory.minYearsLeft} years, and while the Home Bernal is about to be boosted, flown or anchored (stages 3-5:
 * the Crew stays home, WNIOSKI 1) unless the Crew is already away or the boost is more than {@code claimsGlory.homeSavingShort}
 * Aquas short. A target with no way back and no Factory of ours is priced but never flown to: the tanks of such a trip cover
 * only the way out, and the Crew turned back or waited for a season on the first leg (seeds 7, 11: Y48-Y83). Nor is a target whose
 * VP do not pay for its round trip ({@link #worthIt}): the flight's score sees one leg at a time, this is where the launch sees both ways.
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
                if (stage == 3 && hb.moneyShort(g, me) > params.claimsGlory.homeSavingShort) continue; // the boost is far off: a trip now costs the Bernal no Turn
                if (stage >= 3 && stage <= 5) return false;
            }
        }
        return true;
    }

    @Override public double importance(GameState g, int me) {
        Target t = chase(g, me);
        return params.claimsGlory.priority * (t == null ? params.claimsGlory.claimVp : t.vp());
    }

    /** The coarse distance: the shares of the chased target's stages left ({@link #stagesLeft}); its VP is in the {@link #importance}. */
    @Override public double distance(GameState g, int me) {
        double share = 0;
        for (String stage : stagesLeft(g, me)) share += params.claimsGlory.stage(stage);
        return cur.vp(share);
    }

    /** The stages of the chased target not yet done: {@code reach} (on the Site, or the chit aboard) and {@code score}. */
    public List<String> stagesLeft(GameState g, int me) {
        Target t = chase(g, me);
        if (t == null || ("home".equals(t.kind()) && t.vp() == 0)) return List.of("reach", "score"); // the way home with no chit is no target
        if ("home".equals(t.kind())) return t.out() == null && t.distance() == 0 ? List.of() : List.of("score"); // the parade at the Bank scores it
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        return loc != null && loc.node().equals(t.node()) ? List.of("score") : List.of("reach", "score");
    }

    @Override public java.util.Set<String> boostsTo() {
        return java.util.Set.of(WriteOffLeaf.NAME, FlightLeaf.NAME, ClaimLeaf.NAME, CrewHomeGoal.ID, GoodRocketGoal.NAME, TransportGoal.NAME, GlitchRepairGoal.ID);
    }

    /**
     * The dependency on the Glitch repair for the stacks this goal relies on ({@link Glitches#boost}), and the asks: the Crew's
     * write-off when the goal is stuck away from the Bank (Suicide, E7c), the Claim of the unclaimed Site it stands on, the flight toward each of the cheapest targets on its
     * priced route (the Crew boards the Rocket and the round trip's tanks are loaded at the Bank first), the Crew home while it is
     * away ({@code crew-home} MID), a ship that lands on the chased Site ({@code good-rocket[net=Size+1]} MID), and for a Claim the
     * Prospector along (spec section 5.4: {@code transport[cargo=colonist:prospector]} MID when the Operation it saves outweighs
     * its Mass, else LOW).
     */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>(Glitches.boost(g, me, this, params, "rocket"));
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null) return out;
        Site here = g.sites.get(loc.node());
        if (GameData.get().map.isSite(loc.node()) && (here == null || here.claim == null))
            out.add(Asks.claim(this, params, loc.key(), loc.node(), "prospect " + GameData.get().map.name(loc.node()) + " for a Claim"));
        if (!StateOps.atBank(p, loc.node()) && !chasing(g, me)) out.add(Asks.to(this, params, CrewHomeGoal.ID, Map.of(), "the Crew is away"));
        Target chased = chase(g, me);
        if (chased != null && !"home".equals(chased.kind())) out.add(Asks.to(this, params, GoodRocketGoal.NAME, Map.of("net", String.valueOf(GameData.get().map.node(chased.node()).size + 1)), "a ship that lands on " + GameData.get().map.name(chased.node())));
        if (StateOps.hasMoved(g, "rocket")) return out;
        if (chased != null && "claim".equals(chased.kind()) && chased.out() != null && !oneWay(g, me, chased)) out.addAll(prospectorAlong(g, me, loc, chased));
        int n = 0;
        java.util.function.Predicate<CardInst> board = "rocket".equals(loc.key()) ? null : x -> false;
        for (Target t : targets(g, me)) {
            if (t.out() == null || n >= params.goals.maxProposals || oneWay(g, me, t) || !worthIt(t)) continue;
            n++;
            String label = "home".equals(t.kind()) ? "fly the Crew home" : "fly the Crew to " + GameData.get().map.name(t.node()) + " for " + t.kind();
            out.add(Asks.flight(this, params, "rocket", t.out().end, null, FlightLeaf.Plan.of(t.out(), t.tanks(), board), label));
        }
        return out;
    }

    /** A target with no way back from it and no Factory of ours there to refuel at. */
    static boolean oneWay(GameState g, int me, Target t) { return !"home".equals(t.kind()) && t.back() == null && !ownFactory(g, me, t.node()); }

    /** The target pays for its whole round trip: its VP above its {@code distance} (out, back, tanks, FINAO). The way home with a chit always does. */
    boolean worthIt(Target t) { return "home".equals(t.kind()) || cur.vp(t.vp()) > t.distance(); }

    /** The Crew has a target out there that pays for its round trip: the way home is in that price, {@code crew-home} adds nothing to it. */
    public boolean chasing(GameState g, int me) {
        Target t = chase(g, me);
        return t != null && !"home".equals(t.kind()) && !oneWay(g, me, t) && worthIt(t);
    }

    private static boolean ownFactory(GameState g, int me, String node) {
        Site s = g.sites.get(node);
        return s != null && s.factory && s.claim != null && s.claim == me;
    }

    /**
     * A completed target (a glory parade, a new Claim): the jump of the distance to the next target is not a loss. A Crew that
     * died with a glory chit (a write-off) scored its low side: the VP lost, {@code vp(full - 1)}, is a loss (as a share of the
     * chit's VP: the importance carries them).
     */
    @Override public double manualScore(GameState before, GameState after, MacroAction a, int me) {
        Player pb = before.players.get(me), pa = after.players.get(me);
        CardInst crewBefore = RocketKit.crewCard(pb);
        if (crewBefore != null && crewBefore.glory != null && pa.glories.size() > pb.glories.size() && pa.glories.get(pa.glories.size() - 1).vp <= 1) {
            int full = GameData.get().rules.zone(crewBefore.glory).gloryVp();
            return -cur.vp(Math.max(0, full - 1) / (double) Math.max(1, full));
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

    /** The target worth most after its price now (memoised per position of the Crew's craft), or null. */
    public Target chase(GameState g, int me) {
        List<Target> all = targets(g, me);
        return all.isEmpty() ? null : all.get(0);
    }

    /** The best target first: the least {@code distance - vp(target VP)}, both in the VP-equivalent of {@link Currency}. */
    private Comparator<Target> bestFirst() { return Comparator.comparingDouble(t -> t.distance() - cur.vp(t.vp())); }

    /** Every priced target, the best first ({@link #bestFirst}). */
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
        out.sort(bestFirst());
        if (m != null) m.put(mk, out);
        return out;
    }

    private static String crewGlory(Player p) { CardInst c = RocketKit.crewCard(p); return c == null ? null : c.glory; }

    private static String claimsSignature(GameState g) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Site> e : g.sites.entrySet()) if (e.getValue().claim != null || e.getValue().busted) b.append(e.getKey()).append(',');
        return b.toString();
    }

    /** The price of the targets at one Site (glory or Claim, whatever it offers), the best first; empty when it offers none or is out of reach. */
    public List<Target> price(GameState g, int me, String node) {
        RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
        if (ship == null) return List.of();
        List<Target> out = new ArrayList<>();
        for (Target t : compute(g, me, ship, node)) if (t.node().equals(node)) out.add(t);
        out.sort(bestFirst());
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
                double stranded = 0;
                if (back == null && !ownFactory(g, me, c.node())) stranded = WriteOff.cost(g, me, "rocket", cur, params) + WriteOff.crewCost(g, p, cur, params); // never "for free"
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

    /**
     * Spec section 5.4: a Prospector of ours at the Crew's Bank flies along to a Claim target (its free prospect saves the
     * Operation of the landing Turn): the transport with the Prospector assembled into the Rocket, MID when the saved Operation
     * ({@code turns(1)}) outweighs its Mass ({@code aquas(Mass)} of tanks), else LOW.
     */
    private List<Boost> prospectorAlong(GameState g, int me, StateOps.CrewLoc loc, Target t) {
        Player p = g.players.get(me);
        for (com.hf4all.game.engine.Colonists.Held h : com.hf4all.game.engine.Colonists.inPlay(p)) {
            if (!"prospector".equals(com.hf4all.game.engine.Cards.stats(h.card()).profession) || !loc.node().equals(StateOps.stackNode(p, h.key()))) continue;
            if ("rocket".equals(h.key())) return List.of();
            Integer uid = h.card().uid;
            double saved = cur.turns(1), cost = cur.aquas(com.hf4all.game.engine.Cards.massOf(h.card()));
            FlightLeaf.Plan plan = FlightLeaf.Plan.of(t.out(), t.tanks(), x -> uid != null && uid.equals(x.uid));
            Boost.Strength s = saved > cost ? Boost.Strength.MID : Boost.Strength.LOW;
            return List.of(Boost.of(com.hf4all.game.bot.GoalId.of(this), TransportGoal.NAME, TransportGoal.args("colonist:prospector", "rocket", t.out().end, null), s,
                    "the Prospector along to " + GameData.get().map.name(t.node())).with(TransportGoal.Plan.flight(plan)));
        }
        return List.of();
    }
}
