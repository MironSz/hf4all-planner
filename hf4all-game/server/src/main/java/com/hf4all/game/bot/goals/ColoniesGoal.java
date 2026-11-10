package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.ColonyLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Site;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A Colony on each of our Factories (BOT-KONCEPCJA-3, section 3, layer 1; v2's Colony trip of the endgame): 1 VP and the Site's
 * bonus (Submarine +2, Astrobiology +1) each. A Crew founding one is decommissioned (G3), so the Crew's trip waits for the last
 * {@code colonies.years}, or earlier while nothing else is left for the Crew to do; a Human Colonist of ours may found one any time.
 * <pre>
 *   importance = colonies.priority x min(1, (colonies.years - yearsLeft + 1) / colonies.years)     (0 before the window;
 *                at least colonies.priority x colonies.idleShare while the Crew has nothing else to do)
 *   distance   = Σ over the bare Factories vp(Colony VP x the shares of its stages left)      (colonies.stageShare)
 *                atSite: a founder stands there (the Colony leaf is ready), founded: the Colony stands
 * </pre>
 * Coarse (BOT-KONCEPCJA-3, section 2): the Crew's trip is the transport's to price.
 * Boosts: {@code colony[site]} on each bare Factory (the leaf takes our Crew or a Human Colonist standing there) and the transport
 * of the Crew ({@code transport[cargo=crew]}) to the nearest one.
 */
public final class ColoniesGoal implements Goal {

    public static final String ID = "colonies";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public ColoniesGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }
    @Override public Set<String> boostsTo() { return Set.of(ColonyLeaf.NAME, TransportGoal.NAME, GlitchRepairGoal.ID); }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    @Override public boolean active(GameState g, int me) {
        return !bareFactories(g, me).isEmpty() && (crewWindow(g) || (homesteadable(g, me) && params.colonies.idleShare > 0) || colonistFounder(g, me));
    }

    /** The Crew may found Colonies: the last {@code colonies.years}, or earlier while it has nothing else to do. */
    private boolean crewWindow(GameState g) { return yearsLeft(g) <= params.colonies.years || (crewIdle && params.colonies.idleShare > 0); }

    @Override public double importance(GameState g, int me) {
        if (!crewWindow(g) && colonistFounder(g, me)) return params.colonies.priority; // change 188: a Colonist's Colony (the only one before the window) costs no Crew and no Operation
        int y = params.colonies.years;
        double share = (y - yearsLeft(g) + 1) / (double) Math.max(1, y);
        return params.colonies.priority * Math.min(1.0, crewIdle || homesteadable(g, me) ? Math.max(share, params.colonies.idleShare) : share);
    }

    /**
     * Change 172 (expansion-03, gap 4 of bot-blind-spots-01): Homesteading (2A4) is possible now - a Black-Side card in our Bank, a Colonist
     * to give up, a bare Factory of ours. No founder flies: the Colony costs an Operation, the card back to its deck and the Colonist (refilled
     * by exomigration), so the goal works before the Crew's window too, at the idle share (the loop's games ended with about 1.7 Factories
     * without a Colony per seat; ColonyLeaf could homestead, but no goal asked {@code homestead=yes}).
     */
    static boolean homesteadable(GameState g, int me) {
        if (!StateOps.hasModule(g, "m2")) return false;
        Colonists.HomesteadInfo h = Colonists.homesteadInfo(g, g.players.get(me));
        return !h.cards.isEmpty() && !h.colonists.isEmpty() && !h.sites.isEmpty();
    }

    /**
     * Change 188 (colonists-01): a Human Colonist of ours stands on a bare Factory of ours (it rode there with the factory kit, change 186). Its
     * Colony is a free action (G3) that loses neither the Crew nor a Colonist - one exomigrates to the Bank at once (2A6), with a delegate - so
     * the goal works any year, not only in the last {@code colonies.years}.
     */
    /**
     * The Sites a Human Colonist of ours stands on that is a bare Factory of ours, where that Colonist founds the Colony now (change 189,
     * {@link ColonistUse#founds}: the Colony is worth more than keeping the Colonist).
     */
    static Set<String> founderSites(GameState g, int me, BotParams params) {
        Set<String> out = new java.util.LinkedHashSet<>();
        if (!StateOps.hasModule(g, "m2")) return out;
        com.hf4all.game.model.Player p = g.players.get(me);
        List<String> bare = bareFactories(g, me);
        for (com.hf4all.game.engine.Colonists.Held h : com.hf4all.game.engine.Colonists.inPlay(p)) {
            String node = StateOps.stackNode(p, h.key());
            if (com.hf4all.game.engine.Colonists.isHuman(g, h.card()) && bare.contains(node) && ColonistUse.founds(g, me, h.card(), node, params)) out.add(node);
        }
        return out;
    }

    private boolean colonistFounder(GameState g, int me) { return !founderSites(g, me, params).isEmpty(); }

    /** Read at the Bank on every real Turn and kept while the Crew flies: a target seen on the way does not turn the founder back. */
    private boolean crewIdle;

    @Override public void realTurn(GameState g, int me) {
        if (FactoryNetworkGoal.crewAtBankNode(g, me)) crewIdle = nothingElseForTheCrew(g, me);
    }

    /** No Home Bernal to build, no Factory to pursue, no glory or Claim in reach: founding a Colony (it leaves the Rocket on the Site) costs nothing. */
    private boolean nothingElseForTheCrew(GameState g, int me) {
        if (ctx == null) return false;
        for (Goal goal : ctx.goals()) {
            if (goal instanceof HomeBernalGoal hb && hb.active(g, me)) return false;
            if (goal instanceof FactoryNetworkGoal fg && fg.active(g, me) && fg.pursuing(g, me)) return false;
        }
        return true;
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

    /** The Turns of the Crew's flight to Site {@code node} (0 when it stands there), or -1 when it cannot get there now. */
    int crewTurnsTo(GameState g, int me, String node) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null) return -1;
        if (node.equals(loc.node())) return 0;
        RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
        if (ship == null) return -1;
        RoutePlan m = ctx == null ? null : ctx.remembered(ship.key(), ship.node(), ship.fuelSteps(), g.cyclePos, node);
        if (m != null) return m.turns; // the trip in progress
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.factoryNetwork.maxFuelTanks) : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        RoutePlan r = rt == null ? null : RoutePrice.of(g, me, ctx, ship, params).best(rt, node);
        return r == null ? -1 : r.turns;
    }

    @Override public double distance(GameState g, int me) {
        double d = 0;
        boolean window = crewWindow(g);
        Set<String> founders = window ? Set.of() : founderSites(g, me, params);
        for (String id : bareFactories(g, me)) {
            if (!window && !founders.contains(id) && !homesteadable(g, me)) continue; // change 188: before the window the goal is the Colonists' Colonies (and Homesteading) only
            boolean founder = new ColonyLeaf(java.util.Map.of("site", id, "homestead", "yes"), params).distance(g, me) == 0; // change 172: Homesteading founds too
            d += cur.vp(colonyVp(id) * ((founder ? 0 : params.colonies.stage("atSite")) + params.colonies.stage("founded")));
        }
        return d;
    }

    /**
     * Change 174 (expansion-03): in the Colonies' window, with no Black-Side card in our Bank to homestead with, the Rocket left away without
     * the Crew (on a Factory it brought a kit to) brings its Black-Side cards home. The factory network asks it home only while it is active,
     * and below {@code factoryNetwork.minYearsLeft} it is not: the loop's Rockets ended the games on far Factories with their ET-made cards
     * (g25 P0 Y60-Y84 on #1149 with CB058 and CG113, a bare Factory at Mars).
     */
    private Boost blackSideHome(GameState g, int me) {
        if (yearsLeft(g) > params.colonies.years || !StateOps.hasModule(g, "m2") || StateOps.hasMoved(g, "rocket")) return null;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || StateOps.atBank(p, r.node)) return null;
        if (r.cards.stream().anyMatch(c -> c.crew != null)) return null; // the Crew aboard: it founds the Colony itself (the transport above)
        if (r.cards.stream().noneMatch(c -> "b".equals(c.side) && !Colonists.isColonist(c))) return null;
        if (!Colonists.homesteadInfo(g, p).cards.isEmpty()) return null; // a card to homestead with is home already
        if (RocketKit.shipOf(g, me, "rocket", ctx) == null) return null;
        return Asks.transport(this, params, TransportGoal.args("ship", "rocket", StateOps.bankNode(p), null), null,
                "the Rocket home from " + GameData.get().map.name(r.node) + " with its Black-Side cards, to homestead");
    }

    @Override public String status(GameState g, int me) { return bareFactories(g, me).size() + " Factories without a Colony" + String.format(java.util.Locale.ROOT, " (distance %.2f)", distance(g, me)); }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>(Glitches.boost(g, me, this, params, "rocket"));
        if (g.current != me || g.move != null || g.pending != null) return out;
        List<String> bare = bareFactories(g, me);
        if (!crewWindow(g)) { // change 188: before the Crew's window only the Colonists found Colonies (change 189: where it pays) or Homesteading (change 172), never the Crew
            boolean hs = homesteadable(g, me);
            Set<String> at = new java.util.LinkedHashSet<>(founderSites(g, me, params));
            if (hs) at.addAll(bare);
            for (String id : at) out.add(Asks.colonistColony(this, params, id, hs, "build a Colony at " + GameData.get().map.name(id) + (hs ? " with a Colonist or by Homesteading" : " with a Colonist")));
            return out;
        }
        for (String id : bare) out.add(Asks.colonyOrHomestead(this, params, id, "build a Colony at " + GameData.get().map.name(id))); // change 172: or homestead it
        Boost home = blackSideHome(g, me);
        if (home != null) out.add(home);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        String best = null;
        int bestT = Integer.MAX_VALUE;
        for (String id : bare) { int t = crewTurnsTo(g, me, id); if (t > 0 && t < bestT) { bestT = t; best = id; } }
        boolean crewTrip = yearsLeft(g) <= params.colonies.years || crewIdle; // change 172: active only for Homesteading, the Crew is not sent
        if (crewTrip && loc != null && best != null && !bare.contains(loc.node()) && !StateOps.hasMoved(g, "rocket") && ColonyLeaf.crewMayFound(g, me)) // change 194: not before the parade
            out.add(Asks.transport(this, params, TransportGoal.args("crew", "rocket", best, null), null, "fly the Crew to " + GameData.get().map.name(best) + " for a Colony"));
        return out;
    }
}
