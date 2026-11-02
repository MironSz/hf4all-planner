package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BeltRisk;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.TestRoutes;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

/**
 * The second round of three games: the Crew parked halfway by its own way home, a Crew priced as a big loss though it returns to the
 * Bank, a flight under way called stuck, the Belt Roll read in another season than the one it is flown in.
 */
class SecondRoundFixesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GoalPlanner planner(BotParams params, com.hf4all.game.bot.Goal... goals) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goals));
        return planner;
    }

    /** Moves the Crew out of its stack into a Rocket at {@code node}. */
    private static CardInst crewAt(GameState g, int me, String node) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(node);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        return crew;
    }

    /* ------------------------------------------------------------------------------ the Crew's price */

    @Test
    void theCrewIsNoBeltOrFlareRiskUnlessItCarriesAChit() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        CardInst crew = crewAt(g, me, StateOps.bankNode(p));
        assertEquals(0, BeltRisk.pFail(List.of(crew), roll -> 99, null), 1e-9, "it goes back to the Bank (B6a)");
        assertEquals(0, FlareShelter.exposed(p, List.of(crew), "80", 99));
        crew.glory = "earth";
        assertEquals(1, BeltRisk.pFail(List.of(crew), roll -> 99, null), 1e-9, "the chit loses its VP");
        assertEquals(1, FlareShelter.exposed(p, List.of(crew), "80", 99));
    }

    /* ------------------------------------------------------------------------------ the way home */

    @Test
    void theWayHomeHasNoImportanceOfItsOwnWhileTheCrewChasesATarget() {
        CrewHomeGoal home = new CrewHomeGoal(PARAMS);
        ClaimsGloryGoal claims = new ClaimsGloryGoal(PARAMS);
        planner(PARAMS, home, claims);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        crewAt(g, me, StateOps.bankNode(g.players.get(me)));
        assertTrue(claims.chasing(g, me), claims.status(g, me));
        assertEquals(0, home.importance(g, me), 1e-9);

        CrewHomeGoal alone = new CrewHomeGoal(PARAMS);
        planner(PARAMS, alone);
        assertEquals(PARAMS.crewHome.priority, alone.importance(g, me), 1e-9, "no target: the way home is the goal");
    }

    @Test
    void aTargetPaysForItsWholeRoundTrip() {
        ClaimsGloryGoal goal = new ClaimsGloryGoal(PARAMS);
        assertTrue(goal.worthIt(new ClaimsGloryGoal.Target("3", "glory", 3, 2.9, null, null, 0)));
        assertFalse(goal.worthIt(new ClaimsGloryGoal.Target("3", "glory", 3, 3.0, null, null, 0)));
        assertTrue(goal.worthIt(new ClaimsGloryGoal.Target("3", "home", 0, 3.0, null, null, 0)), "the way home is no trip out");
    }

    @Test
    void noFlightIsAskedToATargetThatDoesNotPay() {
        BotParams dear = BotParams.defaults();
        dear.weights.turn = 5; // no round trip pays at this price of a Turn
        CrewHomeGoal home = new CrewHomeGoal(dear);
        ClaimsGloryGoal goal = new ClaimsGloryGoal(dear);
        GoalPlanner planner = planner(dear, home, goal);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        crewAt(g, me, StateOps.bankNode(g.players.get(me)));
        assertNotNull(goal.chase(g, me), "a target is still priced");
        assertFalse(goal.chasing(g, me), goal.status(g, me));
        for (Boost b : goal.boosts(g, me, planner.context())) assertFalse(FlightLeaf.NAME.equals(b.to()), b.toString());
        assertEquals(dear.crewHome.priority, home.importance(g, me), 1e-9, "and the way home keeps its importance");
    }

    /* ------------------------------------------------------------------------------ the stuck ship */

    @Test
    void aFlightUnderWayIsNotStuck() {
        GoalPlanner planner = planner(PARAMS, new HomeBernalGoal(PARAMS));
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        crewAt(g, me, StateOps.bankNode(g.players.get(me)));
        String node = Fragment9Test.strandFar(g, me, planner.context());
        assertNotNull(node, "a Space where the Rocket is stuck");
        Stack r = g.players.get(me).stacks.rocket;
        RoutePlan rest = TestRoutes.oneLeg(node, List.of("80"), 0);
        planner.context().remember("rocket", node, FuelTrack.fuelSteps(r.fuel), g.cyclePos, rest);
        planner.context().memo().clear();
        assertFalse(StuckShipGoal.stuck(g, me, planner.context(), "rocket", PARAMS), "its route to the destination is still good");
        planner.context().forget("rocket", node, FuelTrack.fuelSteps(r.fuel));
        planner.context().memo().clear();
        assertTrue(StuckShipGoal.stuck(g, me, planner.context(), "rocket", PARAMS), "no route left");
    }

    /* ------------------------------------------------------------------------------ the price of a belt's loss */

    /** The Bernal with its generator at 91, the goal bound to a planner. */
    private static final class Bernal {
        final BotParams params = BernalBeltTest.params();
        final HomeBernalGoal goal = new HomeBernalGoal(params);
        final GoalPlanner planner = planner(params, goal);
        final GameState g = BernalBeltTest.at91(false);
        final int me = g.current;
        final Stack stack = BernalKit.bernalStack(g.players.get(me));
        final String key = BernalKit.keyOf(g.players.get(me), stack);
        final CardInst generator = stack.cards.stream().filter(c -> !com.hf4all.game.engine.BernalStack.isBernalCard(c)).findFirst().orElseThrow();
        final CardInst card = stack.cards.stream().filter(com.hf4all.game.engine.BernalStack::isBernalCard).findFirst().orElseThrow();
    }

    @Test
    void aSupportLostInABeltCostsItsFerryAndTheBernalCardTheRebuild() {
        Bernal b = new Bernal();
        double rebuild = b.goal.rebuild(b.g, b.me, b.key);
        double ferry = b.goal.beltLoss(b.g, b.me, b.key, "93", List.of(b.generator));
        assertTrue(ferry > 0 && ferry < rebuild, "the generator is back in the Hand, the Rocket takes it there: " + ferry + " < " + rebuild);
        assertTrue(ferry < PARAMS.homeBernal.homeValue, "not the whole Home");
        assertEquals(rebuild, b.goal.beltLoss(b.g, b.me, b.key, "93", List.of(b.card)), 1e-9);
        assertTrue(b.g.players.get(b.me).hand.isEmpty() || !b.g.players.get(b.me).hand.contains(b.generator.id), "priced on a copy");
        assertEquals(2, b.stack.cards.size(), "priced on a copy");
    }

    @Test
    void aFerryCheaperThanTheRebuildIsNotWrittenOff() {
        Bernal b = new Bernal();
        b.stack.node = "93";
        com.hf4all.game.engine.Actions.decommission(b.g, b.me, b.key, b.stack.cards.indexOf(b.generator), com.hf4all.game.engine.Actions.Decom.of(true, true, "radiation belt"));
        assertTrue(b.g.players.get(b.me).hand.contains(b.generator.id), "a belt's loss goes to the Hand");
        HomeBernalGoal.Assessment a = b.goal.assess(b.g, b.me);
        assertEquals(-1, a.stage(), a.detail());
        assertTrue(a.price() < b.goal.rebuild(b.g, b.me, b.key), a.detail());
        List<Boost> asks = b.goal.boosts(b.g, b.me, b.planner.context());
        for (Boost x : asks) assertFalse(com.hf4all.game.bot.goals.leaf.WriteOffLeaf.NAME.equals(x.to()), "the repair is cheaper: " + x + " " + a.detail());
        assertTrue(asks.stream().anyMatch(x -> TransportGoal.NAME.equals(x.to())), "the ferry is asked: " + asks);

        Player p = b.g.players.get(b.me);
        StateOps.CrewLoc loc = StateOps.crewLocation(b.g, p);
        p.stacks.get(loc.key()).cards.remove(loc.idx()); // no Crew to fly the ferry: only the rebuild is left
        HomeBernalGoal.Assessment noFerry = b.goal.assess(b.g, b.me);
        assertEquals(b.goal.rebuild(b.g, b.me, b.key), noFerry.price(), 1e-9, noFerry.detail());
        assertTrue(b.goal.boosts(b.g, b.me, b.planner.context()).stream().anyMatch(x -> com.hf4all.game.bot.goals.leaf.WriteOffLeaf.NAME.equals(x.to())), "now the write-off is asked");
    }

    /* ------------------------------------------------------------------------------ the belt limit */

    @Test
    void theFirstLegIsReadInTheSeasonItIsFlownIn() {
        GameState g = BernalBeltTest.at91(false);
        int me = g.current;
        Player p = g.players.get(me);
        List<CardInst> cards = BernalKit.bernalStack(p).cards;
        RoutePlan viaBelt = TestRoutes.oneLeg("91", List.of("93", "80"), 0);
        double red = BeltRisk.pFailNow(g, p, cards, viaBelt, 1);
        assertTrue(red > 0, "the Belt Roll in the red: 1d6 - 1 + 2");
        assertEquals(0, BeltRisk.pFailOfWorst(cards, viaBelt.worstBelt), 1e-9, "while the planner, for a later season, saw none");
        var rules = GameData.get().rules;
        for (int c = 0; c < 12; c++) if (!"red".equals(rules.seasonAt(c))) { g.cyclePos = c; break; }
        assertTrue(BeltRisk.pFailNow(g, p, cards, viaBelt, 1) < red, "another season, another chance");
        assertEquals(0, BeltRisk.pFailNow(g, p, cards, TestRoutes.oneLeg("91", List.of("80"), 0), 1), 1e-9, "no belt on the leg");
    }
}
