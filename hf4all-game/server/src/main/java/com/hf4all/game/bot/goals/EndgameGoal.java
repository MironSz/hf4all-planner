package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;

import java.util.ArrayList;
import java.util.List;

/**
 * "VP now" in the last {@code endgame.years} years (WNIOSKI 17). The distance is the VP of the conversions still open, each
 * {@code vp(VP)}, so it falls as one is made:
 * <ul>
 *   <li>a Colony on each of our Factories without one: 1 + the Site's bonus (Submarine +2, Astrobiology +1);</li>
 *   <li>in the last 2 years, a delegate from every free cube (when one can be elected): 1 each;</li>
 *   <li>on the last year, the Rocket figure on the map: 1 when we have no Rocket stack.</li>
 * </ul>
 * Unspent Aquas in the last 3 years are only reported in the status line (a later goal spends them). The Claims of the last
 * years are the claims-and-glory goal's: this goal adds {@code endgame.claimsBoost} to its importance. Importance:
 * {@code endgame.priority x (years - yearsLeft + 1) / years}, 1 at most.
 */
public final class EndgameGoal implements Goal {

    public static final String ID = "endgame";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public EndgameGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 1 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    /** The cubes free for delegates: free cubes less those the factory goal still plans to place. */
    int freeForDelegates(GameState g, int me) {
        int planned = 0;
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof FactoryGoal fg) planned = fg.plannedCubes(g, me);
        return Math.max(0, Politics.cubesFree(g, me) - planned);
    }

    /** The delegates' window: once {@code yearsLeft <= free cubes + 2} (one Fundraise a Turn), every free cube is a delegate (1 VP). */
    boolean delegateTime(GameState g, int me) {
        int free = freeForDelegates(g, me);
        return free > 0 && yearsLeft(g) <= free + 2 && !Politics.electable(g, me).isEmpty();
    }

    /** The Turns of the Crew's flight to Site {@code node} (0 when it stands there), or -1 when it cannot get there now. */
    int crewTurnsTo(GameState g, int me, String node) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null) return -1;
        if (node.equals(loc.node())) return 0;
        RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
        if (ship == null) return -1;
        com.hf4all.game.bot.RoutePlan m = ctx == null ? null : ctx.remembered(ship.key(), ship.node(), ship.fuelSteps(), g.cyclePos, node);
        if (m != null) return m.turns; // the trip in progress
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.claimsGlory.maxFuelTanks) : ship.fuelSteps();
        com.hf4all.game.bot.Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        com.hf4all.game.bot.RoutePlan r = rt == null ? null : rt.best(node);
        return r == null ? -1 : r.turns;
    }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    @Override public boolean active(GameState g, int me) { return yearsLeft(g) <= params.endgame.years; }

    @Override public double importance(GameState g, int me) {
        int y = params.endgame.years;
        return params.endgame.priority * Math.min(1.0, (y - yearsLeft(g) + 1) / (double) Math.max(1, y));
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        return Glitches.merge(List.of(Boost.fixed(GoalId.of(this), ClaimsGloryGoal.ID, params.endgame.claimsBoost, "last glory flights")),
                Glitches.boost(g, me, this, () -> importance(g, me), params, "rocket"));
    }

    /** VP of a Colony on this Site: 1 + the Site's bonus. */
    static int colonyVp(String node) {
        GameMap.Node n = GameData.get().map.node(node);
        return 1 + (n.sub ? 2 : 0) + (n.astro ? 1 : 0);
    }

    /** Our Factories without a Colony. */
    static List<String> bareFactories(GameState g, int me) {
        List<String> out = new ArrayList<>();
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s != null && s.factory && !s.colony && s.claim != null && s.claim == me) out.add(id);
        }
        return out;
    }

    @Override public double distance(GameState g, int me) { return raw(g, me) + Glitches.penalty(g, me, cur, params, "rocket"); }

    /** The distance without the Glitch penalty of the stacks the goal relies on ({@link Glitches}). */
    double raw(GameState g, int me) {
        Player p = g.players.get(me);
        double vp = 0;
        double trip = 0;
        for (String id : bareFactories(g, me)) {
            vp += colonyVp(id);
            int t = crewTurnsTo(g, me, id); // the Crew's trip there: the distance falls as it flies (the Crew returns home for free)
            trip = Math.max(trip, t < 0 ? params.planner.horizon : t);
        }
        int left = yearsLeft(g);
        if (delegateTime(g, me)) vp += freeForDelegates(g, me);
        if (left <= 0 && p.stacks.rocket == null) vp += 1;
        return cur.vp(vp) + (bareFactories(g, me).isEmpty() ? 0 : cur.turns(trip));
    }

    @Override public String status(GameState g, int me) {
        Player p = g.players.get(me);
        String aquas = yearsLeft(g) <= 3 ? ", " + p.aquas + " Aquas unspent" : "";
        return String.format(java.util.Locale.ROOT, "%d Factories without a Colony%s (distance %.2f)", bareFactories(g, me).size(), aquas, distance(g, me));
    }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        // A Colony where the Crew stands on our Factory - never with a glory chit aboard (the parade first, WNIOSKI 6).
        if (loc != null && bareFactories(g, me).contains(loc.node())) {
            CardInst crew = RocketKit.crewCard(p);
            if (crew != null && crew.glory == null) out.add(MacroAction.of("build a Colony at " + GameData.get().map.name(loc.node()), this, Cmd.of("actions.buildColony")));
        }
        int left = yearsLeft(g);
        if (g.turn.op == null && delegateTime(g, me)) {
            List<String> el = Politics.electable(g, me);
            if (!el.isEmpty()) {
                String own = Politics.factionIdeology(p);
                String pick = el.contains(own) ? own : el.get(0);
                out.add(MacroAction.of("Fundraise with a delegate into " + pick + " (endgame)", this, Cmd.of("ops.fundraise", pick)));
            }
        }
        // The Crew's flight to our nearest Factory without a Colony (when it is free at the Bank or in its Rocket).
        if (loc != null && !bareFactories(g, me).contains(loc.node()) && !StateOps.hasMoved(g, "rocket")) {
            String best = null;
            int bestT = Integer.MAX_VALUE;
            for (String id : bareFactories(g, me)) { int t = crewTurnsTo(g, me, id); if (t > 0 && t < bestT) { bestT = t; best = id; } }
            if (best != null) {
                String node = best;
                out.add(new MacroAction("fly the Crew to " + GameData.get().map.name(node) + " for a Colony", this, ops -> {
                    boolean did = false;
                    StateOps.CrewLoc l = RocketKit.crew(ops.state(), me);
                    if (l == null) return false;
                    if (!"rocket".equals(l.key())) { if (!RocketKit.assemble(ops, c -> false)) return false; did = true; }
                    RocketKit.Ship ship = RocketKit.shipOf(ops.state(), me, "rocket", ctx);
                    if (ship == null) return did;
                    int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.claimsGlory.maxFuelTanks) : ship.fuelSteps();
                    com.hf4all.game.bot.RoutePlan r = ctx == null ? null : ctx.remembered(ship.key(), ship.node(), ship.fuelSteps(), ops.state().cyclePos, node);
                    if (r == null) {
                        com.hf4all.game.bot.Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, ops.state().cyclePos);
                        r = rt == null ? null : rt.best(node);
                    }
                    if (r == null) return did;
                    int tanks = ship.atBank() && r.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), r.fuelSpent) : 0;
                    if (tanks > 0) {
                        if (ops.state().players.get(me).aquas - params.economy.reserveAquas < tanks || !RocketKit.loadFuel(ops, "rocket", tanks)) return did;
                        did = true;
                    }
                    return RocketKit.flyTo(ops, ctx, "rocket", r, ship.engine()) != com.hf4all.game.bot.Flight.Outcome.NOT_STARTED || did;
                }, null, null));
            }
        }
        // Hand cards no goal values into Aquas for the last conversions, one a Turn when the Operation is idle.
        if (g.turn.op == null && left <= params.endgame.conversionYears) {
            List<Integer> spare = AquasGoal.spareCards(g, me, ctx);
            if (!spare.isEmpty()) {
                int i = spare.get(0);
                out.add(MacroAction.of("sell " + GameData.get().cards.def(p.hand.get(i)).front().name + " (endgame: cards into Aquas)", this, Cmd.of("ops.sellHand", i)));
            }
        }
        if (left <= 0 && p.stacks.rocket == null && loc != null && StateOps.bankNode(p).equals(loc.node())) {
            String bankKey = BernalStack.homeKey(p) != null ? BernalStack.homeKey(p) : "leo";
            if (bankKey.equals(loc.key())) out.add(MacroAction.of("the Rocket figure on the map (the Crew into a Rocket at the Bank)", this,
                    Cmd.of("actions.transfer", bankKey, "rocket", List.of(loc.idx()), 0, 0)));
        }
        return out;
    }
}
