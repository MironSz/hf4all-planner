package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What three 2-player games with Modules 0, 1, 2 went wrong on: a stack written off that seemed to have delivered, the Crew flown
 * off without the kit, trips with no way back, the trips locked while the Bernal's boost was far off, no goal after the first Factory.
 */
class ThreeGamesFixesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final Currency CUR = new Currency(PARAMS);

    private static GoalPlanner planner(BotParams params, com.hf4all.game.bot.Goal... goals) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goals));
        return planner;
    }

    private static TransportGoal transport(GoalPlanner planner, BotParams params, Map<String, String> args) {
        TransportGoal t = new TransportGoal(args, params);
        t.begin(planner.context());
        return t;
    }

    /** Moves the Crew out of its stack into a Rocket at {@code node}. */
    private static void crewAt(GameState g, int me, String node) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(node);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
    }

    private static void ownFactory(GameState g, int me, String node) {
        Site s = StateOps.site(g, node);
        s.claim = me;
        s.factory = true;
    }

    private static List<String> freeSites(FactoryNetworkGoal goal, GameState g, int me) {
        List<String> sites = new ArrayList<>(goal.siteMap(g, me, null).keySet());
        assertTrue(sites.size() >= 2, "Sites to build on: " + sites);
        return sites;
    }

    /* ------------------------------------------------------------------------------ the transport */

    @Test
    void aStackWrittenOffHasNotDeliveredItsCargo() {
        BotParams params = BernalBeltTest.params();
        HomeBernalGoal goal = new HomeBernalGoal(params);
        GoalPlanner planner = planner(params, goal);
        GameState g = BernalBeltTest.at91(false);
        int me = g.current;
        Player p = g.players.get(me);
        String fig = BernalKit.keyOf(p, BernalKit.bernalStack(p));
        Boost ask = null;
        for (Boost b : goal.boosts(g, me, planner.context()))
            if (b.payload() instanceof TransportGoal.Plan pl && pl.flight() != null && pl.flight().route() != null && ask == null) ask = b;
        assertTrue(ask != null, "the Bernal's flight home");
        int turns = ((TransportGoal.Plan) ask.payload()).flight().route().turns;
        TransportGoal t = transport(planner, params, ask.params());
        t.receive(g, me, List.of(ask));
        assertTrue(t.distance(g, me) >= new Currency(params).turns(turns) - 1e-9, "the flight ahead");

        p.stacks.set(fig, null);
        Currency cur = new Currency(params);
        assertTrue(t.distance(g, me) >= cur.turns(1 + turns) - 1e-9, "the stack gone, its flight still ahead: " + t.distance(g, me));
        assertEquals(cur.turns(1), transport(planner, params, ask.params()).distance(g, me), 1e-9, "no route asked for: a boost away, as before");
    }

    @Test
    void aRouteHomeKeepsTheBernalFromTheWriteOff() {
        BotParams params = BernalBeltTest.params();
        HomeBernalGoal goal = new HomeBernalGoal(params);
        GoalPlanner planner = planner(params, goal);
        GameState g = BernalBeltTest.at91(false);
        int me = g.current;
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(4, a.stage(), a.detail());
        for (Boost b : goal.boosts(g, me, planner.context()))
            assertFalse(WriteOffLeaf.NAME.equals(b.to()), "with a route the belt's risk is the flight's, no reason to write the Bernal off: " + b + " " + a.detail());
    }

    @Test
    void aKitLeftBehindCountsTheWayHomeFirst() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        GoalPlanner planner = planner(PARAMS, new HomeBernalGoal(PARAMS));
        String to = "80";
        String bank = StateOps.bankNode(g.players.get(me));
        crewAt(g, me, bank);
        assertEquals(transport(planner, PARAMS, TransportGoal.args("support", "rocket", to, null)).distance(g, me),
                transport(planner, PARAMS, TransportGoal.args("kit", "rocket", to, null)).distance(g, me), 1e-9, "at the Bank the kit waits for nothing");

        g.players.get(me).stacks.rocket.node = GameData.get().map.leo.equals(bank) ? "91" : GameData.get().map.leo;
        double kit = transport(planner, PARAMS, TransportGoal.args("kit", "rocket", to, null)).distance(g, me);
        double other = transport(planner, PARAMS, TransportGoal.args("support", "rocket", to, null)).distance(g, me);
        assertTrue(kit > other, "the way home comes on top of the flight: " + kit + " > " + other);
    }

    /* ------------------------------------------------------------------------------ claims and glory */

    @Test
    void aTargetWithNoWayBackIsOneWayUnlessAFactoryOfOursStandsThere() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        String site = freeSites(FactoryNetworkGoalTest.goal(), g, me).get(0);
        ClaimsGloryGoal.Target noWayBack = new ClaimsGloryGoal.Target(site, "claim", 1, 1, null, null, 2);
        assertTrue(ClaimsGloryGoal.oneWay(g, me, noWayBack));
        assertFalse(ClaimsGloryGoal.oneWay(g, me, new ClaimsGloryGoal.Target(site, "home", 1, 1, null, null, 0)), "the way home is no trip out");
        ownFactory(g, me, site);
        assertFalse(ClaimsGloryGoal.oneWay(g, me, noWayBack), "a Factory of ours refuels the way back");
    }

    @Test
    void noFlightIsAskedToAOneWayTarget() {
        HomeBernalGoal bernal = new HomeBernalGoal(PARAMS);
        ClaimsGloryGoal goal = new ClaimsGloryGoal(PARAMS);
        GoalPlanner planner = planner(PARAMS, bernal, goal);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        List<String> oneWay = new ArrayList<>();
        for (ClaimsGloryGoal.Target t : goal.targets(g, me)) if (ClaimsGloryGoal.oneWay(g, me, t)) oneWay.add(t.node());
        for (Boost b : goal.boosts(g, me, planner.context()))
            if (FlightLeaf.NAME.equals(b.to())) assertFalse(oneWay.contains(b.params().get("to")), b + " is one way: " + oneWay);
    }

    @Test
    void theCrewFliesWhileTheBernalsBoostIsFarOff() {
        HomeBernalGoal bernal = new HomeBernalGoal(PARAMS);
        ClaimsGloryGoal goal = new ClaimsGloryGoal(PARAMS);
        planner(PARAMS, bernal, goal);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        ClaimsGloryGoalTest.bundleInHand(g, me);
        assertEquals(3, bernal.assess(g, me).stage());
        assertFalse(goal.active(g, me), "the money in hand: the Crew stays home");

        p.aquas = 0;
        int need = bernal.moneyShort(g, me);
        assertTrue(need > PARAMS.claimsGlory.homeSavingShort, "the bundle costs " + need);
        assertEquals(3, bernal.assess(g, me).stage());
        assertTrue(goal.active(g, me), need + " Aquas short: a trip costs the Bernal no Turn");

        p.aquas = need - PARAMS.claimsGlory.homeSavingShort;
        assertEquals(PARAMS.claimsGlory.homeSavingShort, bernal.moneyShort(g, me));
        assertFalse(goal.active(g, me), "within the saving: the Crew stays home");
    }

    /* ------------------------------------------------------------------------------ the factories */

    @Test
    void everyNextFactoryIsWorthItsShareAndNoLimitClosesTheGoal() {
        FactoryNetworkGoal goal = FactoryNetworkGoalTest.goal();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        List<String> sites = freeSites(goal, g, me);
        double first = goal.importance(g, me);
        assertTrue(goal.distance(g, me) > 0);

        ownFactory(g, me, sites.get(0));
        assertTrue(goal.active(g, me), "open for the next one");
        assertEquals(first * PARAMS.factoryNetwork.nextFactoryShare, goal.importance(g, me), 1e-9);
        assertTrue(goal.assess(g, me).stage() != 0, goal.assess(g, me).detail());
        assertTrue(goal.distance(g, me) > 0, "a next Factory to pursue");

        for (int i = 1; i < 4; i++) ownFactory(g, me, sites.get(i));
        assertTrue(goal.active(g, me), "only the free cubes close it");
        assertEquals(first * Math.pow(PARAMS.factoryNetwork.nextFactoryShare, 4), goal.importance(g, me), 1e-9);
        assertTrue(goal.distance(g, me) > 0, "a next Factory to pursue");
    }

    @Test
    void aCrewWithNoNextKitIsIdleForAColony() {
        ColoniesGoal goal = new ColoniesGoal(PARAMS);
        FactoryNetworkGoal network = new FactoryNetworkGoal(PARAMS);
        planner(PARAMS, goal, network);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        crewAt(g, me, StateOps.bankNode(g.players.get(me)));
        goal.realTurn(g, me);
        assertFalse(goal.active(g, me), "the first Factory calls on the Crew");
        ownFactory(g, me, freeSites(FactoryNetworkGoalTest.goal(), g, me).get(0));
        goal.realTurn(g, me);
        assertTrue(goal.active(g, me), "no kit for the next one yet: " + network.assess(g, me).detail());
    }

    @Test
    void buildingAFactoryIsNotALossThoughTheNextOneOpens() {
        FactoryNetworkGoal goal = FactoryNetworkGoalTest.goal();
        GameState before = FactoryNetworkGoalTest.home();
        int me = before.current;
        GameState after = FactoryNetworkGoalTest.home();
        assertEquals(0, goal.manualScore(before, after, null, me), 1e-9, "no Factory built");
        ownFactory(after, me, freeSites(goal, after, me).get(0));
        double opened = goal.distance(after, me);
        assertEquals(Math.min(10, Currency.capped(opened)), goal.manualScore(before, after, null, me), 1e-9);
        assertTrue(goal.manualScore(before, after, null, me) > 0);
    }

    /* ------------------------------------------------------------------------------ the Colonies */

    @Test
    void anIdleCrewFoundsAColonyEarly() {
        ColoniesGoal goal = new ColoniesGoal(PARAMS);
        planner(PARAMS, goal);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        assertTrue(g.config.cycles * 12 - g.year > PARAMS.colonies.years, "before the window");
        ownFactory(g, me, freeSites(FactoryNetworkGoalTest.goal(), g, me).get(0));
        assertFalse(goal.active(g, me), "not read yet");
        crewAt(g, me, StateOps.bankNode(g.players.get(me)));
        goal.realTurn(g, me);
        assertTrue(goal.active(g, me), "nothing else for the Crew");
        assertEquals(PARAMS.colonies.priority * PARAMS.colonies.idleShare, goal.importance(g, me), 1e-9);

        g.players.get(me).stacks.rocket.node = "80";
        goal.realTurn(g, me);
        assertTrue(goal.active(g, me), "a target seen on the way does not turn the founder back");
    }

    @Test
    void aCrewWithATargetWaitsForTheWindow() {
        ColoniesGoal goal = new ColoniesGoal(PARAMS);
        ClaimsGloryGoal claims = new ClaimsGloryGoal(PARAMS);
        planner(PARAMS, goal, claims);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        ownFactory(g, me, freeSites(FactoryNetworkGoalTest.goal(), g, me).get(0));
        crewAt(g, me, StateOps.bankNode(g.players.get(me)));
        assertTrue(claims.active(g, me) && claims.chase(g, me) != null, "a target for the Crew");
        goal.realTurn(g, me);
        assertFalse(goal.active(g, me));
    }

    @Test
    void noShareNoEarlyColony() {
        BotParams params = BotParams.defaults();
        params.colonies.idleShare = 0;
        ColoniesGoal goal = new ColoniesGoal(params);
        planner(params, goal);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        ownFactory(g, me, freeSites(FactoryNetworkGoalTest.goal(), g, me).get(0));
        crewAt(g, me, StateOps.bankNode(g.players.get(me)));
        goal.realTurn(g, me);
        assertFalse(goal.active(g, me));
    }
}
