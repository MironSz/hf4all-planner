package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.CubesLeaf;
import com.hf4all.game.bot.goals.leaf.ElevatorLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.data.Rules;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Elevators;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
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
 * Fragment 6 (BOT-KONCEPCJA-3, section 8.6): the Crew's way to its own Bank node, the factory kit's rendezvous and its write-off,
 * the Powersat factor of the site map, and the importance and boosts of the new strategic goals.
 */
class Fragment6Test {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GoalContext begin(com.hf4all.game.bot.Goal... goals) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goals));
        return planner.context();
    }

    private static List<Boost> to(List<Boost> boosts, String target) { return boosts.stream().filter(b -> b.to().equals(target)).toList(); }

    /** The Crew moved from where it stands into a Rocket at {@code node} with {@code fuel} water tanks. */
    private static Stack crewRocketAt(GameState g, int me, String node, int fuel) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(node);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        if (fuel > 0) FuelTrack.addFuel(r.fuel, fuel, "water");
        return r;
    }

    /** A Factory of ours on {@code site}. */
    private static void factory(GameState g, int me, String site) {
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
    }

    /* ---------------------------------------------------------------- A1: the Crew home */

    @Test
    void theCrewInLeoFliesTheLastHopToTheHomeBernalWithTheFuelAboard() {
        GameState g = FactoryNetworkGoalTest.home(); // the Home Bernal anchored at 91
        int me = g.current;
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        assertFalse(bank.equals(GameData.get().map.leo), "the Bank node is the Home Bernal");
        crewRocketAt(g, me, GameData.get().map.leo, 0);
        CrewHomeGoal home = new CrewHomeGoal(PARAMS);
        begin(home);
        assertTrue(home.distance(g, me) > 0, "LEO is not home with a Home Bernal");
        // 2B3a: with a Home Bernal the Aquas are not available in LEO - an empty tank buys no fuel there.
        assertTrue(to(home.boosts(g, me, null), FlightLeaf.NAME).isEmpty(), "no flight on an empty tank: " + home.boosts(g, me, null));
        FuelTrack.addFuel(p.stacks.rocket.fuel, 6, "water");
        begin(home);
        List<Boost> fly = to(home.boosts(g, me, null), FlightLeaf.NAME);
        assertEquals(1, fly.size(), "the flight home: " + home.boosts(g, me, null));
        assertEquals(bank, fly.get(0).params().get("to"), "to the Bank node, never to any Bank");
        FlightLeaf.Plan plan = (FlightLeaf.Plan) fly.get(0).payload();
        assertEquals(bank, plan.route().end);
        assertEquals(0, plan.tanks(), "no tanks bought in LEO");
        Stack r = p.stacks.rocket;
        r.node = bank;
        assertEquals(0, home.distance(g, me), 1e-9);
    }

    /* ---------------------------------------------------------------- A2: the kit's rendezvous */

    /** The kit boosted to the Home Bernal with the Crew there, then the Crew away in its Rocket. */
    private static FactoryNetworkGoal kitBoostedCrewAway(GameState g, int me) {
        FactoryNetworkGoal goal = FactoryNetworkGoalTest.goal();
        Player p = g.players.get(me);
        FactoryNetworkGoalTest.kitInHand(goal, g, me);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) items.add(Map.of("handIdx", i));
        p.aquas = 40;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, null, true).args());
        p.aquas = 30;
        g.turn = com.hf4all.game.model.Turn.fresh();
        crewRocketAt(g, me, "116", 10);
        return goal;
    }

    @Test
    void theKitWaitsForTheRocketAndIsWrittenOffAfterMaxWaitTurns() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        FactoryNetworkGoal goal = kitBoostedCrewAway(g, me);
        assertTrue(goal.assess(g, me).detail().startsWith(FactoryNetworkGoal.WAITS), goal.assess(g, me).detail());
        List<Boost> bs = goal.boosts(g, me, null);
        Boost t = to(bs, TransportGoal.NAME).stream().filter(b -> "kit".equals(b.params().get("cargo"))).findFirst().orElseThrow(() -> new AssertionError("the kit's transport: " + bs));
        assertEquals(StateOps.bankNode(g.players.get(me)), t.params().get("to"));
        assertTrue(to(bs, WriteOffLeaf.NAME).isEmpty(), "no write-off yet");
        // The transport asks the Crew home first.
        TransportGoal transport = new TransportGoal(TransportGoal.args("kit", "rocket", t.params().get("to"), null), PARAMS);
        transport.begin(begin(goal));
        transport.receive(g, me, List.of(t));
        List<Boost> tb = transport.boosts(g, me, null);
        assertEquals(1, tb.size(), "only the Crew home: " + tb);
        assertEquals(CrewHomeGoal.ID, tb.get(0).to());
        assertEquals(Boost.Strength.HIGH, tb.get(0).strength());
        // The real Turns pass: after transport.maxWaitTurns the kit's cards are written off to the Hand.
        int start = g.year;
        for (int y = 0; y <= PARAMS.transport.maxWaitTurns + 1; y++) {
            g.year = start + y;
            goal.realTurn(g, me);
        }
        // Change 198: while the Rocket has a way home the kit keeps waiting at the Bank (its boost is not thrown away).
        assertTrue(goal.rocketWayHome(g, me), "the Crew's Rocket at 116 on 10 fuel flies home");
        assertTrue(to(goal.boosts(g, me, null), WriteOffLeaf.NAME).isEmpty(), "no write-off while the Rocket can come home");
        // The Rocket on a dry Site (Eureka, hydration 0) with an empty tank: no liftoff and no refuel, no way home - the kit is written off to the Hand.
        Stack dry = g.players.get(me).stacks.rocket;
        dry.node = "4";
        com.hf4all.game.engine.FuelTrack.burn(dry.fuel, com.hf4all.game.engine.FuelTrack.fuelSteps(dry.fuel));
        assertFalse(goal.rocketWayHome(g, me), "an empty tank on a dry Site");
        List<Boost> late = to(goal.boosts(g, me, null), WriteOffLeaf.NAME);
        assertFalse(late.isEmpty(), "the kit is written off after waiting");
        assertEquals("only", late.get(0).params().get("cards"));
        assertNotNull(late.get(0).params().get("uids"), "only the kit's cards");
    }

    /* ---------------------------------------------------------------- B7: Powersat */

    @Test
    void thePowersatGoalRaisesTheInnerSitesOfTheSiteMap() {
        FactoryNetworkGoal fn = FactoryNetworkGoalTest.goal();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Map<String, Double> before = Map.copyOf(fn.siteMap(g, me, null));
        fn.receive(g, me, List.of(Boost.of(GoalId.of(PowersatGoal.ID), FactoryNetworkGoal.ID, Map.of("powersat", "yes"), Boost.Strength.MID, null)));
        Map<String, Double> after = fn.siteMap(g, me, null);
        int inner = 0;
        for (Map.Entry<String, Double> e : after.entrySet()) {
            String z = GameData.get().map.node(e.getKey()).z;
            double was = before.get(e.getKey());
            if (FactoryNetworkGoal.POWERSAT_ZONES.contains(z)) { inner++; assertEquals(was * (1 + PARAMS.siteMap.wPowersat), e.getValue(), 1e-9, e.getKey()); }
            else assertEquals(was, e.getValue(), 1e-9, e.getKey());
        }
        assertTrue(inner > 0);
        assertFalse(FactoryNetworkGoal.powersatSites().isEmpty());
    }

    @Test
    void aSolarRocketWantsThePowersat() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        PowersatGoal goal = new PowersatGoal(PARAMS);
        begin(goal);
        assertFalse(goal.active(g, me), "no solar engine");
        Stack r = crewRocketAt(g, me, GameData.get().map.leo, 4);
        String solar = null;
        for (String d : List.of("thruster", "generator")) for (String id : g.decks.get(d)) if (solar == null && Cards.sideStats(id, "w").isSolar()) solar = id;
        assertNotNull(solar, "a Solar-Powered card");
        r.cards.add(CardInst.patent(solar, "w", Operations.newUid(g)));
        StateOps.syncRocketDry(g.players.get(me));
        assertTrue(goal.active(g, me));
        assertTrue(goal.importance(g, me) > 0);
        List<Boost> bs = goal.boosts(g, me, null);
        assertEquals(1, bs.size());
        assertEquals(FactoryNetworkGoal.ID, bs.get(0).to());
        assertEquals("yes", bs.get(0).params().get("powersat"));
    }

    /* ---------------------------------------------------------------- B5, B6, B8, B9 */

    @Test
    void theFreighterGoalResearchesAFreighterForOurFactory() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        FreighterGoal goal = new FreighterGoal(PARAMS);
        begin(goal);
        assertFalse(goal.active(g, me), "no Factory");
        String site = GameData.get().map.sites().stream().filter(n -> n.size > 2).findFirst().orElseThrow().id;
        factory(g, me, site);
        assertTrue(goal.active(g, me));
        assertEquals(FreighterGoal.STAGES, goal.stagesLeft(g, me));
        assertTrue(goal.boosts(g, me, null).stream().anyMatch(b -> "freighter".equals(b.params().get("deck"))), "the research: " + goal.boosts(g, me, null));
        String card = g.decks.get("freighter").remove(0);
        g.players.get(me).hand.clear();
        g.players.get(me).hand.add(card);
        assertEquals(List.of("boosted", "working"), goal.stagesLeft(g, me));
        assertTrue(goal.boosts(g, me, null).stream().anyMatch(b -> site.equals(b.params().get("site"))), "the ET production at our Factory");
    }

    @Test
    void theElevatorGoalAsksTheEpicHazardAtOurFactory() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        ElevatorGoal goal = new ElevatorGoal(PARAMS);
        begin(goal);
        assertFalse(goal.active(g, me));
        Rules.Elevator e = Elevators.all().stream().filter(x -> x.module() == null && GameData.get().map.isSite(x.a())).findFirst().orElseThrow();
        factory(g, me, e.a());
        assertTrue(goal.active(g, me));
        assertEquals(PARAMS.elevator.priority, goal.importance(g, me), 1e-9);
        assertTrue(goal.distance(g, me) > 0);
        List<Boost> bs = goal.boosts(g, me, null);
        assertEquals(e.a(), to(bs, ElevatorLeaf.NAME).get(0).params().get("site"));
        assertEquals("1", to(bs, CubesLeaf.NAME).get(0).params().get("n"));
    }

    @Test
    void theGwRocketGoalNeedsAFactoryThatMakesTheGw() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        com.hf4all.game.model.Player p = g.players.get(me);
        StateOps.CrewLoc cl = StateOps.crewLocation(g, p);
        com.hf4all.game.model.CardInst crew = p.stacks.get(cl.key()).cards.remove(cl.idx());
        StateOps.syncFuelDry(p, cl.key());
        p.stacks.rocket = com.hf4all.game.model.Stack.at(StateOps.bankNode(p));
        p.stacks.rocket.cards.add(crew);
        StateOps.syncRocketDry(p);
        List<String> deck = g.decks.get("gw");
        deck.remove(GwScenarioChecks.VISTA);
        deck.add(0, GwScenarioChecks.VISTA); // VISTA D-T Inertial Fusion: Black-Side H
        GwRocketGoal goal = new GwRocketGoal(PARAMS);
        begin(goal);
        assertFalse(goal.active(g, me), "no Factory of ours makes the VISTA");
        GameMap.Node h = GameData.get().map.sites().stream().filter(n -> "H".equals(n.spec)).findFirst().orElseThrow();
        factory(g, me, h.id);
        assertTrue(goal.active(g, me), "an H Factory makes the VISTA on top of the deck");
        assertEquals(GwRocketGoal.STAGES, goal.stagesLeft(g, me));
        List<Boost> bs = goal.boosts(g, me, null);
        assertEquals("yes", to(bs, GoodRocketGoal.NAME).get(0).params().get("gw"));
        // The good rocket's GW instance researches the GW thruster.
        GoodRocketGoal gw = new GoodRocketGoal(Map.of("gw", "yes"), PARAMS);
        assertFalse(gw.satisfies(g, me, gw.params()));
        assertTrue(gw.distance(g, me) > 0);
        // In the Hand: its supports, and the Rocket to the H Factory to make it; the card is worth keeping.
        deck.remove(GwScenarioChecks.VISTA);
        p.hand.add(GwScenarioChecks.VISTA);
        assertEquals(List.of("made", "operational", "isotopes"), goal.stagesLeft(g, me));
        assertTrue(goal.cardValue(g, me, GwScenarioChecks.VISTA) > 0, "a GW we can make is not for sale");
        bs = goal.boosts(g, me, null);
        assertEquals(1, to(bs, SupportChainGoal.NAME).size(), "the VISTA's supports: " + bs);
    }

    @Test
    void thePromotionsGoalAsksAFactoryOfTheDomeType() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        PromotionsGoal goal = new PromotionsGoal(PARAMS);
        begin(goal);
        int before = PromotionsGoal.promotable(g, me).size();
        Player p = g.players.get(me);
        CardInst domed = null;
        for (String d : StateOps.patentDecks(g)) for (String id : g.decks.get(d)) {
            CardInst c = CardInst.patent(id, "b", Operations.newUid(g));
            if (domed == null && Promotion.domeOf(c) != null && Promotion.domeOf(c).spec != null) domed = c;
        }
        assertNotNull(domed, "a Black-Side card with a dome");
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        p.stacks.get(loc.key()).cards.add(domed);
        assertTrue(goal.active(g, me));
        // change 163 (gw-tw-03): a GW card weighs gwRocket.priority (its TW promotion is the GW path's last stage)
        double w = com.hf4all.game.engine.Isotope.isGw(domed) ? PARAMS.gwRocket.priority : PARAMS.promotions.priority;
        assertEquals(PARAMS.promotions.priority * before + w, goal.importance(g, me), 1e-9);
        List<Boost> bs = goal.boosts(g, me, null);
        String spec = Promotion.domeOf(domed).spec;
        assertTrue(to(bs, FactoryNetworkGoal.ID).stream().anyMatch(b -> spec.equals(b.params().get("type"))), "a Factory of the dome's type: " + bs);
    }
}
