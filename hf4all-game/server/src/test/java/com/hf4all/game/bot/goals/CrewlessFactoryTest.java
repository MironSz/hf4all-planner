package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.IndustrializeLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.planner.api.EngineSpec;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The factory network without a Crew requirement: the Crew is a weak engine and a small bonus, the goal works from the start at a low importance. */
class CrewlessFactoryTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.GoodRocket.legacyShip(BotParams.defaults()); // SQ-11: tests of the old ship view (no Q)
    static {
        PARAMS.factoryNetwork.maxFuelTanks = 24; // this fixture's Rocket reaches no Site on fewer
        PARAMS.factoryNetwork.colonistRides = false; // the Home Bernal's Colonist stays home: these are the Crew's ships (ColonistRidesTest has the Colonist's)
    }

    private record Setup(FactoryNetworkGoal goal, GoodRocketGoal rocket, GoalPlanner planner) {}

    private static Setup setup() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoodRocketGoal rocket = new GoodRocketGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal, rocket));
        return new Setup(goal, rocket, planner);
    }

    private static List<Boost> to(List<Boost> bs, String name) { return bs.stream().filter(b -> name.equals(b.to())).toList(); }

    /** The working kit taken from the decks, on the map as White-Sides (the uids from 990000). */
    private static List<CardInst> kitCards(Setup s, GameState g, int me) {
        List<String> ids = FactoryNetworkGoalTest.kitInHand(s.goal(), g, me);
        Player p = g.players.get(me);
        List<CardInst> out = new ArrayList<>();
        for (String id : ids) { p.hand.remove(id); out.add(CardInst.patent(id, "w", 990000 + out.size())); }
        return out;
    }

    /** A thruster that flies with these supports and no Crew, with the supports it needs, as cards from 991000; null when none. */
    private static List<CardInst> thrusterKit(GameState g, int me) {
        for (String t : g.decks.get("thruster")) {
            CardInst thruster = CardInst.patent(t, "w", 991000);
            if (!RocketKit.enginesOf(g, me, List.of(thruster), false).isEmpty()) return List.of(thruster);
            for (String d : GoodRocketGoal.SUPPORTS) for (String sup : g.decks.get(d)) {
                CardInst support = CardInst.patent(sup, "w", 991001);
                if (RocketKit.enginesOf(g, me, List.of(thruster, support), false).stream().anyMatch(e -> e.engine().uid() == 991000)) return List.of(thruster, support);
            }
        }
        return null;
    }

    /** The Rocket on {@code node} holding {@code cards} and no Crew, with {@code fuel} steps. */
    private static Stack rocketAt(GameState g, int me, String node, List<CardInst> cards, int fuel) {
        Player p = g.players.get(me);
        Stack r = Stack.at(node);
        r.cards.addAll(cards);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        if (fuel > 0) FuelTrack.addFuel(r.fuel, fuel, "water");
        return r;
    }

    /* ---------------------------------------------------------------- the goal starts with the Home Bernal */

    /** The user's rule of 2026-11-04: no factory network before the Home Bernal is anchored (before, the goal ran at beforeHomeShare of its importance). */
    @Test
    void theNetworkIsInactiveBeforeTheHomeBernalAndFullAfterIt() {
        Setup s = setup();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        assertFalse(s.goal().active(g, me), "inactive before the Home Bernal");
        HomeFixtures.anchorHome(g, me);
        assertTrue(s.goal().active(g, me), "active once the Home Bernal stands");
        assertEquals(PARAMS.factoryNetwork.priority, s.goal().importance(g, me), 1e-9, "the full importance: the Home Bernal no longer comes first");
    }

    @Test
    void theRocketGoalsAreListedFromTheStart() {
        List<String> ids = Goals.standard(PARAMS).stream().map(Goal::id).toList();
        assertTrue(ids.containsAll(List.of(CruiseEngineGoal.ID, LanderEngineGoal.ID)), "both take part by their own importance: " + ids);
    }

    @Test
    void beforeTheHomeBernalTheKitIsResearchedButNotBoosted() {
        Setup s = setup();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        p.aquas = 60;
        FactoryNetworkGoalTest.kitInHand(s.goal(), g, me);
        FactoryKitGoal kit = new FactoryKitGoal(Map.of("type", "any"), PARAMS);
        kit.begin(s.planner().context());
        assertTrue(to(kit.boosts(g, me, s.planner().context()), BoostLeaf.NAME).isEmpty(), "no kit waits in LEO for a Home Bernal that ends LEO's fuel (2B3a)");
        HomeFixtures.anchorHome(g, me);
        assertFalse(to(kit.boosts(g, me, s.planner().context()), BoostLeaf.NAME).isEmpty(), "boosted once the Home Bernal stands");
    }

    /* ---------------------------------------------------------------- the kit needs no Crew */

    @Test
    void theKitWorksWithoutACrew() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        FactoryNetworkGoalTest.kitInHand(s.goal(), g, me);
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        p.stacks.get(loc.key()).cards.remove(loc.idx());
        assertNull(RocketKit.crew(g, me));
        assertTrue(s.goal().active(g, me), "no Crew is needed");
        assertTrue(s.goal().kit(g, me).complete(), "the pair is Operational without the Crew");
        assertEquals(2, s.goal().assess(g, me).stage(), s.goal().assess(g, me).detail());
    }

    private static void assertNull(Object o) { assertTrue(o == null, "null: " + o); }

    @Test
    void theRocketProspectsAndIndustrializesWithoutTheCrewAboard() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        String site = null;
        List<CardInst> kit = kitCards(s, g, me);
        int isru = FactoryKitGoal.kitIn(g, me, stackOf(kit), "earth").isru();
        for (var n : GameData.get().map.sites()) if (n.size >= 6 && com.hf4all.game.engine.Operations.siteWater(g, g.players.get(me), n.id) >= isru && !com.hf4all.game.engine.Operations.isLuna(n.id)) { site = n.id; break; }
        assertNotNull(site, "a Site the kit prospects");
        rocketAt(g, me, site, kit, 4);
        assertTrue(FactoryNetworkGoal.crewAtBankNode(g, me), "the Crew stays at the Bank");

        FactoryNetworkGoal.Assessment a = s.goal().assess(g, me);
        assertEquals(4, a.stage(), a.detail());
        List<Boost> claim = to(s.goal().boosts(g, me, s.planner().context()), ClaimLeaf.NAME);
        assertEquals(1, claim.size(), "the prospect: " + claim);
        assertEquals("rocket", claim.get(0).params().get("stack"));
        assertEquals(site, claim.get(0).params().get("site"));

        StateOps.site(g, site).claim = me;
        a = s.goal().assess(g, me);
        assertEquals(5, a.stage(), a.detail());
        List<Boost> factory = to(s.goal().boosts(g, me, s.planner().context()), IndustrializeLeaf.NAME);
        assertEquals(1, factory.size(), "the Factory: " + factory);
        assertNotNull(IndustrializeLeaf.industrializeCmd(g, me, site, s.planner().context()), "the engine offers it without a Human");
    }

    private static Stack stackOf(List<CardInst> cards) {
        Stack st = Stack.at(GameData.get().map.leo);
        st.cards.addAll(cards);
        return st;
    }

    /* ---------------------------------------------------------------- the ships */

    @Test
    void theKitsShipIsPricedWithTheCrewAndWithoutIt() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        List<CardInst> kit = kitCards(s, g, me);
        List<CardInst> thruster = thrusterKit(g, me);
        assertNotNull(thruster, "some thruster flies without a Crew");
        List<CardInst> all = new ArrayList<>(kit);
        all.addAll(thruster);
        rocketAt(g, me, StateOps.bankNode(p), all, 0);
        p.aquas = 60;

        FactoryKitGoal.Kit owned = s.goal().kit(g, me);
        assertTrue(owned.onMap(), "the kit is in the Rocket at the Bank");
        List<FactoryNetworkGoal.KitShip> ships = FactoryNetworkGoal.kitShips(g, me, owned, s.planner().context());
        assertEquals(List.of(true, false), ships.stream().map(FactoryNetworkGoal.KitShip::crewAboard).toList(), "both ways");
        RocketKit.Ship with = ships.get(0).ship(), without = ships.get(1).ship();
        assertEquals(2, with.engines().size(), "the Crew's triangle is one more engine: " + with.engines());
        assertEquals(1, without.engines().size());
        assertEquals(thruster.get(0).uid, without.engine().uid(), "the thruster flies it alone");
        assertTrue(without.dry() < with.dry(), "the Crew's mass stays home: " + without.dry() + " < " + with.dry());
    }

    @Test
    void withoutAThrusterOnlyTheCrewFliesTheKitAndItsWayHomeIsNoCondition() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        List<CardInst> kit = kitCards(s, g, me);
        Stack home = p.stacks.get(BernalStack.homeKey(p));
        home.cards.addAll(kit);
        p.aquas = 30;
        FactoryKitGoal.Kit owned = s.goal().kit(g, me);
        List<FactoryNetworkGoal.KitShip> ships = FactoryNetworkGoal.kitShips(g, me, owned, s.planner().context());
        assertEquals(List.of(true), ships.stream().map(FactoryNetworkGoal.KitShip::crewAboard).toList(), "nothing else flies");

        List<FactoryNetworkGoal.SiteChoice> full = s.goal().sites(g, me, owned, null);
        assertFalse(full.isEmpty());
        assertTrue(full.stream().allMatch(FactoryNetworkGoal.SiteChoice::crewAboard));
        // Far Sites without the fuel for the way back stay on the list, priced: they were dropped when the way home was a condition.
        BotParams dear = BotParams.defaults();
        dear.factoryNetwork.maxFuelTanks = 24;
        dear.factoryNetwork.noWayHome = 0;
        FactoryNetworkGoal cheapOneWay = new FactoryNetworkGoal(dear);
        GoalPlanner planner = new GoalPlanner(dear, new InProcessRoutePlanner(dear), null, null);
        Goals.registerFactories(planner, dear);
        planner.begin(List.of(new HomeBernalGoal(dear), cheapOneWay));
        List<FactoryNetworkGoal.SiteChoice> oneWay = cheapOneWay.sites(g, me, owned, null);
        assertTrue(oneWay.stream().anyMatch(c -> c.back() == null), "a Site flown one way: " + oneWay);
        ProspectOdds odds = ProspectOdds.planned(g, me, owned, List.of());
        for (FactoryNetworkGoal.SiteChoice c : oneWay) {
            if (c.back() != null) continue;
            // where the ship refuels it strands on no Bust; a hub in open Space lands on one of its Sites
            if (GameData.get().map.raygunHubs().getOrDefault(c.node(), List.of(c.node())).stream().anyMatch(odds::needsNoReserve)) continue;
            assertTrue(c.tries() <= 2 + 1e-9, "below an even chance of a Claim only with a way home: " + c.node() + " tries " + c.tries());
        }
    }

    @Test
    void aRocketWithTheKitAndNoWayHomeFliesOnWithoutTheWriteOffPrice() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        List<CardInst> kit = kitCards(s, g, me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        List<CardInst> cards = new ArrayList<>(List.of(p.stacks.get(loc.key()).cards.remove(loc.idx())));
        cards.addAll(kit);
        rocketAt(g, me, "116", cards, 2);
        assertTrue(FactoryNetworkGoal.kitWithCrew(g, me));
        assertNull(s.goal().strandedView(g, me));
        assertFalse(s.goal().assess(g, me).detail().contains("(stranded"), s.goal().assess(g, me).detail());
    }

    /* ---------------------------------------------------------------- the flight */

    @Test
    void theRocketFliesTheKitAndLeavesTheCrewAtTheBank() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        PARAMS.factoryNetwork.crewBonus = 0; // the fixture's choice: the Crew stays
        try {
            List<CardInst> kit = kitCards(s, g, me);
            List<CardInst> thruster = thrusterKit(g, me);
            List<CardInst> all = new ArrayList<>(kit);
            all.addAll(thruster);
            Stack home = p.stacks.get(BernalStack.homeKey(p));
            home.cards.addAll(all);
            p.aquas = 90;
            FactoryKitGoal.Kit owned = s.goal().kit(g, me);
            FactoryNetworkGoal.KitShip crewless = FactoryNetworkGoal.kitShips(g, me, owned, s.planner().context()).stream().filter(x -> !x.crewAboard()).findFirst().orElseThrow();
            RocketKit.Ship ship = crewless.ship();
            int fuel = RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), PARAMS.factoryNetwork.maxFuelTanks);
            var routes = RocketKit.routes(s.planner().context(), ship, ship.node(), fuel, g.cyclePos);
            assertNotNull(routes, "the thruster has routes");
            var route = routes.reachable().stream().filter(n -> !n.equals(ship.node()) && routes.best(n) != null && !routes.best(n).movingLegs().isEmpty()).map(routes::best).findFirst().orElseThrow();
            int tanks = RocketKit.tanksFor(ship.dry(), ship.wetMass(), route.fuelSpent);
            java.util.Set<Integer> uids = crewless.cargo();
            FlightLeaf.Plan plan = FlightLeaf.Plan.of(route, tanks, x -> x.uid != null && uids.contains(x.uid)).leaving(true);
            FlightLeaf leaf = new FlightLeaf(FlightLeaf.args("rocket", route.end, null), PARAMS);
            leaf.begin(s.planner().context());
            leaf.receive(g, me, List.of(Boost.of(com.hf4all.game.bot.GoalId.of(s.goal()), FlightLeaf.NAME, FlightLeaf.args("rocket", route.end, null), Boost.Strength.HIGH, null).with(plan)));
            List<MacroAction> legs = leaf.propose(g, me, s.planner().context());
            assertEquals(1, legs.size(), "the leg: " + legs);
            Simulator sim = new Simulator(g, me, PARAMS);
            assertTrue(legs.get(0).run(sim), "the Rocket flies");
            GameState after = sim.state();
            Player q = after.players.get(me);
            assertNotNull(q.stacks.rocket);
            assertFalse(StateOps.bankNode(q).equals(q.stacks.rocket.node), "the Rocket left");
            assertTrue(q.stacks.rocket.cards.stream().noneMatch(c -> c.crew != null), "no Crew aboard");
            assertTrue(FactoryNetworkGoal.crewAtBankNode(after, me), "the Crew stayed at the Bank");
            assertTrue(q.stacks.rocket.cards.stream().anyMatch(c -> Integer.valueOf(991000).equals(c.uid)), "the thruster flew");
        } finally {
            PARAMS.factoryNetwork.crewBonus = BotParams.defaults().factoryNetwork.crewBonus;
        }
    }

    /** A thruster at the Bank that beats the Crew's own engine (uid 992000), put into the Home stack; fails when the decks hold none. */
    private static CardInst flyingThruster(Setup s, GameState g, int me) {
        Player p = g.players.get(me);
        Stack home = p.stacks.get(BernalStack.homeKey(p));
        for (String t : g.decks.get("thruster")) {
            CardInst c = CardInst.patent(t, "w", 992000);
            home.cards.add(c);
            if (!s.rocket().flyingKit(g, me).isEmpty()) return c;
            home.cards.remove(c);
        }
        throw new AssertionError("no thruster at the Bank beats the Crew's own engine");
    }

    @Test
    void theCrewFliesTheBestShipAtTheBank() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        var ctx = s.planner().context();
        CardInst thruster = flyingThruster(s, g, me);
        assertTrue(RocketKit.crewKit(g, me, ctx).test(thruster), "the kit goes along");
        RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
        assertTrue(ship.engines().stream().anyMatch(e -> thruster.uid.equals(e.uid())), "its engines: " + ship.engines());

        int fuel = RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), PARAMS.factoryNetwork.maxFuelTanks);
        var routes = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        assertNotNull(routes, "the ship has routes");
        String to = routes.reachable().stream().filter(n -> !n.equals(ship.node()) && routes.best(n) != null && !routes.best(n).movingLegs().isEmpty()).findFirst().orElseThrow();
        g.players.get(me).aquas = 90;
        FlightLeaf leaf = new FlightLeaf(FlightLeaf.args("rocket", to, null), PARAMS); // no booster's plan: an ordinary flight
        leaf.begin(ctx);
        List<MacroAction> legs = leaf.propose(g, me, ctx);
        assertEquals(1, legs.size(), "the leg: " + legs);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(legs.get(0).run(sim), "the Rocket flies");
        Player q = sim.state().players.get(me);
        assertTrue(q.stacks.rocket.cards.stream().anyMatch(c -> thruster.uid.equals(c.uid)), "the thruster flew: " + q.stacks.rocket.cards);
    }

    @Test
    void theCrewFliesAloneWhileTheHomeBernalGoalIsActive() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        var ctx = s.planner().context();
        CardInst thruster = flyingThruster(s, g, me);
        assertTrue(RocketKit.crewKit(g, me, ctx).test(thruster));
        GameState before = HomeBernalGoalTest.game();
        int mine = before.current;
        assertTrue(FactoryNetworkGoal.homeFirst(before, mine, ctx), "no Home Bernal yet");
        assertFalse(RocketKit.crewKit(before, mine, ctx).test(thruster), "its ferries stay light");
    }

    @Test
    void aBetterThrusterInTheHandLeavesTheOneAtTheBankInTheKitsShip() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        var ctx = s.planner().context();
        List<CardInst> kit = kitCards(s, g, me);
        Stack home = p.stacks.get(BernalStack.homeKey(p));
        home.cards.addAll(kit);
        CardInst thruster = flyingThruster(s, g, me);
        FactoryKitGoal.Kit owned = s.goal().kit(g, me);
        assertTrue(FactoryNetworkGoal.kitShips(g, me, owned, ctx).get(0).cargo().contains(thruster.uid), "the thruster is cargo");

        String better = null;
        for (String t : g.decks.get("thruster")) {
            if (t.equals(thruster.id)) continue;
            p.hand.add(t);
            if (t.equals(s.rocket().bestKit(g, me, List.of()).thrusterId())) { better = t; break; }
            p.hand.remove(t);
        }
        assertNotNull(better, "a better thruster for the Hand");
        assertTrue(s.rocket().bestKit(g, me, List.of()).inHand(), "the best kit waits in the Hand");
        assertTrue(FactoryNetworkGoal.kitShips(g, me, s.goal().kit(g, me), ctx).get(0).cargo().contains(thruster.uid), "the thruster at the Bank still flies the kit");
    }

    @Test
    void aFlightWithABoosterPlanIsPricedOnTheShipItAssembles() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        var ctx = s.planner().context();
        List<CardInst> kit = kitCards(s, g, me);
        p.stacks.get(BernalStack.homeKey(p)).cards.addAll(kit);
        java.util.Set<Integer> uids = new java.util.HashSet<>();
        for (CardInst c : kit) uids.add(c.uid);
        RocketKit.Ship ship = RocketKit.assembled(g, me, x -> x.uid != null && uids.contains(x.uid), false, ctx);
        assertNotNull(ship, "the Crew flies the kit");
        assertTrue(ship.dry() > RocketKit.crewOnly(g, me, ctx).dry(), "the kit's mass is aboard: " + ship.dry());
        assertEquals(uids.size(), RocketKit.assembledCards(g, me, x -> x.uid != null && uids.contains(x.uid)).size(), "the cards at risk");

        int fuel = RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), PARAMS.factoryNetwork.maxFuelTanks);
        var routes = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        assertNotNull(routes, "the ship has routes");
        var route = routes.reachable().stream().filter(n -> !n.equals(ship.node()) && routes.best(n) != null && routes.best(n).fuelSpent > 0).map(routes::best).findFirst().orElseThrow();
        FlightLeaf plain = new FlightLeaf(FlightLeaf.args("rocket", route.end, null), PARAMS);
        plain.begin(ctx);
        FlightLeaf planned = new FlightLeaf(FlightLeaf.args("rocket", route.end, null), PARAMS);
        planned.begin(ctx);
        FlightLeaf.Plan plan = FlightLeaf.Plan.of(route, RocketKit.tanksFor(ship.dry(), ship.wetMass(), route.fuelSpent), x -> x.uid != null && uids.contains(x.uid));
        planned.receive(g, me, List.of(Boost.of(com.hf4all.game.bot.GoalId.of(s.goal()), FlightLeaf.NAME, FlightLeaf.args("rocket", route.end, null), Boost.Strength.HIGH, null).with(plan)));
        assertTrue(planned.priced(g, me, plan) > plain.priced(g, me, plan), "the same route costs more water on the laden ship: " + planned.priced(g, me, plan) + " > " + plain.priced(g, me, plan));
    }

    @Test
    void aLegOfASeveralEngineRouteUsesTheEngineItWasPlannedOn() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        List<CardInst> thruster = thrusterKit(g, me);
        assertNotNull(thruster);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        List<CardInst> cards = new ArrayList<>(List.of(p.stacks.get(loc.key()).cards.remove(loc.idx())));
        cards.addAll(thruster);
        rocketAt(g, me, StateOps.bankNode(p), cards, 12);
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", s.planner().context());
        assertEquals(2, ship.engines().size(), "the Crew's triangle and the thruster: " + ship.engines());
        var routes = RocketKit.routes(s.planner().context(), ship, ship.node(), ship.fuelSteps(), g.cyclePos);
        assertNotNull(routes);
        assertEquals(ship.engines().stream().map(Engines.Handle::spec).toList(), routes.query.engines(), "the search gets both");
        for (String node : routes.reachable()) for (var r : routes.all(node)) for (var leg : r.movingLegs()) {
            EngineSpec planned = r.engineOf(leg);
            assertNotNull(planned, "the route knows its engines");
            assertEquals(planned, ship.engineOf(r, leg).spec());
            var rest = r.rest();
            if (rest != null) assertEquals(r.engines, rest.engines, "the rest of the route too");
        }
    }

    @Test
    void theEnginesOfACraftAreCappedInAStableOrder() {
        Engines.Handle a = handle(3, 9, 4), b = handle(1, 2, 1), c = handle(2, 5, 2), d = handle(4, 4, 3);
        List<Engines.Handle> chosen = RocketKit.chosen(List.of(a, b, c, d), a);
        assertEquals(List.of(b, c, a), chosen, "the strongest, the thriftiest, the next by thrust, by card");
        assertEquals(chosen, RocketKit.chosen(List.of(d, c, b, a), a), "the order of the stack does not matter");
        assertEquals(List.of(a), RocketKit.chosen(List.of(a), a));
    }

    private static Engines.Handle handle(int uid, int thrust, double fuel) {
        return new Engines.Handle(uid, uid, "e" + uid, new EngineSpec(thrust, (int) fuel, 1, false, 0, 0, 0, false, false), thrust, fuel, false, 0);
    }

    /* ---------------------------------------------------------------- after the trip */

    @Test
    void aRocketLeftAwayWithoutTheCrewComesHomeOrIsWrittenOff() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        List<CardInst> thruster = thrusterKit(g, me);
        rocketAt(g, me, "116", thruster, 6);
        List<Boost> home = to(s.goal().boosts(g, me, s.planner().context()), TransportGoal.NAME);
        assertTrue(home.stream().anyMatch(b -> "ship".equals(b.params().get("cargo")) && StateOps.bankNode(g.players.get(me)).equals(b.params().get("to"))), "the Rocket home: " + home);

        Stack r = rocketAt(g, me, "116", List.of(CardInst.patent(g.decks.get("generator").get(0), "w", 991005)), 0);
        assertNull(RocketKit.shipOf(g, me, "rocket", s.planner().context()));
        List<Boost> bs = s.goal().boosts(g, me, s.planner().context());
        assertFalse(to(bs, WriteOffLeaf.NAME).isEmpty(), "it no longer flies: " + bs + " " + r.cards);
    }

    @Test
    void aKitWaitsForARocketAwayWithoutItAndAsksItHome() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        List<CardInst> kit = kitCards(s, g, me);
        p.stacks.get(BernalStack.homeKey(p)).cards.addAll(kit);
        rocketAt(g, me, "116", thrusterKit(g, me), 6);
        FactoryNetworkGoal.Assessment a = s.goal().assess(g, me);
        assertTrue(a.detail().startsWith(FactoryNetworkGoal.WAITS), a.detail());
        List<Boost> t = to(s.goal().boosts(g, me, s.planner().context()), TransportGoal.NAME);
        Boost ask = t.stream().filter(b -> "kit".equals(b.params().get("cargo"))).findFirst().orElseThrow(() -> new AssertionError("the kit's transport: " + t));
        assertEquals(StateOps.bankNode(p), ask.params().get("to"));
        TransportGoal goal = new TransportGoal(ask.params(), PARAMS);
        goal.begin(s.planner().context());
        goal.receive(g, me, List.of(ask));
        List<Boost> bs = goal.boosts(g, me, s.planner().context());
        assertTrue(to(bs, CrewHomeGoal.ID).isEmpty(), "the Crew is home already: " + bs);
        assertFalse(to(bs, FlightLeaf.NAME).isEmpty(), "the Rocket's flight home: " + bs);
    }

    /* ---------------------------------------------------------------- the good rocket */

    @Test
    void theRocketKitIsBoostedToTheHomeBernalNotToLeo() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 200;
        p.hand.clear();
        List<String> ids = GoodRocketGoalTest.bestPair(s.rocket(), g, me);
        assertNotNull(ids, "some thruster beats the Crew");
        for (String id : ids) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
        List<Boost> boosts = to(s.rocket().boosts(g, me, s.planner().context()), BoostLeaf.NAME);
        assertFalse(boosts.isEmpty(), "the kit's boost");
        assertEquals("home", boosts.get(0).params().get("to"), "where the Rocket is assembled: " + boosts);
    }
}
