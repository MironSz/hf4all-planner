package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BeltRisk;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.RescueLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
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
 * Fragment 9 (BOT-KONCEPCJA-3, section 9), the stuck-ship goal: a stack with no way to a Bank or a Factory of ours is stuck; the
 * goal acts once it was stuck for more than {@code stuckShip.confirmTurns} real Turns, prices its variants (the rescue by a relief
 * ship, the flight to a water Site where its robonaut refuels, the write-off) and boosts the cheapest HIGH; no other goal asks a
 * write-off with the Crew.
 */
class Fragment9Test {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    /** The outer Spaces tried for a stuck Rocket with an empty tank (dry, far from every Bank). */
    static final List<String> FAR_SPACES = List.of("523", "1076", "1058", "937", "626", "641", "591");

    /** Move our Rocket to the first of {@link #FAR_SPACES} where it is stuck with its fuel aboard; the node, or null. */
    static String strandFar(GameState g, int me, GoalContext ctx) {
        Stack r = g.players.get(me).stacks.rocket;
        for (String node : FAR_SPACES) {
            if (GameData.get().map.node(node) == null) continue;
            r.node = node;
            if (StuckShipGoal.stuck(g, me, ctx, "rocket", PARAMS)) return node;
        }
        for (String node : GameData.get().map.nodes().keySet()) { // an empty tank still flies the free routes: none of the far Spaces may strand it
            r.node = node;
            if (StuckShipGoal.stuck(g, me, ctx, "rocket", PARAMS)) return node;
        }
        return null;
    }

    /** The kit's Rocket with the Crew moved to {@code node} with {@code fuel} steps. */
    private static GameState at(Fragment7Test.Setup s, String node, int fuel) {
        GameState g = Fragment7Test.kitRocketAtHome(s, 0);
        Stack r = g.players.get(g.current).stacks.rocket;
        r.node = node;
        if (fuel > 0) FuelTrack.addFuel(r.fuel, fuel, "water");
        return g;
    }

    /** The goal for the Rocket, bound to the context, after {@code turns} real Turns. */
    private static StuckShipGoal goal(GoalContext ctx, GameState g, int turns) {
        StuckShipGoal goal = new StuckShipGoal("rocket", PARAMS);
        goal.begin(ctx);
        for (int i = 0; i < turns; i++) goal.realTurn(g, g.current);
        return goal;
    }

    @Test
    void aRocketWithNoWayAnywhereIsWrittenOffAsPriced() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameMap map = GameData.get().map;
        GameState found = null;
        StuckShipGoal goal = null;
        for (String node : map.nodes().keySet()) { // an empty tank: it still flies the free routes, so any Space that strands it
            if (map.node(node) == null) continue;
            GameState g = at(s, node, 0);
            StuckShipGoal sg = goal(s.ctx(), g, 2);
            if (StuckShipGoal.stuck(g, g.current, s.ctx(), "rocket", PARAMS) && sg.water(g, g.current) == null) { found = g; goal = sg; break; }
        }
        assertNotNull(found, "an outer node where the empty Rocket is stuck");
        int me = found.current;
        assertTrue(goal.active(found, me), "stuck for more than confirmTurns real Turns: " + goal.status(found, me));
        assertTrue(goal.importance(found, me) > 0);
        assertTrue(goal.distance(found, me) > 0);
        List<StuckShipGoal.Variant> vs = goal.variants(found, me);
        assertEquals("write-off", vs.get(0).kind(), "no water in reach: the write-off is the plan " + vs);
        List<Boost> asks = goal.boosts(found, me, s.ctx());
        Boost w = asks.stream().filter(b -> WriteOffLeaf.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the write-off: " + asks));
        assertEquals(Boost.Strength.HIGH, w.strength());
        assertTrue(goal.stake(found, me) > vs.get(0).price(), "the stake nets a positive gain against the write-off's price");
        StuckShipGoal fresh = goal(s.ctx(), found, 1);
        assertFalse(fresh.active(found, me), "stuck for one real Turn only: not yet (confirmTurns)");
    }

    @Test
    void aRocketWithItsRobonautFliesToTheWater() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GoalContext ctx = noNetwork(); // with the network this kit is on its way to a Site, not stuck
        GameMap map = GameData.get().map;
        GameState probe = Fragment7Test.kitRocketAtHome(s, 0);
        int me = probe.current;
        int isru = s.goal().kit(probe, me).isru();
        GameState found = null;
        StuckShipGoal goal = null;
        search:
        for (GameMap.Node n : map.sites()) {
            if (FactoryNetworkGoal.FAR.contains(n.z) || Operations.siteWater(probe, probe.players.get(me), n.id) < isru || Operations.isLuna(n.id)) continue;
            for (String near : neighbours(map, n.id)) {
                for (int fuel : new int[] {3, 6, 10, 14}) {
                    GameState g = at(s, near, fuel);
                    StuckShipGoal sg = goal(ctx, g, 2);
                    if (!StuckShipGoal.stuck(g, me, ctx, "rocket", PARAMS)) continue;
                    StuckShipGoal.Variant v = sg.water(g, me);
                    if (v != null) { found = g; goal = sg; break search; }
                }
            }
        }
        assertNotNull(found, "a Space next to a watered Site where the Rocket is stuck but reaches the water");
        List<StuckShipGoal.Variant> vs = goal.variants(found, me);
        assertEquals("water", vs.get(0).kind(), "the flight to the water is the cheapest: " + vs);
        List<Boost> asks = goal.boosts(found, me, ctx);
        Boost fly = asks.stream().filter(b -> FlightLeaf.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the flight: " + asks));
        assertEquals(Boost.Strength.HIGH, fly.strength());
        assertEquals(vs.get(0).site(), fly.params().get("to"));
        asks.stream().filter(b -> WriteOffLeaf.NAME.equals(b.to())).forEach(b -> assertEquals(Boost.Strength.LOW, b.strength(), "the write-off stays a LOW alternative"));
        assertFalse(goal.stagesLeft(found, me).contains("plan"), "a plan that keeps the stack is in reach: " + goal.stagesLeft(found, me));

        // On the Site, where its robonaut refuels, the stack is no longer stuck: the whole stake is gained on arrival.
        Stack r = found.players.get(me).stacks.rocket;
        r.node = vs.get(0).site();
        ctx.memo().clear();
        assertFalse(StuckShipGoal.stuck(found, me, ctx, "rocket", PARAMS), "it refuels where it stands");
        assertEquals(0, goal.distance(found, me), 1e-12);
    }

    /** The context of a planner with no factory network goal. */
    private static GoalContext noNetwork() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS)));
        return planner.context();
    }

    /** The Spaces next to a Site (its neighbours in the map's adjacency). */
    private static List<String> neighbours(GameMap map, String site) {
        List<String> out = new java.util.ArrayList<>();
        for (GameMap.Node n : map.nodes().values()) if (!n.isSite() && map.adjacentSites(n.id).contains(site)) out.add(n.id);
        return out;
    }

    @Test
    void aRocketAtTheBankIsNeverStuck() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = Fragment7Test.kitRocketAtHome(s, 0); // at the Home Bernal, the Bank, with an empty tank
        int me = g.current;
        assertEquals(StateOps.bankNode(g.players.get(me)), g.players.get(me).stacks.rocket.node);
        assertFalse(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS));
        StuckShipGoal goal = goal(s.ctx(), g, 3);
        assertFalse(goal.active(g, me));
        assertEquals(0, goal.distance(g, me), 1e-12);
    }

    @Test
    void noWriteOffForAStackThatIsNotStuck() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = at(s, GameData.get().map.leo, 10); // one hop from the Home Bernal with fuel: a way home
        int me = g.current;
        assertFalse(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS), "the way home is open");
        CrewHomeGoal home = new CrewHomeGoal(PARAMS);
        home.begin(s.ctx());
        assertTrue(home.active(g, me));
        assertTrue(home.boosts(g, me, s.ctx()).stream().noneMatch(b -> WriteOffLeaf.NAME.equals(b.to())), "crew-home asks no write-off");
        // Change 167: crew-home's write-off edge is only the cards-only drop of a Rocket only the Crew alone flies home (CrewDropsCargoTest).
        StuckShipGoal goal = goal(s.ctx(), g, 3);
        assertFalse(goal.active(g, me), "not stuck: no rescue, no write-off");
    }

    /** Four thrusters from the deck into the Hand: the cards a relief ship is built from. */
    private static List<String> reliefHand(GameState g, int me) {
        List<String> ids = List.copyOf(g.decks.get("thruster").subList(0, 4));
        for (String id : ids) { g.decks.get("thruster").remove(id); g.players.get(me).hand.add(id); }
        return ids;
    }

    /** The one proposal of the rescue leaf the goal asks for with {@code ask}, run on a simulation; the state after it. */
    private static GameState runRescue(Fragment7Test.Setup s, GameState g, Boost ask) {
        RescueLeaf leaf = new RescueLeaf(ask.params(), PARAMS);
        leaf.begin(s.ctx());
        leaf.receive(g, g.current, List.of(ask));
        List<MacroAction> ps = leaf.propose(g, g.current, s.ctx());
        assertEquals(1, ps.size(), "the rescue step: " + ps);
        Simulator sim = new Simulator(g, g.current, PARAMS);
        assertTrue(ps.get(0).run(sim), ps.get(0).label());
        assertTrue(sim.hardViolations().isEmpty(), "no invariant: " + sim.hardViolations());
        return sim.state();
    }

    @Test
    void aValuableRocketIsRescuedByAReliefShip() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = at(s, "3", 0); // the factory kit aboard: a write-off would cost its boost again
        int me = g.current;
        List<String> relief = reliefHand(g, me);
        BotParams valuable = BotParams.defaults();
        valuable.writeOff.strandedCrew = 5.0; // a valuable Crew: at 2.5 the write-off (4.02) now beats the rescue (5.31); at the small default it wins by more
        StuckShipGoal goal = new StuckShipGoal("rocket", valuable);
        goal.begin(s.ctx());
        for (int i = 0; i < 2; i++) goal.realTurn(g, me);
        assertTrue(goal.active(g, me), goal.status(g, me));
        List<StuckShipGoal.Variant> vs = goal.variants(g, me);
        assertEquals("rescue", vs.get(0).kind(), "the rescue beats the write-off: " + vs);
        assertTrue(vs.stream().anyMatch(v -> "write-off".equals(v.kind())), "the write-off is priced too: " + vs);
        StuckShipGoal.Variant rescue = vs.get(0);
        assertTrue(rescue.fts() > 0, "the FTs the merged ship needs: " + rescue);
        assertEquals(List.of("park", "relief", "free"), goal.stagesLeft(g, me));

        // Step 1: park the Rocket as an Outpost where it stands.
        Boost park = goal.boosts(g, me, s.ctx()).stream().filter(b -> RescueLeaf.NAME.equals(b.to())).findFirst().orElseThrow();
        assertEquals(Boost.Strength.HIGH, park.strength());
        assertEquals("park", park.params().get("step"));
        GameState parked = runRescue(s, g, park);
        Player pp = parked.players.get(me);
        assertTrue(pp.stacks.rocket == null, "the Rocket slot is free");
        assertEquals("3", pp.stacks.out1.node, "the Outpost stands where the Rocket was stuck");
        assertTrue(pp.stacks.out1.cards.stream().anyMatch(c -> c.crew != null), "the Crew stays aboard the Outpost");
        assertTrue(goal.active(parked, me), "parked: the rescue goes on");
        assertTrue(goal.distance(parked, me) < goal.distance(g, me), "the park is a stage done");
        CrewHomeGoal home = new CrewHomeGoal(PARAMS);
        home.begin(s.ctx());
        assertFalse(home.active(parked, me), "the Crew in a parked Outpost is the stuck-ship goal's");

        // Step 2: the relief ship - its Hand cards, the FTs as cargo, the flight to the Outpost.
        List<Boost> asks = goal.boosts(parked, me, s.ctx());
        Boost t = asks.stream().filter(b -> TransportGoal.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the relief transport: " + asks));
        assertEquals(Boost.Strength.HIGH, t.strength());
        assertEquals(Map.of("cargo", "fts", "stack", "rocket", "to", "3"), t.params());
        TransportGoal.Plan plan = (TransportGoal.Plan) t.payload();
        StuckShipGoal.Variant relief2 = goal.variants(parked, me).get(0);
        assertEquals(relief2.fts(), plan.flight().fts(), "the FTs the stuck stack lacks");
        assertTrue(relief.containsAll(plan.cards()) && !plan.cards().isEmpty(), "the relief ship's Hand cards are boosted: " + plan.cards());
        assertTrue(asks.stream().anyMatch(b -> GoodRocketGoal.NAME.equals(b.to()) && b.params().containsKey("mass") && b.strength() == Boost.Strength.LOW), "good-rocket[mass] LOW: " + asks);

        // Step 3: the relief ship arrives (built here by hand) and meets the Outpost.
        Stack ship = Stack.at("3");
        int uid = 990100;
        for (String id : plan.cards()) { pp.hand.remove(id); ship.cards.add(CardInst.patent(id, "w", uid++)); }
        ship.fts = plan.flight().fts();
        pp.stacks.rocket = ship;
        StateOps.syncRocketDry(pp);
        Boost meet = goal.boosts(parked, me, s.ctx()).stream().filter(b -> RescueLeaf.NAME.equals(b.to())).findFirst().orElseThrow();
        assertEquals("rendezvous", meet.params().get("step"));
        assertEquals(List.of("free"), goal.stagesLeft(parked, me));
        GameState freed = runRescue(s, parked, meet);
        Player pf = freed.players.get(me);
        assertTrue(pf.stacks.out1 == null, "the Outpost is the Rocket again");
        assertTrue(pf.stacks.rocket.cards.stream().anyMatch(c -> c.crew != null), "the Crew aboard the Rocket");
        assertTrue(FuelTrack.fuelSteps(pf.stacks.rocket.fuel) > 0, "the FTs became Fuel");
        assertFalse(StuckShipGoal.stuck(freed, me, s.ctx(), "rocket", PARAMS), "free: a way to a help point");
        assertEquals(0, goal.distance(freed, me), 1e-12);
    }

    /**
     * Change 161 (seed 139 g05 P1 Y55): while the Crew waits in the parked Outpost the Rocket is the relief ship - a flight elsewhere
     * (the factory kit's, "without the Crew") is not proposed, the relief flight is; with the relief ship there the rule is off.
     */
    @Test
    void theReliefShipFliesToTheOutpostFirst() {
        FactoryNetworkGoal net = new FactoryNetworkGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        StuckShipGoal goal = new StuckShipGoal("rocket", PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), net, goal));
        Fragment7Test.Setup s = new Fragment7Test.Setup(net, planner.context());
        GameState g = at(s, "3", 0);
        int me = g.current;
        reliefHand(g, me);
        for (int i = 0; i < 2; i++) goal.realTurn(g, me);
        assertTrue(goal.active(g, me), goal.status(g, me));
        assertEquals(null, StuckShipGoal.reliefDue(g, me, s.ctx()), "not parked yet: no rule");
        Boost park = goal.boosts(g, me, s.ctx()).stream().filter(b -> RescueLeaf.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the park: " + goal.variants(g, me)));
        GameState parked = runRescue(s, g, park);
        assertEquals("3", StuckShipGoal.reliefDue(parked, me, s.ctx()), "the relief flight is due");

        Boost t = goal.boosts(parked, me, s.ctx()).stream().filter(b -> TransportGoal.NAME.equals(b.to())).findFirst().orElseThrow();
        FlightLeaf.Plan flight = ((TransportGoal.Plan) t.payload()).flight();
        assertFalse(flights(s, parked, "3", flight).isEmpty(), "the relief flight is proposed");
        assertTrue(flights(s, parked, GameData.get().map.leo, flight).isEmpty(), "a flight elsewhere waits for the rescue");

        // The relief ship at the Outpost: the rendezvous is due, no flight rule.
        Player pp = parked.players.get(me);
        Stack ship = Stack.at("3");
        int uid = 990200;
        for (String id : ((TransportGoal.Plan) t.payload()).cards()) { pp.hand.remove(id); ship.cards.add(CardInst.patent(id, "w", uid++)); }
        pp.stacks.rocket = ship;
        StateOps.syncRocketDry(pp);
        assertEquals(null, StuckShipGoal.reliefDue(parked, me, s.ctx()), "the relief ship is there");
    }

    /**
     * Change 199 (seed 3327 g27 P0 Y58-Y79): the Crew's Rocket on our Factory at Prospero (Uranus) with two radiators and an empty tank - the
     * Factory's refuels lead nowhere home on the Crew's engine. Stuck; the outpost variant parks it there and frees the Rocket slot.
     */
    @Test
    void theCrewMaroonedOnOurFactoryBecomesAnOutpost() {
        FactoryNetworkGoal net = new FactoryNetworkGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        StuckShipGoal goal = new StuckShipGoal("rocket", PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), net, goal));
        Fragment7Test.Setup s = new Fragment7Test.Setup(net, planner.context());
        GameState g = at(s, "718", 0);
        int me = g.current;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        r.cards.removeIf(x -> x.crew == null);
        for (int i = 0; i < 2; i++) r.cards.add(CardInst.patent(g.decks.get("radiator").remove(0), "w", 990300 + i));
        StateOps.syncRocketDry(p);
        FuelTrack.burn(r.fuel, FuelTrack.fuelSteps(r.fuel));
        com.hf4all.game.model.Site site = StateOps.site(g, "718");
        site.claim = me;
        site.factory = true;
        assertTrue(StuckShipGoal.crewMarooned(g, me, s.ctx(), r, PARAMS), "no fuel takes the Crew home from Prospero");
        assertTrue(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS), "stuck on our own Factory");
        for (int i = 0; i < 2; i++) goal.realTurn(g, me);
        assertTrue(goal.active(g, me), goal.status(g, me));
        List<StuckShipGoal.Variant> vs = goal.variants(g, me);
        assertTrue(vs.stream().noneMatch(v -> "rescue".equals(v.kind())), "no relief ship for an Outpost on our Factory: " + vs);
        assertEquals("outpost", vs.get(0).kind(), "the Outpost is the cheapest: " + vs);
        Boost park = goal.boosts(g, me, s.ctx()).stream().filter(b -> RescueLeaf.NAME.equals(b.to())).findFirst().orElseThrow();
        assertEquals(Boost.Strength.HIGH, park.strength());
        GameState after = runRescue(s, g, park);
        Player pa = after.players.get(me);
        assertTrue(pa.stacks.rocket == null, "the Rocket slot is free for the next kit");
        assertTrue(pa.stacks.out1.cards.stream().anyMatch(c -> c.crew != null), "the Crew waits on our Factory");
        assertFalse(goal.active(after, me), "an Outpost on our Factory is out of trouble");
        assertEquals(0, goal.distance(after, me), 1e-12);
        assertEquals(StateOps.bankNode(pa), FlightLeaf.craftNode(after, me, "rocket"), "the next Rocket is assembled at the Bank");
    }

    /** The legs a flight leaf to {@code to} proposes with plan {@code plan}. */
    private static List<MacroAction> flights(Fragment7Test.Setup s, GameState g, String to, FlightLeaf.Plan plan) {
        FlightLeaf leaf = new FlightLeaf(FlightLeaf.args("rocket", to, null), PARAMS);
        leaf.begin(s.ctx());
        leaf.receive(g, g.current, List.of(Boost.of(com.hf4all.game.bot.GoalId.of(StuckShipGoal.NAME, Map.of("stack", "rocket")), FlightLeaf.NAME, FlightLeaf.args("rocket", to, null), Boost.Strength.HIGH, "test").with(plan)));
        return leaf.propose(g, g.current, s.ctx());
    }

    /**
     * Change 162 (seed 87247 g23 P1 Y43-Y56): the Crew's Rocket away without a kit while the next kit lacks cards (stage 1) - the network asks
     * crew-home, the one goal that flies the Crew home (it is created only by the boosts).
     */
    @Test
    void theCrewAwayWithoutAKitIsAskedHome() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = at(s, "3", 0);
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket.cards.removeIf(c -> c.crew == null);
        StateOps.syncRocketDry(p);
        assertTrue(s.goal().assess(g, me).stage() <= 1, "the next kit lacks cards: " + s.goal().status(g, me));
        List<Boost> asks = s.goal().boosts(g, me, s.ctx());
        assertTrue(asks.stream().anyMatch(b -> CrewHomeGoal.ID.equals(b.to())), "crew-home asked: " + asks);
    }

    @Test
    void aCheapRocketIsStillWrittenOff() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        StuckShipGoal goal = null;
        GameState found = null;
        List<String> nodes = new ArrayList<>(List.of("3", "11", "23", "8", "10"));
        nodes.addAll(FAR_SPACES);
        for (String node : nodes) { // the Crew alone: a write-off with a Felony is cheap, on a Space where the relief ship (one light thruster, it may be) costs more
            GameState g = at(s, node, 0);
            int me = g.current;
            Stack r = g.players.get(me).stacks.rocket;
            r.cards.removeIf(c -> c.crew == null);
            StateOps.syncRocketDry(g.players.get(me));
            g.anarchy = true; // a Felony is possible: the Crew's Suicide brings it home
            reliefHand(g, me);
            if (!StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS)) continue;
            StuckShipGoal sg = goal(s.ctx(), g, 2);
            List<StuckShipGoal.Variant> priced = sg.variants(g, me);
            if ("write-off".equals(priced.get(0).kind()) && priced.stream().anyMatch(v -> "rescue".equals(v.kind()))) { goal = sg; found = g; break; }
        }
        assertNotNull(found, "a Space where the Crew alone is stuck and a rescue is priced above the write-off");
        List<StuckShipGoal.Variant> vs = goal.variants(found, found.current);
        assertEquals("write-off", vs.get(0).kind(), "nothing worth a relief ship aboard: " + vs);
        List<Boost> asks = goal.boosts(found, found.current, s.ctx());
        assertTrue(asks.stream().anyMatch(b -> RescueLeaf.NAME.equals(b.to()) && b.strength() == Boost.Strength.LOW), "the rescue stays a LOW alternative: " + asks);
    }

    @Test
    void noRescueWhenNoReliefShipReachesTheSpace() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = at(s, "3", 0);
        int me = g.current;
        reliefHand(g, me);
        BotParams dry = BotParams.parse(PARAMS.toJson());
        dry.stuckShip.maxReliefTanks = 0; // the relief ship leaves the Bank with no Fuel: it reaches nothing that needs a Burn
        StuckShipGoal goal = new StuckShipGoal("rocket", dry);
        goal.begin(s.ctx());
        goal.realTurn(g, me);
        goal.realTurn(g, me);
        assertTrue(goal.active(g, me));
        assertTrue(goal.variants(g, me).stream().noneMatch(v -> "rescue".equals(v.kind())), "no relief ship reaches the Space: " + goal.variants(g, me));
        assertTrue(goal.variants(g, me).stream().anyMatch(v -> "write-off".equals(v.kind())), "the write-off decides");
    }

    /** A parked Outpost whose relief never comes (no thruster, no money) is written off instead of waiting (seed 11 P0, 2026-11-04: the Crew sat in out1 at the Cycler for 40 years). */
    @Test
    void aParkedOutpostWithoutAReliefShipIsWrittenOff() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = at(s, "3", 0);
        int me = g.current;
        StuckShipGoal goal = goal(s.ctx(), g, 2);
        GameState parked = parkedWithReliefHand(s, goal, g);
        Player p = parked.players.get(me);
        p.hand.clear();
        p.aquas = 0;
        if (p.stacks.leo != null) p.stacks.leo.cards.removeIf(c -> c.crew == null);
        goal.realTurn(parked, me);
        List<StuckShipGoal.Variant> vs = goal.variants(parked, me);
        assertTrue(vs.stream().anyMatch(v -> "write-off".equals(v.kind())), "the Outpost's write-off is priced: " + vs);
        Boost wo = goal.boosts(parked, me, s.ctx()).stream().filter(b -> WriteOffLeaf.NAME.equals(b.to())).findFirst().orElse(null);
        assertNotNull(wo, "a write-off ask: " + goal.boosts(parked, me, s.ctx()));
        assertEquals("out1", wo.params().get("stack"), "of the parked Outpost, not the empty Rocket slot");
    }

    /**
     * Change 92: a parked Outpost beside a Rocket stranded on its own (no relief ship on its way): the Outpost's write-off hands the goal
     * over to that Rocket and must still score as a gain (seed 85 P0 Y47-Y72, 2026-11-08: the write-off scored -0.03, the Crew waited 25 years).
     */
    @Test
    void aStrandedRocketBesideAParkedOutpostIsWrittenOffAndSoIsTheOutpost() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = at(s, "3", 0);
        int me = g.current;
        StuckShipGoal goal = goal(s.ctx(), g, 2);
        GameState parked = parkedWithReliefHand(s, goal, g);
        Player p = parked.players.get(me);
        p.hand.clear();
        p.aquas = 0;
        if (p.stacks.leo != null) p.stacks.leo.cards.removeIf(c -> c.crew == null);
        Stack stranded = Stack.at("7"); // a Lagrange point, no help point, no engine aboard
        stranded.cards.add(CardInst.patent("CD096", "w", 992200));
        p.stacks.rocket = stranded;
        StateOps.syncRocketDry(p);
        goal.realTurn(parked, me);
        assertTrue(goal.variants(parked, me).stream().noneMatch(v -> "rescue".equals(v.kind())), "no relief ship: " + goal.variants(parked, me));
        assertTrue(goal.strandedBeside(parked, me) > 0, "the stranded Rocket counts beside the Outpost");
        // Change 95: its write-off is a variant and an ask of its own (it holds the Rocket slot the relief ship needs).
        assertTrue(goal.variants(parked, me).stream().anyMatch(v -> "write-off".equals(v.kind()) && "rocket".equals(v.out())), "the Rocket's write-off: " + goal.variants(parked, me));
        assertTrue(goal.boosts(parked, me, s.ctx()).stream().anyMatch(b -> WriteOffLeaf.NAME.equals(b.to()) && "rocket".equals(b.params().get("stack"))), "asked of the Rocket");
        GameState freedRocket = Sim.copy(parked);
        freedRocket.players.get(me).stacks.rocket = null;
        assertTrue(goal.distance(freedRocket, me) < goal.distance(parked, me) - 1e-9, "the Rocket's write-off is a gain");
        GameState after = Sim.copy(parked);
        after.players.get(me).stacks.set("out1", null);
        assertTrue(goal.inTrouble(after, me), "the stranded Rocket is the goal's after the write-off");
        assertTrue(goal.distance(after, me) < goal.distance(parked, me) - 1e-9, "the write-off is a gain: " + goal.distance(parked, me) + " -> " + goal.distance(after, me));
    }

    /** The Rocket parked for its rescue with a Hand of thrusters and the money for the flight. */
    private static GameState parkedWithReliefHand(Fragment7Test.Setup s, StuckShipGoal goal, GameState g) {
        int me = g.current;
        reliefHand(g, me);
        g.players.get(me).aquas = 100;
        Boost park = goal.boosts(g, me, s.ctx()).stream().filter(b -> RescueLeaf.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the park: " + goal.variants(g, me)));
        return runRescue(s, g, park);
    }

    private static TransportGoal.Plan reliefPlan(StuckShipGoal goal, GameState g, GoalContext ctx) {
        List<Boost> asks = goal.boosts(g, g.current, ctx);
        Boost t = asks.stream().filter(b -> TransportGoal.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the relief transport: " + asks + " " + goal.variants(g, g.current)));
        return (TransportGoal.Plan) t.payload();
    }

    /** The Hand cards boosted to the Bank as the bot's boost does it. */
    private static void boost(GameState g, List<String> cards) {
        Player p = g.players.get(g.current);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (String id : cards) items.add(Map.of("handIdx", p.hand.indexOf(id)));
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, null, true).args());
    }

    /** The next Turn: a year on, the Sunspot Cube with it. */
    private static void nextTurn(GameState g) {
        g.turn = Turn.fresh();
        g.year++;
        g.cyclePos = (g.cyclePos + 1) % GameData.get().rules.cycle.size();
    }

    /** Seed 7 P0 Y58-Y68: the relief ship's cards boosted, the Hand empty or new, the goal forgot them and boosted the next Hand, five times over; nothing ever flew. */
    @Test
    void theCardsBoostedForTheReliefShipFlyToTheOutpost() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = at(s, "3", 0);
        g.cyclePos = 10; // the first blue year: the merged ship's way on from #3 needs blue past its first Turn (from position 1 it has none, sim-vs-real 02)
        int me = g.current;
        StuckShipGoal goal = goal(s.ctx(), g, 2);
        GameState st = parkedWithReliefHand(s, goal, g);
        TransportGoal.Plan first = reliefPlan(goal, st, s.ctx());
        assertFalse(first.cards().isEmpty(), "the Hand's cards are boosted first");

        Player p = st.players.get(me);
        boost(st, first.cards());
        nextTurn(st);
        for (String id : first.cards()) assertFalse(p.hand.contains(id), "boosted: " + id);
        List<String> boosted = goal.variants(st, me).get(0).cards();
        assertEquals(first.cards(), boosted, "the same cards: " + goal.variants(st, me));
        reliefHand(st, me); // a new Hand, thrusters again: the seed 7 loop boosted them too
        TransportGoal.Plan flight = reliefPlan(goal, st, s.ctx());
        assertTrue(flight.cards().isEmpty(), "nothing more is boosted: " + flight.cards());
        assertTrue(flight.flight().route() != null && flight.flight().route().start.equals(StateOps.bankNode(p)), "the relief ship leaves the Bank");

        boolean there = false;
        for (int turn = 0; turn < PARAMS.planner.maxTurns + 1 && !there; turn++) {
            GameState now = st;
            Boost t = goal.boosts(now, me, s.ctx()).stream().filter(b -> TransportGoal.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the flight goes on: " + goal.variants(now, me)));
            TransportGoal.Plan plan = (TransportGoal.Plan) t.payload();
            FlightLeaf leaf = new FlightLeaf(FlightLeaf.args("rocket", "3", null), PARAMS);
            leaf.begin(s.ctx());
            leaf.receive(st, me, List.of(Boost.of(t.from(), FlightLeaf.NAME, FlightLeaf.args("rocket", "3", null), Boost.Strength.HIGH, null).with(plan.flight())));
            List<MacroAction> legs = leaf.propose(st, me, s.ctx());
            assertEquals(1, legs.size(), "the leg: " + plan.flight().route());
            Simulator sim = new Simulator(st, me, PARAMS);
            assertTrue(legs.get(0).run(sim), legs.get(0).label());
            assertTrue(sim.hardViolations().isEmpty(), "no invariant: " + sim.hardViolations());
            st = sim.state();
            Stack r = st.players.get(me).stacks.rocket;
            assertNotNull(r, "the relief ship flies");
            assertTrue(r.cards.stream().noneMatch(c -> c.crew != null), "without the Crew");
            assertEquals(java.util.Set.copyOf(boosted), new java.util.HashSet<>(r.cards.stream().map(c -> c.id).toList()), "only the cards boosted for it");
            there = r.node.equals("3");
            nextTurn(st);
        }
        assertTrue(there, "the relief ship arrives");
        GameState arrived = st;
        Boost meet = goal.boosts(arrived, me, s.ctx()).stream().filter(b -> RescueLeaf.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the rendezvous: " + goal.variants(arrived, me)));
        assertEquals("rendezvous", meet.params().get("step"));
    }

    @Test
    void theCrewsTriangleDoesNotFlyTheReliefShip() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = at(s, "3", 0);
        int me = g.current;
        for (String deck : List.of("reactor", "radiator", "generator")) { // what seed 7 P0 boosted in Y68: cards no ship flies on without the Crew
            String id = g.decks.get(deck).remove(0);
            g.players.get(me).hand.add(id);
        }
        StuckShipGoal goal = goal(s.ctx(), g, 2);
        assertTrue(goal.active(g, me), goal.status(g, me));
        assertTrue(goal.variants(g, me).stream().noneMatch(v -> "rescue".equals(v.kind())), "no thruster, no relief ship: " + goal.variants(g, me));
    }

    /** The Turn ends of a route, as the Event Rolls find them. */
    private static List<String> turnEnds(RoutePlan r) {
        List<String> ends = new ArrayList<>();
        String at = r.start;
        for (int turn = 1; turn < r.turns; turn++) {
            for (RoutePlan.Leg l : r.movingLegs()) if (l.turn() == turn) at = l.to();
            ends.add(at);
        }
        return ends;
    }

    @Test
    void everyReliefRouteIsSureToArrive() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        var cycle = GameData.get().rules.cycle;
        int rescues = 0, waits = 0;
        for (int pos = 0; pos < cycle.size(); pos++) {
            GameState g = Fragment7Test.kitRocketAtHome(s, 0);
            int me = g.current;
            g.cyclePos = pos;
            Player p = g.players.get(me);
            String node = strandFar(g, me, s.ctx());
            assertNotNull(node, "a far Space where the Rocket is stuck");
            reliefHand(g, me);
            p.aquas = 100;
            StuckShipGoal goal = goal(s.ctx(), g, 2);
            StuckShipGoal.Variant v = goal.variants(g, me).stream().filter(x -> "rescue".equals(x.kind())).findFirst().orElse(null);
            if (v == null) continue;
            rescues++;
            if (v.delay() > 0) waits++;
            List<CardInst> ship = new ArrayList<>();
            for (String id : v.cards()) ship.add(CardInst.patent(id, "w", 0));
            assertEquals(0, BeltRisk.pFailOfWorst(ship, v.route().worstBelt), 1e-12, "no Belt Roll can take a card: " + v);
            List<String> ends = turnEnds(v.route());
            boolean glitchable = false;
            for (int i = 0; i < ends.size(); i++) {
                var space = cycle.get((pos + v.delay() + i + 1) % cycle.size());
                if (space.event() && "red".equals(space.season())) assertFalse(FlareShelter.canLoseAny(g, p, ship, ends.get(i)), "no flare can take a card at " + ends.get(i) + ": " + v);
                glitchable |= space.event();
                for (RoutePlan.Leg l : v.route().movingLegs()) if (glitchable && l.turn() > i + 1) for (String step : l.steps()) {
                    String t = GameData.get().map.node(step).t;
                    assertFalse("flyby".equals(t) || "venus".equals(t), "no flyby after an Event Roll: " + v);
                }
            }
        }
        System.out.println("relief routes over the cycle: " + rescues + " of " + cycle.size() + ", waiting " + waits);
    }

    @Test
    void aReliefShipWaitsAtTheBankForARouteSureToArrive() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        int waited = 0;
        for (int pos = 0; pos < GameData.get().rules.cycle.size(); pos++) {
            GameState g = at(s, "3", 0);
            int me = g.current;
            g.cyclePos = pos;
            g.anarchy = true; // no faction privilege: the case whose route needs a flyby after an Event Roll in some years
            g.players.get(me).stacks.rocket.cards.removeIf(c -> c.crew == null); // the Crew alone: the merged ship gets home from any year
            StateOps.syncRocketDry(g.players.get(me));
            reliefHand(g, me);
            g.players.get(me).aquas = 100;
            StuckShipGoal goal = goal(s.ctx(), g, 2);
            StuckShipGoal.Variant v = goal.variants(g, me).stream().filter(x -> "rescue".equals(x.kind())).findFirst().orElse(null);
            if (v == null || v.delay() == 0) continue;
            waited++;
            Player p = g.players.get(me);
            int uid = 990300;
            for (String id : v.cards()) if (p.hand.remove(id)) p.stacks.get(BernalStack.homeKey(p)).cards.add(CardInst.patent(id, "w", uid++)); // boosted
            Boost park = goal.boosts(g, me, s.ctx()).stream().filter(b -> RescueLeaf.NAME.equals(b.to())).findFirst().orElseThrow();
            GameState st = runRescue(s, g, park);
            st.pending = null; // the vote Anarchy opened is not this test's
            List<Boost> asks = goal.boosts(st, me, s.ctx());
            assertTrue(asks.stream().noneMatch(b -> TransportGoal.NAME.equals(b.to())), "no flight before its year: " + goal.variants(st, me));
            int delay = goal.variants(st, me).get(0).delay();
            assertTrue(delay > 0, "still waiting: " + goal.variants(st, me));
            for (int y = 0; y < delay; y++) nextTurn(st);
            assertEquals(0, goal.variants(st, me).get(0).delay(), "its year: " + goal.variants(st, me));
            assertNotNull(reliefPlan(goal, st, s.ctx()).flight().route(), "it leaves");
        }
        assertTrue(waited > 0, "some year of the cycle has no route sure to arrive to this Space");
    }

    @Test
    void aReliefShipWithoutTheMoneyForItsFlightStaysAtTheBank() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = at(s, "3", 0);
        g.cyclePos = 10; // the first blue year: the merged ship's way on from #3 needs blue past its first Turn (from position 1 it has none, sim-vs-real 02)
        int me = g.current;
        StuckShipGoal goal = goal(s.ctx(), g, 2);
        GameState st = parkedWithReliefHand(s, goal, g);
        Player p = st.players.get(me);
        boost(st, reliefPlan(goal, st, s.ctx()).cards());
        nextTurn(st);
        p.aquas = 0;
        List<Boost> asks = goal.boosts(st, me, s.ctx());
        StuckShipGoal.Variant v = goal.variants(st, me).get(0);
        assertEquals("rescue", v.kind(), "the rescue stays planned: " + v);
        assertTrue(v.tanks() + v.fts() > 0, "the flight costs money: " + v);
        assertTrue(asks.stream().noneMatch(b -> TransportGoal.NAME.equals(b.to())), "no flight without its money: " + asks);
        assertTrue(asks.stream().anyMatch(b -> AquasLeaf.NAME.equals(b.to())), "the money is asked for: " + asks);
    }
}
