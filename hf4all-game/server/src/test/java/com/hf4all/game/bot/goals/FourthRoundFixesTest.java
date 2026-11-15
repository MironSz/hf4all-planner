package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.engine.StateOps;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fixes of 2026-11-04 (playtests/ANALIZA-BOTA-2026-11-03.md): the water term of the cruise part and the {@code fuel} ask, a thruster
 * flying in the Rocket is not spare, a stuck goal's ban on a Site expires, a goal short of the Aquas for its chosen step waits and is not stuck.
 */
class FourthRoundFixesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.GoodRocket.legacyShip(BotParams.defaults()); // SQ-11: tests of the old ship view (no Q)
    static { PARAMS.factoryNetwork.maxFuelTanks = 24; } // the factory fixture's Rocket reaches no Site on fewer

    private static GoalPlanner planner(List<com.hf4all.game.bot.Goal> goals) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(goals);
        return planner;
    }

    /* ---------------------------------------------------------------- the thrifty engine */

    @Test
    void theWaterTermMakesAThirstyEngineDearerAndAThriftyOneIsAskedFor() {
        GoodRocketGoal goal = new GoodRocketGoal(PARAMS);
        GoodRocketGoal thrifty = new GoodRocketGoal(Map.of("fuel", String.valueOf(PARAMS.goodRocket.thriftyFuel)), PARAMS);
        thrifty.begin(planner(List.of(goal)).context()); // an instance of the standing goal, as the registry would make it
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        // The water of the trips ahead grows with the fuel per Burn and with the Dry Mass.
        assertTrue(goal.waterTerm(1, 3) < goal.waterTerm(4, 3), "a thriftier engine burns less water");
        assertTrue(goal.waterTerm(4, 3) < goal.waterTerm(4, 9), "a heavier ship burns more water");
        assertTrue(goal.cruisePart(1, 3) < goal.cruisePart(4, 3));
        assertEquals(0, goal.waterTerm(4, 0) - goal.waterTerm(4, 1), 1e-9, "a Dry Mass of 0 is priced as 1");
        // The Crew's own engine is no thrifty one in this game: the fuel ask stands, with a distance.
        RocketKit.EngineInfo crew = RocketKit.bestEngineOf(g, me, List.of());
        assertNotNull(crew);
        org.junit.jupiter.api.Assumptions.assumeTrue(crew.fuelPerBurn() > PARAMS.goodRocket.thriftyFuel, "the Crew's engine burns more than thriftyFuel: " + crew.fuelPerBurn());
        assertEquals(crew.fuelPerBurn(), goal.bestThriftyFuel(g, me), 1e-9);
        assertFalse(thrifty.satisfies(g, me, thrifty.params()));
        double before = thrifty.distance(g, me);
        assertTrue(before > 0, "" + before);
        // A thruster of at most thriftyFuel per Burn that flies alone, in the Hand: the ask is satisfied.
        String id = null;
        for (String t : g.decks.get("thruster")) {
            List<RocketKit.EngineInfo> es = RocketKit.enginesOf(g, me, List.of(CardInst.patent(t, "w", 998000)));
            if (es.stream().anyMatch(e -> e.engine().idx() == 1 && e.net() >= 1 && e.fuelPerBurn() <= PARAMS.goodRocket.thriftyFuel)) { id = t; break; }
        }
        assertNotNull(id, "a thrifty thruster that flies alone");
        g.decks.get("thruster").remove(id);
        p.hand.add(id);
        assertTrue(goal.bestThriftyFuel(g, me) <= PARAMS.goodRocket.thriftyFuel, "" + goal.bestThriftyFuel(g, me));
        assertTrue(thrifty.satisfies(g, me, thrifty.params()));
        assertEquals(0, thrifty.distance(g, me), 1e-9);
    }

    @Test
    void aThrusterFlyingInTheRocketIsNotSpare() {
        GoodRocketGoal goal = new GoodRocketGoal(PARAMS);
        planner(List.of(goal));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        HomeFixtures.anchorHome(g, me); // opening-01: the rocket goals value no card before the Home Bernal
        p.aquas = 40;
        List<String> pair = GoodRocketGoalTest.bestPair(goal, g, me);
        assertNotNull(pair, "some thruster beats the Crew's engine");
        for (String id : pair) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
        double inHand = goal.cardValue(g, me, pair.get(0));
        assertTrue(inHand > 0, "in the Hand the thruster is worth keeping: " + inHand);
        GoodRocketGoal.Kit kit = goal.bestKit(g, me, List.of());
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : kit.handIdxs()) items.add(Map.of("handIdx", i));
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items).args());
        assertFalse(p.hand.contains(pair.get(0)), "boosted to LEO");
        double onMap = goal.cardValue(g, me, pair.get(0));
        assertTrue(onMap > 0, "on the map the thruster is worth as much: " + onMap + " (was " + inHand + " in the Hand)");
    }

    /* ---------------------------------------------------------------- the factory network */

    /** A boosted kit at the Bank with a Site chosen (stage 3), 30 Aquas in the purse. */
    private static GameState boostedKit(FactoryNetworkGoal goal) {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        FactoryNetworkGoalTest.kitInHand(goal, g, me);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) items.add(Map.of("handIdx", i));
        p.aquas = 40;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, null, true).args());
        p.aquas = 30;
        g.turn = com.hf4all.game.model.Turn.fresh();
        return g;
    }

    @Test
    void aStuckGoalsBanOnASiteExpires() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalPlanner planner = planner(List.of(new HomeBernalGoal(PARAMS), goal));
        GameState g = boostedKit(goal);
        int me = g.current;
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertEquals(3, a.stage(), a.detail());
        assertNotNull(a.site(), a.detail());
        String site = a.site().node();
        assertTrue(goal.retarget(g, me, planner.context()), "the Site is given up");
        assertTrue(goal.banned(g, site));
        FactoryNetworkGoal.SiteChoice next = goal.bestSite(g, me, goal.kit(g, me), null);
        assertTrue(next == null || !next.node().equals(site), "another Site, or none");
        g.year += PARAMS.factoryNetwork.banTurns;
        assertFalse(goal.banned(g, site), "the ban is over after banTurns years");
        planner.context().memo().clear();
        FactoryNetworkGoal.SiteChoice again = goal.bestSite(g, me, goal.kit(g, me), null);
        assertNotNull(again);
        assertEquals(site, again.node(), "the Site is back in the choice");
    }

    /** A boosted kit at the Bank with the money for its trip: the first leg is a gain of the transport, not a loss (game 1 of 2026-11-04: -0.046 for 17 years). */
    @Test
    void theFirstLegOfTheKitsTripIsAGain() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        HomeBernalGoal hb = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = planner(List.of(hb, goal));
        GameState g = boostedKit(goal);
        int me = g.current;
        g.players.get(me).aquas = 40;
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        // A trip of several Turns: the Sites one Turn away go to a rival.
        for (int guard = 0; guard < 12 && a.site() != null && a.site().out().turns < 2; guard++) {
            g.sites.computeIfAbsent(a.site().node(), k -> new com.hf4all.game.model.Site()).claim = (me + 1) % g.players.size();
            planner.context().memo().clear();
            a = goal.assess(g, me);
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(a.site() != null, "a Site of several Turns in reach: " + a.detail());
        assertEquals(3, a.stage(), a.detail());
        assertNotNull(a.site(), a.detail());
        System.out.println("SITE " + a.detail());
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(hb, goal), null);
        GoalPlanner.Scored fly = null;
        for (GoalPlanner.Decision d : plan.turns().get(0).decisions()) for (GoalPlanner.Scored s : d.candidates()) {
            System.out.println("CAND " + s.action().label() + " " + s.score() + " " + s.contributions());
            if (s.action().label().startsWith("fly the factory kit") && fly == null) fly = s;
        }
        System.out.println("T1 " + plan.turns().get(0).actions().stream().map(s -> s.action().label()).toList());
        System.out.println("T2 " + (plan.turns().size() > 1 ? plan.turns().get(1).actions().stream().map(s -> s.action().label()).toList() : "-"));
        if (plan.turns().size() > 1) for (GoalPlanner.Decision d : plan.turns().get(1).decisions()) for (GoalPlanner.Scored s : d.candidates()) System.out.println("CAND2 " + s.action().label() + " " + s.score() + " " + s.contributions());
        System.out.println("DIST " + plan.initialDistances() + " -> " + plan.finalDistances());
        // The transport's distance piece by piece, before and after each simulated leg.
        com.hf4all.game.bot.Boost tb = goal.boosts(g, me, planner.context()).stream().filter(b -> TransportGoal.NAME.equals(b.to()) && "kit".equals(b.params().get("cargo"))).findFirst().orElseThrow();
        TransportGoal tr = new TransportGoal(tb.params(), PARAMS);
        tr.begin(planner.context());
        tr.receive(g, me, List.of(tb));
        TransportGoal.Plan tp = (TransportGoal.Plan) tb.payload();
        com.hf4all.game.bot.Simulator sim = new com.hf4all.game.bot.Simulator(g, me, PARAMS);
        for (int leg = 0; leg < 3; leg++) {
            GameState s = sim.state();
            Stack r = s.players.get(me).stacks.rocket;
            com.hf4all.game.bot.goals.leaf.FlightLeaf f = new com.hf4all.game.bot.goals.leaf.FlightLeaf(com.hf4all.game.bot.goals.leaf.FlightLeaf.args("rocket", tb.params().get("to"), null), PARAMS);
            f.begin(planner.context());
            f.receive(s, me, List.of(com.hf4all.game.bot.Boost.of(com.hf4all.game.bot.GoalId.of(tr), com.hf4all.game.bot.goals.leaf.FlightLeaf.NAME, f.params(), com.hf4all.game.bot.Boost.Strength.HIGH, null).with(tp.flight())));
            RocketKit.Ship ship = RocketKit.shipOf(s, me, "rocket", planner.context());
            System.out.println("LEG" + leg + " node=" + (r == null ? "none" : r.node) + " fuel=" + (r == null ? "-" : com.hf4all.game.engine.FuelTrack.fuelSteps(r.fuel)) + " kitAboard=" + FactoryNetworkGoal.kitAboard(s, me)
                + " ship=" + (ship == null ? "none" : "dry " + ship.dry() + " fuel " + ship.fuelSteps())
                + " transport=" + String.format("%.3f", tr.distance(s, me)) + " flight.distance=" + String.format("%.3f", f.distance(s, me)) + " flight.best=" + String.format("%.3f", f.bestDistance(s, me))
                + " FN=" + String.format("%.3f", goal.distance(s, me)) + " status=" + f.status(s, me));
            List<com.hf4all.game.bot.MacroAction> props = f.propose(s, me, planner.context());
            if (props.isEmpty()) { System.out.println("LEG" + leg + " no proposal"); break; }
            boolean ok = props.get(0).run(sim);
            sim.resolvePending();
            System.out.println("LEG" + leg + " flew=" + ok);
            sim.endTurn();
        }
        assertNotNull(fly, "the flight is a candidate");
        assertTrue(fly.score() > 0, "the first leg gains: " + fly.contributions());
    }

    /** A Bernal Stack at LEO too heavy for its thrust sheds a spare card instead of taking another support in (game C of 2026-11-04, P2: Mass 32, net 0, 40 years of generators). */
    @Test
    void aBernalTooHeavyToFlyShedsASpareCard() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        com.hf4all.game.bot.goals.BernalKit.Bundle b = HomeFixtures.bundleInHand(g, me);
        String fig = com.hf4all.game.engine.BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        p.aquas = 60;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, fig).args());
        Stack s = p.stacks.get(fig);
        assertNotNull(s);
        assertTrue(HomeBernalGoal.bernalSupported(s), "the bundle flies: supported and Operational");
        List<Integer> before = HomeBernalGoal.shedCandidates(s);
        // A thruster card that the Bernal does not run on: spare, and the heaviest spare first.
        CardInst junk = CardInst.patent(g.decks.get("thruster").get(0), "w", 955001);
        s.cards.add(junk);
        List<Integer> shed = HomeBernalGoal.shedCandidates(s);
        assertTrue(shed.contains(junk.uid), "the junk card is spare: " + shed);
        assertEquals(before.size() + 1, shed.size());
        for (int uid : shed) { // every candidate alone leaves the Bernal Operational
            List<CardInst> rest = new ArrayList<>(s.cards);
            rest.removeIf(c -> uid == c.uid);
            Stack r = Stack.at(s.node);
            r.cards.addAll(rest);
            assertTrue(HomeBernalGoal.bernalSupported(r), "without " + uid);
        }
    }

    /** A Size Roll succeeds on d6 + modifier <= Size: a minus helps, a plus hurts (the laser hub's expected Claims had the sign the other way). */
    @Test
    void theClaimProbabilityFollowsTheEnginesSizeRoll() {
        assertEquals(1.0, ProspectOdds.chance(6, 0), 1e-9, "Size 6: automatic");
        assertEquals(0.5, ProspectOdds.chance(3, 0), 1e-9);
        assertEquals(4 / 6.0, ProspectOdds.chance(2, -2), 1e-9, "Comet Lichen's -2 on a Size 2 Site: four faces of six");
        assertEquals(0.0, ProspectOdds.chance(1, 1), 1e-9, "a +1 on a Size 1 Site: never");
    }

    /** Luna is the 1st Player's to prospect and the baton moves every year: no factory trip targets it (the kit is prospected there only once it stands there). */
    @Test
    void aFactoryTripNeverTargetsLuna() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        planner(List.of(new HomeBernalGoal(PARAMS), goal));
        GameState g = boostedKit(goal);
        int me = g.current;
        g.firstPlayer = me;
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertEquals(3, a.stage(), a.detail());
        assertNotNull(a.site(), a.detail());
        assertFalse(com.hf4all.game.engine.Operations.isLuna(a.site().node()), a.detail());
        for (FactoryNetworkGoal.SiteChoice c : goal.sites(g, me, goal.kit(g, me), null)) assertFalse(com.hf4all.game.engine.Operations.isLuna(c.node()), c.node());
    }

    /** A kit in flight stays aboard wherever it stands (a Solar-Powered kit is dark only in the Neptune zone, J3a): the transport never prices the way home and the trip again. */
    @Test
    void theKitStaysAboardOnTheWayOut() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        planner(List.of(new HomeBernalGoal(PARAMS), goal));
        GameState g = boostedKit(goal);
        int me = g.current;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        Stack bank = p.stacks.get(loc.key());
        // The Rocket with the Crew and every boosted card, far out (the Jupiter system).
        Stack r = Stack.at("482");
        for (int i = bank.cards.size() - 1; i >= 0; i--) {
            CardInst c = bank.cards.get(i);
            if (c.crew != null || !com.hf4all.game.engine.BernalStack.isBernalCard(c)) r.cards.add(0, bank.cards.remove(i));
        }
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        assertTrue(FactoryNetworkGoal.kitAboard(g, me), "the kit is aboard at 482");
        assertTrue(FactoryNetworkGoal.kitWithCrew(g, me));
        for (String node : List.of("523", "398", "116", "152", "257", "1079")) {
            r.node = node;
            assertTrue(FactoryNetworkGoal.kitAboard(g, me), "the kit is aboard at " + node);
        }
    }

    /** A kit split between the Hand and the Bank's stacks: its Hand cards are still asked to be boosted (game 1 of 2026-11-04: P2 held 27 Aquas for 27 years). */
    @Test
    void theHandPartOfASplitKitIsBoosted() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalPlanner planner = planner(List.of(new HomeBernalGoal(PARAMS), goal));
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        List<String> ids = FactoryNetworkGoalTest.kitInHand(goal, g, me);
        p.aquas = 40;
        // The robonaut already at the Bank (boosted earlier for room in the Hand), the rest in the Hand.
        String robonaut = ids.stream().filter(id -> "robonaut".equals(GameData.get().cards.deckOf(id))).findFirst().orElseThrow();
        p.hand.remove(robonaut);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        p.stacks.get(loc.key()).cards.add(CardInst.patent(robonaut, "w", 777001));
        planner.context().memo().clear();
        FactoryKitGoal.Kit kit = goal.kit(g, me);
        assertTrue(kit.complete(), kit.toString());
        assertTrue(kit.cards().stream().anyMatch(o -> o.handIdx() >= 0) && kit.cards().stream().anyMatch(o -> o.handIdx() < 0), "split: " + kit);
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertEquals(2, a.stage(), a.detail());
        FactoryKitGoal fk = new FactoryKitGoal(Map.of("type", "any"), PARAMS);
        fk.begin(planner.context());
        List<com.hf4all.game.bot.Boost> asks = fk.boosts(g, me, planner.context());
        assertTrue(asks.stream().anyMatch(b -> com.hf4all.game.bot.goals.leaf.BoostLeaf.NAME.equals(b.to())), "the Hand part is asked to be boosted: " + asks);
    }

    @Test
    void aGoalShortOfTheAquasForItsStepWaitsAndIsNotStuck() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        planner(List.of(new HomeBernalGoal(PARAMS), goal));
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        assertFalse(goal.waiting(g, me), "nothing chosen yet (stage 1)");
        FactoryNetworkGoalTest.kitInHand(goal, g, me);
        assertEquals(2, goal.assess(g, me).stage());
        int quote = FactoryKitGoal.quote(g, me, goal.kit(g, me), 0, null);
        assertTrue(quote > 0);
        p.aquas = PARAMS.economy.reserveAquas + quote - 1;
        assertTrue(goal.waiting(g, me), "one Aqua short of the boost: waiting");
        p.aquas = PARAMS.economy.reserveAquas + quote;
        assertFalse(goal.waiting(g, me), "the boost is paid for: not waiting");
    }
}
