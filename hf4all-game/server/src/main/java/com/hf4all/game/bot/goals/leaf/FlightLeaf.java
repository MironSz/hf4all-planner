package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BeltRisk;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.FreeActions;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.goals.FlareShelter;
import com.hf4all.game.bot.goals.HomeBernalGoal;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.bot.goals.RoutePrice;
import com.hf4all.game.bot.goals.WriteOff;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * A flight, the leaf {@code flight[stack=KEY, to=NODE|bank, back=any-bank|none, route=fast|safe]} (BOT-KONCEPCJA-3,
 * section 3): the next leg of a route of our stack {@code KEY} ({@code rocket}: the Crew's Rocket, assembled at the Bank when
 * the Crew is not aboard yet) to {@code NODE} or to any Bank. The route is the booster's ({@link Plan} as the boost's payload:
 * its own route choice, belt risk and engines, with the steps before the flight), else the remembered rest of the flight in
 * progress ({@link GoalContext#remembered}), else the leaf's own search: the safest-fastest route with the fuel aboard (and at
 * the Bank {@code factoryNetwork.maxFuelTanks} tanks), never one past {@code risk} (a boost parameter: the largest probability that
 * a Belt Roll takes a card), and with {@code back=any-bank} only to a destination from which the fuel left reaches a Bank (never
 * strand a ship). FINAO pays every Hazard; the rest of the route is remembered after a leg; a Glitch is repaired where a Human
 * arrives, the glory chit taken where the Crew lands first. A leg whose destination is not the remembered route's carries the
 * evidence {@link GoalPlanner#EV_ROUTE_SWITCH} ({@link #routeSwitch}): the planner charges the trip the change throws away.
 * <pre>
 *   distance = turns(route) + aquas(tanks + FINAO x Hazards) + riskWeight x P(belt loss) x write-off(stack)
 *              0 at the destination; without a route the write-off of the stack ({@link WriteOff#cost}), or
 *              turns(planner.horizon) for the Crew's Rocket not assembled yet
 * </pre>
 */
public final class FlightLeaf extends Leaf {

    public static final String NAME = "flight";
    /** The {@code to} of a flight to any Bank (the Home Bernal or LEO). */
    public static final String BANK = "bank";

    /**
     * The booster's plan: the route from where the craft stands (null: the leaf's own route, searched after the steps before the
     * flight), the card uid of the engine each leg activates by {@code RoutePlan.Leg.engine} (null: the stack's best engine after
     * those steps), the water tanks loaded at the Bank first, and the steps before the flight: the cards assembled into the Crew's
     * Rocket (null: none), water FTs bought as cargo at the Bank, the Crew boarding the stack in LEO (its triangle coasts a belt),
     * the Rocket assembled without the Crew ({@code leaveCrew}).
     */
    public record Plan(RoutePlan route, List<Integer> uids, int tanks, Predicate<CardInst> assemble, int fts, boolean boardCrew, boolean leaveCrew) {
        public Plan(RoutePlan route, List<Integer> uids, int tanks, Predicate<CardInst> assemble, int fts, boolean boardCrew) { this(route, uids, tanks, assemble, fts, boardCrew, false); }

        /** A route as it is: no steps before it. */
        public static Plan of(RoutePlan route) { return new Plan(route, null, 0, null, 0, false); }

        /** The route with the tanks loaded at the Bank and the Crew's Rocket assembled first (the Crew alone when {@code assemble} accepts no card). */
        public static Plan of(RoutePlan route, int tanks, Predicate<CardInst> assemble) { return new Plan(route, null, tanks, assemble, 0, false); }

        /** The leaf's own route after these steps. */
        public static Plan after(Predicate<CardInst> assemble, int fts) { return new Plan(null, null, 0, assemble, fts, false); }

        /** This plan with the Rocket flying without the Crew, or with it. */
        public Plan leaving(boolean leave) { return new Plan(route, uids, tanks, assemble, fts, boardCrew, leave); }

        Plan withRoute(RoutePlan r, int t) { return new Plan(r, null, t, assemble, fts, boardCrew, leaveCrew); }
    }

    public FlightLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) {
        return factory(NAME, p -> {
            Map<String, String> id = new LinkedHashMap<>(p);
            id.remove("risk");
            return id;
        }, p -> new FlightLeaf(p, params));
    }

    /** The flight parameters ({@code back} null: none given). */
    public static Map<String, String> args(String stack, String to, String back) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("stack", stack);
        m.put("to", to);
        if (back != null) m.put("back", back);
        return m;
    }

    private String key() { return arg("stack", "rocket"); }

    private String to() { return arg("to", BANK); }

    /** The flights of one stack are alternatives: a leg serves one destination, however many it also nears. */
    @Override public String alternatives() { return NAME + ":" + key(); }

    /** Where the craft stands: the stack, or for the Crew's Rocket not assembled yet the Crew's Space; null when neither. */
    public static String craftNode(GameState g, int me, String key) { return craftNode(g, me, key, null); }

    /**
     * {@link #craftNode(GameState, int, String)} for the flight of plan {@code given}: a Rocket it assembles without the Crew ({@code leaveCrew}) is assembled
     * at the Bank, wherever the Crew stands. Seed 41 P0 Y19-Y84, 2026-11-06: the Crew aboard the Bernal at 91 one generator short, the crewless
     * ferry from LEO to 91 read the Rocket at the Crew's Space, "there" already, and was never flown; the Home Bernal never anchored.
     */
    public static String craftNode(GameState g, int me, String key, Plan given) {
        Stack s = g.players.get(me).stacks.get(key);
        if (s == null && "rocket".equals(key) && given != null && given.leaveCrew()) return StateOps.bankNode(g.players.get(me));
        if (s != null) return s.node;
        if (!"rocket".equals(key)) return null;
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (RocketKit.inOutpost(loc)) return StateOps.bankNode(g.players.get(me)); // a relief Rocket is assembled at the Bank (section 9)
        return loc == null ? null : loc.node();
    }

    private static boolean arrived(GameState g, int me, String node, String to) {
        if (node == null) return false;
        return BANK.equals(to) ? StateOps.atBank(g.players.get(me), node) : to.equals(node);
    }

    /** Where this leaf's craft stands, for its booster's plan ({@link #craftNode(GameState, int, String, Plan)}). */
    private String node(GameState g, int me) { return craftNode(g, me, key(), payload(Plan.class)); }

    @Override public boolean active(GameState g, int me) { return node(g, me) != null; }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        return arrived(g, me, craftNode(g, me, p.getOrDefault("stack", "rocket"), payload(Plan.class)), p.getOrDefault("to", BANK));
    }

    @Override public boolean satisfiedBy(GameState g, int me, com.hf4all.game.bot.Boost b) {
        Plan plan = b.payload() instanceof Plan x ? x : payload(Plan.class);
        return arrived(g, me, craftNode(g, me, b.params().getOrDefault("stack", "rocket"), plan), b.params().getOrDefault("to", BANK));
    }

    /* ---------------------------------------------------------------- the route */

    /**
     * The plan from the craft's Space: the booster's when its route starts there, else the booster's steps before the flight with
     * the remembered route or the leaf's own search; null without a route.
     */
    Plan plan(GameState g, int me) {
        String node = node(g, me);
        if (node == null) return null;
        Plan given = payload(Plan.class);
        if (given != null && given.route() != null && node.equals(given.route().start) && !aeroClosed(g, me, given.route())) return given;
        Predicate<CardInst> assemble = willAssemble(g, me);
        Plan steps = given != null ? given : (crewToAssemble(g, me) ? Plan.after(assemble != null ? assemble : c -> false, 0) : Plan.of(null));
        Plan own = own(g, me);
        return own == null ? null : steps.withRoute(own.route(), own.tanks());
    }

    /**
     * The Crew's Rocket with the Crew not aboard yet: it is assembled at the Bank (the Crew alone) before the flight. A Rocket away
     * from the Crew flies without it.
     */
    private boolean crewToAssemble(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (!"rocket".equals(key()) || loc == null || "rocket".equals(loc.key()) || RocketKit.inOutpost(loc)) return false;
        Stack r = g.players.get(me).stacks.rocket;
        return r == null || r.node.equals(loc.node());
    }

    /** Change 232 (colonists-02, HUB-03): route {@code r} enters an aerobrake hazard and the craft carries a Colonist that may not (2C4). */
    private boolean aeroClosed(GameState g, int me, RoutePlan r) {
        if (!RocketKit.entersAero(r)) return false;
        RocketKit.Ship ship = ship(g, me);
        return ship != null && ship.noAero();
    }

    /** The remembered route of the craft, else the leaf's own search (memoised by the position); null without a route. */
    private Plan own(GameState g, int me) {
        RocketKit.Ship ship = ship(g, me);
        if (ship == null) return null;
        String dest = BANK.equals(to()) ? null : to();
        RoutePlan m = ctx == null || ship.key() == null ? null : ctx.remembered(ship.key(), ship.node(), ship.fuelSteps(), GoalContext.cardsOf(g.players.get(me).stacks.get(ship.key())), g.cyclePos, dest, false);
        if (m != null && ship.noAero() && RocketKit.entersAero(m)) m = null; // change 232: remembered before a Colonist that may not aerobrake boarded
        if (m != null && (dest != null || StateOps.atBank(g.players.get(me), m.end))) return Plan.of(m);
        return searched(g, me, ship);
    }

    /** The leaf's own search for this craft, memoised by the position and the craft (a Rocket the booster's plan assembles is not the Crew's alone). */
    private Plan searched(GameState g, int me, RocketKit.Ship ship) {
        return memo(List.of("flightPlan", id(), RocketKit.stateKey(g, me), g.cyclePos, ship.dry(), ship.engines().stream().map(Engines.Handle::spec).toList()), (gg, pi) -> search(gg, pi, ship), g, me);
    }

    /** The craft as the route search sees it: the Rocket as it will be assembled at the Bank ({@link #willAssemble}), else as the Crew alone would. */
    private RocketKit.Ship ship(GameState g, int me) {
        Predicate<CardInst> assemble = willAssemble(g, me);
        if (assemble != null) {
            Plan given = payload(Plan.class);
            RocketKit.Ship s = RocketKit.assembled(g, me, assemble, given != null && given.leaveCrew(), ctx);
            if (s != null) return s;
        }
        if (crewToAssemble(g, me) || ("rocket".equals(key()) && g.players.get(me).stacks.rocket == null)) return RocketKit.crewShip(g, me, ctx);
        return RocketKit.shipOf(g, me, key(), ctx);
    }

    /**
     * What goes into the Rocket before it leaves the Bank: the booster's plan says, else the Crew at the Bank takes the best ship on the map
     * ({@link RocketKit#crewKit}); null away from the Bank, for another stack, or with the Crew elsewhere and no plan.
     */
    private Predicate<CardInst> willAssemble(GameState g, int me) {
        if (!"rocket".equals(key())) return null;
        String bank = StateOps.bankNode(g.players.get(me));
        Stack r = g.players.get(me).stacks.rocket;
        if (r != null && !r.node.equals(bank)) return null;
        Plan given = payload(Plan.class);
        if (given != null && given.assemble() != null) return given.assemble();
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        return loc != null && bank.equals(loc.node()) ? RocketKit.crewKit(g, me, ctx) : null;
    }

    /** The cards {@link #willAssemble} puts into the Rocket: at risk on the route like those aboard. */
    private List<CardInst> toAssemble(GameState g, int me) {
        Predicate<CardInst> assemble = willAssemble(g, me);
        return assemble == null ? List.of() : RocketKit.assembledCards(g, me, assemble);
    }

    /** The leaf's own route: see the class comment. */
    private Plan search(GameState g, int me, RocketKit.Ship ship) {
        Player p = g.players.get(me);
        if (BANK.equals(to())) {
            RoutePlan back = RocketKit.returnHome(g, me, ctx, ship);
            return back == null ? null : Plan.of(back);
        }
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.factoryNetwork.maxFuelTanks) : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        if (rt == null) return null;
        List<CardInst> cards = new ArrayList<>(p.stacks.get(key()) == null ? List.of() : p.stacks.get(key()).cards);
        List<CardInst> assembled = toAssemble(g, me);
        for (CardInst c : assembled) if (!cards.contains(c)) cards.add(c);
        double maxP = Double.parseDouble(boostArg("risk", "1"));
        java.util.Comparator<RoutePlan> order = BernalStack.isKey(key()) ? Routes.SAFEST_FASTEST : RoutePrice.of(g, me, ctx, ship, params).with(assembled).order();
        RoutePlan best = null;
        for (RoutePlan r : rt.all(to())) {
            if (BeltRisk.pFailOfWorst(cards, r.worstBelt) > maxP) continue;
            if (!RocketKit.landsSafely(g, me, ship, r, params)) continue; // a landing below the liftoff reserve is refused (7 P1 Y36-Y39: a 1-Turn route no leg could fly)
            if ("any-bank".equals(arg("back", null)) && !StateOps.atBank(p, to()) && !wayBack(g, me, ship, r)) continue;
            if (best == null || order.compare(r, best) < 0) best = r;
        }
        if (best == null) return null;
        int tanks = ship.atBank() && best.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), best.fuelSpent) : 0;
        return Plan.of(best, tanks, null);
    }

    /** A boost parameter outside the identity (the first boost that has it), else {@code dflt}. */
    private String boostArg(String key, String dflt) {
        for (var b : incoming) if (b.params().containsKey(key)) return b.params().get(key);
        return dflt;
    }

    /** From the end of {@code out}, does the fuel left take the craft to a Bank? */
    private boolean wayBack(GameState g, int me, RocketKit.Ship ship, RoutePlan out) {
        Routes home = RocketKit.routes(ctx, ship, out.end, out.fuelLeft, g.cyclePos + out.turns);
        if (home == null) return false;
        Player p = g.players.get(me);
        return home.best(StateOps.bankNode(p)) != null;
    }

    @Override public double distance(GameState g, int me) {
        String node = node(g, me);
        if (node == null || arrived(g, me, node, to())) return 0;
        return priced(g, me, plan(g, me));
    }

    /**
     * The cheapest way on from where the craft stands: the smaller of {@link #distance} (the booster's or the remembered route) and
     * the leaf's own fresh search from there, so a leg along a remembered route is measured as a leg anywhere else is (7 P2 Y37-Y42:
     * the rest of the remembered route priced a Turn more than a fresh search after a leg the other way, and the kit went to and
     * fro).
     */
    public double bestDistance(GameState g, int me) {
        String node = node(g, me);
        if (node == null || arrived(g, me, node, to())) return 0;
        double d = distance(g, me);
        if (underway(g, me) != null) return d; // the flight continues on its remembered route: no fresh search (2026-11-04; the route-switch penalty guards the to-and-fro)
        RocketKit.Ship ship = ship(g, me);
        Plan fresh = ship == null ? null : searched(g, me, ship);
        return fresh == null ? d : Math.min(d, priced(g, me, fresh));
    }

    /**
     * The flight under way: the remembered rest of the route for this stack, stored in this very season with the cards it holds now and whose
     * destination is still open ({@link #stillOpen}); null otherwise (a changed stack, another season, a destination taken: the fresh search decides).
     */
    public RoutePlan underway(GameState g, int me) {
        Stack s = g.players.get(me).stacks.get(key());
        if (ctx == null || s == null) return null;
        String dest = BANK.equals(to()) ? null : to();
        RoutePlan m = ctx.remembered(key(), s.node, FuelTrack.fuelSteps(s.fuel), GoalContext.cardsOf(s), g.cyclePos, dest, true);
        if (m == null || !stillOpen(g, me, m.end)) return null;
        return dest != null || StateOps.atBank(g.players.get(me), m.end) ? m : null;
    }

    /**
     * {@code turns(the route's price, RoutePrice) + aquas(FTs as cargo)} of a plan; a Bernal Stack's, as a stack that flies once:
     * {@code turns(route) + aquas(tanks + FTs + FINAO) + belt risk}; the write-off without one.
     */
    public double priced(GameState g, int me, Plan pl) {
        Stack s = g.players.get(me).stacks.get(key());
        if (pl == null) return s == null ? cur.turns(params.planner.horizon) : WriteOff.cost(g, me, key(), cur, params);
        RoutePlan r = pl.route();
        RocketKit.Ship ship = BernalStack.isKey(key()) ? null : ship(g, me);
        if (ship != null) return cur.turns(RoutePrice.of(g, me, ctx, ship, params).with(toAssemble(g, me)).turns(r)) + cur.aquas(pl.fts());
        double risk = s == null ? 0 : params.planner.riskWeight * beltLoss(g, me, r);
        return cur.turns(r.turns) + cur.aquas(pl.tanks() + pl.fts() + r.hazards * Actions.finaoCost(g, g.players.get(me))) + risk;
    }

    /** The expected loss on the route's belts: a Bernal Stack's roll by roll (a support is ferried, {@link HomeBernalGoal#beltLoss}), any other stack's write-off. */
    private double beltLoss(GameState g, int me, RoutePlan r) {
        if (BernalStack.isKey(key()) && ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof HomeBernalGoal hb) return hb.expectedBeltLoss(g, me, key(), r);
        return BeltRisk.pFailOfWorst(g.players.get(me).stacks.get(key()).cards, r.worstBelt) * WriteOff.cost(g, me, key(), cur, params);
    }

    /**
     * The Aquas the flight takes from the purse on its way ({@code tanks + FTs + FINAO x Hazards} of the route from where the craft
     * stands), 0 at the destination or without a route.
     */
    public int aquasNeeded(GameState g, int me) {
        String node = node(g, me);
        if (node == null || arrived(g, me, node, to())) return 0;
        Plan pl = plan(g, me);
        return pl == null ? 0 : pl.tanks() + pl.fts() + pl.route().hazards * Actions.finaoCost(g, g.players.get(me));
    }

    /** A route from where the craft stands (the booster's, the remembered one or the leaf's own); false at the destination too. */
    public boolean routed(GameState g, int me) {
        String node = node(g, me);
        return node != null && !arrived(g, me, node, to()) && plan(g, me) != null;
    }

    @Override public String status(GameState g, int me) {
        Plan pl = plan(g, me);
        return "the " + key() + " to " + to() + (pl == null ? ": no route" : ": " + pl.route().turns + " Turns");
    }

    /* ---------------------------------------------------------------- the leg */

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        String key = key();
        if (!ourTurn(g, me) || StateOps.hasMoved(g, key)) return out;
        // Change 161: the Rocket is the relief ship while the Crew waits in a parked Outpost for its rescue: it flies there first.
        String relief = "rocket".equals(key) ? com.hf4all.game.bot.goals.StuckShipGoal.reliefDue(g, me, ctx) : null;
        if (relief != null && !relief.equals(to())) return out;
        Plan pl = plan(g, me);
        if (pl == null || pl.route().movingLegs().isEmpty()) return out;
        if (flareVeto(g, me, pl)) return out;
        Plan shelter = shelter(g, me, pl);
        String dest = BANK.equals(to()) ? "a Bank" : GameData.get().map.name(to());
        out.add(action(g, me, pl, label("fly the " + key + " to " + dest), true));
        if (shelter != null)
            out.add(action(g, me, shelter, label("fly the " + key + " to " + dest) + ", this Turn to the flare shelter " + GameData.get().map.name(shelter.route().end), false));
        return tagAll(out);
    }

    /**
     * The flight action of plan {@code pl}, labelled {@code text}; {@code switchPriced}: a leg off the remembered route pays the route change ({@link #routeSwitch}) - not
     * a stop in a flare shelter, which the trip goes on from.
     */
    private MacroAction action(GameState g, int me, Plan pl, String text, boolean switchPriced) {
        String key = key();
        String from = pl.route().start;
        Plan given = payload(Plan.class);
        List<Integer> planned = cards(g, me, key);
        String end = pl.route().end;
        boolean openWhenPlanned = g.sites.get(end) == null || !g.sites.get(end).busted;
        String to = to();
        boolean homeOrbit = BernalStack.isKey(key) && to != null && BernalStack.isHomeOrbit(to);
        boolean freeWhenPlanned = homeOrbit && !com.hf4all.game.bot.goals.HomeRoutes.taken(g, to, me);
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put(GoalPlanner.EV_FLIGHT_STACK, key);
        ev.put(GoalPlanner.EV_FLIGHT_TO, endNow(pl.route()));
        Map<String, Object> sw = switchPriced ? routeSwitch(g, me, pl) : null;
        if (sw != null) ev.putAll(sw);
        return new MacroAction(text, this, ops -> fly(ops, pl), (gg, pi) -> {
            if (!from.equals(craftNode(gg, pi, key, given))) return "the " + key + " is not at " + from;
            if (StateOps.hasMoved(gg, key)) return "the " + key + " moved this Turn";
            // Change 90: a plan stored Turns ago flew on the fuel of its simulation (seed 85 P1 Y61, 2026-11-08: the plan's ISRU refuels at
            // 422 gave more than the real ones, the kit left the Bank with 1 fuel step on a 3-Turn route and stood at Hohmann #72 for years).
            Stack fs = gg.players.get(pi).stacks.get(key);
            boolean tanksFirst = fs != null && pl.tanks() > 0 && RocketKit.sellsFuel(gg.players.get(pi), fs.node); // the leg loads them (fly)
            if (fs != null && !tanksFirst && FuelTrack.fuelSteps(fs.fuel) < pl.route().fuelSpent) return "the " + key + " holds " + FuelTrack.fuelSteps(fs.fuel) + " fuel steps, the route spends " + pl.route().fuelSpent;
            // The plan's prospect won in the simulation; the real one may have Busted the Site this flight was for.
            if (openWhenPlanned && gg.sites.get(end) != null && gg.sites.get(end).busted) return GameData.get().map.name(end) + " went Bust";
            // The Home Orbit the Bernal flies to was free when planned; a rival's Bernal may have reached it since (seed 31 P0 Y14, 2026-11-06:
            // the stored flight to L1 #91 went on after the rival's Bernal arrived there, the tank emptied, the Bernal was written off).
            if (freeWhenPlanned && com.hf4all.game.bot.goals.HomeRoutes.taken(gg, to, pi)) return "the Home Orbit " + to + " is taken";
            // A plan stored Turns ago names the cards of the simulation: the stack must still hold the cards it was planned for.
            return planned.equals(cards(gg, pi, key)) ? null : "the " + key + " holds other cards than the route was planned for";
        }, ev);
    }

    /**
     * sim-vs-real 04: before a red-season Event Roll, a leg that would end in open space with cards a Solar Flare could take has an
     * alternative - this Turn's leg to the cheapest Space that shelters the stack ({@link FlareShelter#sheltered}: a Site, LEO, a planetary
     * belt, our Anchored Bernal), landing safely; the trip goes on from there next Turn. The planner weighs the two: the flare at the end of
     * this Turn is in the route price of a stack that has flown ({@code RoutePrice.flareNow}). Null when no flare comes, the leg ends
     * sheltered or nothing a flare could take is aboard, or no shelter is a Turn away. Seed 92919 g16 P0 Y33: from Hohmann #443 (0 fuel)
     * the leg ended at Hohmann #441, the Solar Flare took the radiator and the robonaut, the kit was written off; Elst-Pizarro, a Site,
     * was three free Spaces back.
     */
    private Plan shelter(GameState g, int me, Plan pl) {
        if (!FlareShelter.flareComing(g, me)) return null;
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key());
        List<CardInst> aboard = flown(g, me);
        if (aboard.isEmpty()) return null;
        String end = endNow(pl.route());
        if (FlareShelter.sheltered(p, end) || FlareShelter.exposed(p, aboard, end, params.flare.safeRad) == 0) return null;
        RocketKit.Ship ship = s != null ? RocketKit.shipOf(g, me, key(), ctx) : ship(g, me);
        if (ship == null) return null;
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos);
        if (rt == null) return null;
        java.util.Comparator<RoutePlan> order = RoutePrice.of(g, me, ctx, ship, params).order();
        RoutePlan best = null;
        for (String node : rt.reachable()) {
            if (node.equals(ship.node()) || !FlareShelter.sheltered(p, node)) continue;
            for (RoutePlan r : rt.all(node)) {
                if (r.turns != 1 || BeltRisk.pFailOfWorst(aboard, r.worstBelt) > 0 || !RocketKit.landsSafely(g, me, ship, r, params)) continue;
                if (best == null || order.compare(r, best) < 0) best = r;
            }
        }
        return best == null ? null : Plan.of(best);
    }

    /**
     * The evidence of a route change ({@link GoalPlanner#EV_ROUTE_SWITCH}): the plan's destination is not the remembered route's
     * ({@link GoalContext#remembered}) while that destination is still open (a Site neither claimed by another nor busted) - the Turns
     * the change throws away, {@code max(planner.routeSwitchTurns, legs flown since the Bank + the Turns the remembered route had left)}.
     * Null for a flight on its route, from a Bank, or without a remembered route (one the engine refused is forgotten, {@link #leg}).
     */
    /** Change 157: the years without a leg after which a remembered route counts as abandoned (no route-switch penalty). */
    public static final int ROUTE_ABANDONED_YEARS = 2;

    Map<String, Object> routeSwitch(GameState g, int me, Plan pl) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key());
        if (ctx == null || s == null || pl == null || pl.route() == null || StateOps.atBank(p, s.node)) return null;
        RoutePlan mem = ctx.remembered(key(), s.node, FuelTrack.fuelSteps(s.fuel), g.cyclePos, null);
        if (mem == null || mem.end.equals(pl.route().end) || !stillOpen(g, me, mem.end)) return null;
        // change 157: a route the stack has not flown on for ROUTE_ABANDONED_YEARS is abandoned already, its change throws nothing away
        // (seed 131 fix140 P0 Y63-Y67: the remembered rest to a weak pickup at Mars scored -0.001 and was not flown, the flight home paid -0.27)
        int idle = ctx.yearsSinceLeg(key(), g.year);
        if (idle >= ROUTE_ABANDONED_YEARS) return null;
        int turns = Math.max(params.planner.routeSwitchTurns, ctx.legsFlown(key()) + mem.turns);
        return turns > 0 ? Map.of(GoalPlanner.EV_ROUTE_SWITCH, turns) : null;
    }

    /** Is a remembered destination still worth reaching: a Site neither claimed by another nor busted (any other Space is). */
    private static boolean stillOpen(GameState g, int me, String node) {
        com.hf4all.game.model.Site site = g.sites.get(node);
        return site == null || (!site.busted && (site.claim == null || site.claim == me));
    }

    /**
     * The flare shelter (v2's flare goal as a veto, {@link FlareShelter}): before a red Event Roll no leg leaves a sheltered stack
     * in open space with cards a flare could take. Change 277 (sim-vs-real-12, OPN-05): the stack as it flies ({@link #flown}) - a Rocket
     * the leg assembles first is vetoed as one aboard is. Seed 82438 g79 P1 Y33 (red, a flare Event Roll next): the kit in our Anchored
     * Bernal at L1 #80, immune there (2B3f), was assembled into a new Rocket and flown to Hohmann #86; with no Rocket on the map the veto
     * read nothing aboard, the Y34 Solar Flare (severity 6) took the whole kit and the first Factory came Y42.
     */
    private boolean flareVeto(GameState g, int me, Plan pl) {
        if (!FlareShelter.flareComing(g, me)) return false;
        Player p = g.players.get(me);
        String from = node(g, me);
        List<CardInst> aboard = flown(g, me);
        if (from == null || aboard.isEmpty()) return false;
        String end = endNow(pl.route());
        return FlareShelter.sheltered(p, from) && FlareShelter.exposed(p, aboard, end, params.flare.safeRad) > 0;
    }

    /** Where the craft stands at the end of this Turn on route {@code r}: its first leg's end, or its start while the route waits first ({@link RoutePlan#legNow}). */
    private static String endNow(RoutePlan r) {
        RoutePlan.Leg l = r.legNow();
        return l == null ? r.start : l.to();
    }

    /** The cards the leg flies: the stack's and those {@link #willAssemble} puts into the Rocket first (change 277). */
    private List<CardInst> flown(GameState g, int me) {
        Stack s = g.players.get(me).stacks.get(key());
        List<CardInst> cards = new ArrayList<>(s == null ? List.of() : s.cards);
        for (CardInst c : toAssemble(g, me)) if (!cards.contains(c)) cards.add(c);
        return cards;
    }

    /** The uids of the stack's cards other than Crews (the stack the route was planned for), empty without the stack. */
    private static List<Integer> cards(GameState g, int me, String key) {
        Stack s = g.players.get(me).stacks.get(key);
        List<Integer> out = new ArrayList<>();
        if (s != null) for (CardInst c : s.cards) if (c.crew == null) out.add(c.uid);
        return out;
    }

    /**
     * Change 290 (expansion-13, ECO-05): the water FTs stack {@code key} carries as cargo go back to the purse at the Bank (G1; the Bank's FTs
     * are its Aquas) when with them it cannot fly - its Dry Mass over {@link FuelTrack#MAX_DRY_TO_MOVE} (F2a) or no room on the Fuel Strip for
     * the leg's {@code tanks} (F3a). The ship readings (RocketKit, the network's kit ship) see the cards alone. Seed 83235 g78 P1 Y60-Y84: the
     * FuelPump's 6 water FTs (Y51, for the isotope engine) stayed aboard, Dry Mass 28; "fly the kit to Vesta" was refused every Turn ("The
     * Wet Mass chit cannot pass 32", "no ship of the rocket"), the Rocket never left the Bank. Nothing is unloaded away from the Bank or from
     * a stack that flies with its FTs (a ferry of FTs keeps its cargo).
     */
    public static boolean ftsToPurse(GameOps ops, String key, int tanks) {
        Player p = ops.state().players.get(ops.me());
        Stack st = p.stacks.get(key);
        if (st == null || st.fuel == null || st.ftsOr0() <= 0 || !st.node.equals(StateOps.bankNode(p))) return false;
        int over = Math.max(st.fuel.dry - FuelTrack.MAX_DRY_TO_MOVE, FuelTrack.stepToPos(st.fuel.wet).mass() + tanks - FuelTrack.MAX_MASS);
        if (over <= 0) return false;
        int n = st.ftsOr0(); // all of them: the ship readings fly without them
        return ops.exec(Cmd.of("actions.transfer", key, "leo", List.of(), n, 0).labeled(n + " FTs of cargo back to the purse at the Bank: with them the " + key + " cannot fly"));
    }

    /** The steps before the flight, the first leg of the route, the rest remembered, a Glitch repair on arrival. */
    private boolean fly(GameOps ops, Plan pl) {
        int me = ops.me();
        String key = key();
        boolean did = false;
        DecisionLog log = ctx == null ? null : ctx.log();
        StateOps.CrewLoc loc = RocketKit.crew(ops.state(), me);
        Stack s = ops.state().players.get(me).stacks.get(key);
        if (pl.boardCrew() && loc != null && "leo".equals(loc.key()) && s != null && loc.node().equals(s.node)
                && ops.exec(Cmd.of("actions.transfer", "leo", key, List.of(loc.idx()), 0, 0).labeled("the Crew boards the " + key))) did = true;
        Predicate<CardInst> assemble = pl.assemble() != null ? pl.assemble() : willAssemble(ops.state(), me);
        if (assemble == null && crewToAssemble(ops.state(), me)) assemble = c -> false;
        if (assemble != null) {
            boolean aboard = pl.leaveCrew() ? s != null : loc != null && "rocket".equals(loc.key());
            java.util.Set<Integer> wanted = new java.util.HashSet<>();
            for (CardInst c : RocketKit.assembledCards(ops.state(), me, assemble)) if (c.uid != null) wanted.add(c.uid);
            boolean moved = RocketKit.assemble(ops, assemble, pl.leaveCrew());
            if (!aboard && !moved) { ops.refuse("the kit does not assemble and the Crew is not aboard"); return false; }
            // The route was priced with the assembled cards: a refused transfer leaves them at the Bank - do not fly without them.
            // Hand b25 s49002 P1 Y63: "Dry Mass would exceed 32", then "fly the factory kit to Titan" flown by the Crew alone.
            Stack rk = ops.state().players.get(me).stacks.rocket;
            if (rk != null) for (CardInst c : rk.cards) if (c.uid != null) wanted.remove(c.uid);
            // The Rocket's water FTs of cargo weigh on its Dry Mass; the ship readings fly without them (ftsToPurse): to the purse, then again
            // (s49002 P1 Y63-Y70: 13 FTs aboard, the kit's transfer refused at 32 every Turn).
            // The heavy fountains rotated to light as the readings count them (RocketKit.fountainsToLight) make room on the Fuel Strip too.
            boolean freed = false;
            if (!wanted.isEmpty() && rk != null && rk.ftsOr0() > 0 && rk.node.equals(StateOps.bankNode(ops.state().players.get(me)))
                    && ops.exec(Cmd.of("actions.transfer", "rocket", "leo", List.of(), rk.ftsOr0(), 0).labeled(rk.ftsOr0() + " FTs of cargo back to the purse at the Bank: the kit goes aboard"))) freed = true;
            if (!wanted.isEmpty()) { java.util.Set<Integer> all = new java.util.HashSet<>(wanted); if (rk != null) for (CardInst c : rk.cards) if (c.uid != null) all.add(c.uid); freed |= RocketKit.fountainsToLight(ops, all); }
            if (freed) {
                did = true;
                moved |= RocketKit.assemble(ops, assemble, pl.leaveCrew());
                rk = ops.state().players.get(me).stacks.rocket;
                if (rk != null) for (CardInst c : rk.cards) if (c.uid != null) wanted.remove(c.uid);
            }
            if (!wanted.isEmpty()) { if (!did && !moved) ops.refuse(wanted.size() + " card(s) of the assembled Rocket stay at the Bank"); return did || moved; }
            did |= moved;
        }
        if (pl.fts() > 0) {
            Player p = ops.state().players.get(me);
            if (p.aquas - params.economy.reserveAquas < pl.fts()) { if (!did) ops.refuse(pl.fts() + " FTs as cargo, the purse pays " + (p.aquas - params.economy.reserveAquas)); return did; }
            if (!ops.exec(Cmd.of("actions.transfer", "leo", key, List.of(), pl.fts(), 0).labeled(pl.fts() + " FTs as cargo"))) return did;
            did = true;
        }
        did |= ftsToPurse(ops, key, pl.tanks()); // before the leaf's own route: the ship reading flies without them
        Plan go = pl;
        String node = craftNode(ops.state(), me, key, payload(Plan.class));
        if (go.route() == null || !go.route().start.equals(node)) { // the leaf's own route for the craft as it is now
            Plan own = own(ops.state(), me);
            if (own == null || own.route().movingLegs().isEmpty()) { if (!did) ops.refuse("no route of its own from " + node + (go.route() == null ? "" : " (the plan's starts at " + go.route().start + ")")); return did; }
            go = own;
        }
        did |= ftsToPurse(ops, key, go.tanks());
        if (go.tanks() > 0) {
            Player p = ops.state().players.get(me);
            Stack st = p.stacks.get(key);
            if (st == null || !RocketKit.sellsFuel(p, st.node) || p.aquas - params.economy.reserveAquas < go.tanks()) {
                if (log != null && ops.state().sim == null) log.note(ops.state(), me, id() + ": the leg needs " + go.tanks() + " tanks, the Bank pays for " + (p.aquas - params.economy.reserveAquas));
                if (!did) ops.refuse("the leg needs " + go.tanks() + " tanks, the Bank pays for " + (p.aquas - params.economy.reserveAquas));
                return did;
            }
            if (!RocketKit.loadFuel(ops, key, go.tanks())) return did;
            did = true;
        }
        Flight.Outcome o = leg(ops, ctx, key, go);
        if (log != null && ops.state().sim == null) log.note(ops.state(), me, id() + ": flight " + o);
        if (o != Flight.Outcome.NOT_STARTED) {
            did = true;
            FreeActions.glitchRepairs(ops);
            FreeActions.gloryPickup(ops);
        }
        return did;
    }

    /**
     * The first leg of {@code pl} for stack {@code key} with its engine and FINAO in the purse (see {@link Flight}); the rest of the
     * route remembered in {@code ctx} after it, the memory dropped when it does not start.
     */
    public static Flight.Outcome leg(GameOps ops, GoalContext ctx, String key, Plan pl) {
        int me = ops.me();
        GameState g = ops.state();
        Player p = g.players.get(me);
        Stack before = p.stacks.get(key);
        if (before == null) return Flight.Outcome.NOT_STARTED;
        RoutePlan.Leg leg = pl.route().legNow();
        if (leg == null) { // the route waits first (a season gate ahead): a later Turn's leg flown now meets this Turn's season (RoutePlan.legNow)
            ops.refuse("the route of the " + key + " flies from Turn " + pl.route().firstMoveTurn() + ": it waits this Turn");
            return Flight.Outcome.NOT_STARTED;
        }
        Integer uid = pl.uids() != null && leg.engine() >= 0 && leg.engine() < pl.uids().size() ? pl.uids().get(leg.engine()) : null;
        if (uid == null) {
            RocketKit.Ship ship = RocketKit.shipOf(g, me, key, ctx);
            if (ship == null) { ops.refuse("no ship of the " + key); return Flight.Outcome.NOT_STARTED; }
            uid = ship.engineOf(pl.route(), leg).uid();
        }
        DecisionLog log = ctx == null ? null : ctx.log();
        if (leg.hazards() * Actions.finaoCost(g, p) > Actions.finaoPurse(g, p)) {
            if (log != null && g.sim == null) log.note(g, me, "FINAO for the leg " + leg.from() + " -> " + leg.to() + " is not in the purse");
            ops.refuse("FINAO for the leg " + leg.from() + " -> " + leg.to() + " (" + leg.hazards() + " hazards x " + Actions.finaoCost(g, p) + ") is not in the purse " + Actions.finaoPurse(g, p));
            return Flight.Outcome.NOT_STARTED;
        }
        String from = before.node;
        int fuel = FuelTrack.fuelSteps(before.fuel);
        Flight.Outcome o = Flight.fly(ops, log, key, leg, uid);
        if (ctx != null && o == Flight.Outcome.NOT_STARTED) ctx.forget(key, from, fuel);
        if (ctx != null && o == Flight.Outcome.FLOWN) {
            Stack s = ops.state().players.get(me).stacks.get(key);
            RoutePlan rest = pl.route().rest();
            // A route from the Bank was searched with the tanks it could load: the rest reads what is aboard.
            if (s != null) ctx.remember(key, s.node, FuelTrack.fuelSteps(s.fuel), GoalContext.cardsOf(s), s.fuel == null ? 0 : s.fuel.dry, ops.state().cyclePos, rest == null ? null : rest.withFuelAboard(FuelTrack.fuelSteps(s.fuel)));
            if (s != null && ops.state().sim == null) ctx.legFlown(key, StateOps.atBank(ops.state().players.get(me), s.node), pl.route().end, ops.state().year); // the trip's length, on the real game only
        }
        return o;
    }
}
