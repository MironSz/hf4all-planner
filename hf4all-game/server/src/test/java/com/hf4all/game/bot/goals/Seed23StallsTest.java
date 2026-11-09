package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

/** The two long stalls of the seed 23 game (2026-11-05): a kit read with a laser left at home, and a Hand locked before a Home. */
class Seed23StallsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String VASIMR = "CT047", ROCK_SPLITTER = "CB061", PULSED = "CT055", DRYING = "CF079", PAUL_TRAP = "CX083", FLYWHEEL = "CG111", NEUTRAL_BEAM = "CB056";

    private static final List<String[]> KIT = List.of(new String[]{VASIMR, "w"}, new String[]{ROCK_SPLITTER, "w"}, new String[]{PULSED, "w"}, new String[]{DRYING, "w"}, new String[]{PAUL_TRAP, "w"}, new String[]{FLYWHEEL, "w"});

    private static FactoryNetworkGoal network(GameState g) {
        List<Goal> goals = Goals.standard(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(goals);
        for (Goal goal : goals) if (goal instanceof FactoryNetworkGoal f) { f.begin(planner.context()); return f; }
        throw new AssertionError("no factory network goal");
    }

    /** P0 Y34: the Rock Splitter kit with no fuel on the Busted Churyumov-Gerasimenko, a Neutral Beam (a laser robonaut) on the Home Bernal. */
    private static GameState bustedComet() {
        GameState g = RaygunClusterTest.scenario(KIT, 0);
        Player p = g.players.get(g.current);
        p.stacks.rocket.node = "1058";
        Site comet = new Site();
        comet.busted = true;
        g.sites.put("1058", comet);
        p.stacks.get(BernalStack.homeKey(p)).cards.add(CardInst.patent(NEUTRAL_BEAM, "w", 990300));
        return g;
    }

    @Test
    void theKitOnItsWayIsTheOneAboardNotABetterOneAtHome() {
        GameState g = bustedComet();
        int me = g.current;
        FactoryNetworkGoal fn = network(g);
        FactoryNetworkGoal.Assessment a = fn.assess(g, me);
        assertNotNull(a.kit(), a.detail());
        List<String> ids = new ArrayList<>();
        for (GoodRocketGoal.Owned o : a.kit().cards()) ids.add(o.card().id);
        assertTrue(ids.contains(ROCK_SPLITTER), "the robonaut aboard: " + ids);
        assertFalse(ids.contains(NEUTRAL_BEAM), "not the laser at home: " + ids);
        assertFalse(a.detail().contains("laser"), a.detail());
    }

    @Test
    void everySiteOfTheAssessmentPassesTheInvariantOfTheRealStack() {
        GameState g = bustedComet();
        int me = g.current;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        r.node = "478"; // where the real game stood from Y38: Hygiea a free landing away, no refuel there with the Rock Splitter
        FactoryNetworkGoal.Assessment a = network(g).assess(g, me);
        assertFalse(a.detail().contains("Hygiea"), "no landing the invariant refuses: " + a.detail());
    }

    /**
     * P1 Y21-Y84: the Bernal on GEO with the Crew aboard, one radiator short (its fountain flipped by the flight), thrusters and supports in the
     * LEO stack, a radiator in the Hand. The Crew cannot fetch it; a ship without the Crew can.
     */
    @Test
    void aShipWithoutTheCrewFerriesTheRadiator() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        p.aquas = 30;
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        int uid = 990400;
        Stack bernal = Stack.at("96");
        for (String id : List.of("CG108", "CX090", "M2B178")) bernal.cards.add(take(g, id, uid++));
        bernal.cards.add(FactoryKitGoal.afterFirstUse(take(g, "CD102", uid++)));
        bernal.cards.add(crew);
        p.stacks.kalpana = bernal;
        p.stacks.rocket = null;
        Stack leo = Stack.at(com.hf4all.game.data.GameData.get().map.leo);
        for (String id : List.of("CT049", "CX080", "CT046", "CG110", "CB064", "CB063", "CG114")) leo.cards.add(take(g, id, uid++));
        p.stacks.leo = leo;
        take(g, "CD100", 0);
        p.hand.add("CD100");
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(-1, a.stage(), a.detail());
        assertTrue(a.detail().startsWith(HomeBernalGoal.CREWLESS), a.detail());
        List<String> asks = new ArrayList<>();
        goal.boosts(g, me, planner.context()).forEach(b -> asks.add(b.to() + " " + b.params()));
        assertTrue(asks.stream().anyMatch(s -> s.contains("96")), "a transport to the Bernal: " + asks);
        assertFalse(asks.stream().anyMatch(s -> s.startsWith("write-off")), "no write-off: " + asks);
    }

    /** The whole game under the Paleoconservative Directive: 43 Fundraises of 0 Aquas. A Fundraise that pays nothing is not proposed. */
    @Test
    void noFundraiseThatPaysNothing() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        g.players.get(me).glories.clear();
        List<Goal> goals = Goals.standard(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        g.assembly.law = "freedom";
        assertEquals(1, com.hf4all.game.engine.Politics.fundraiseIncome(g, me));
        assertTrue(labels(planner.proposals(g, me, goals)).contains(AquasLeaf.FUNDRAISE));
        g.assembly.law = "honor";
        assertEquals(0, com.hf4all.game.engine.Politics.fundraiseIncome(g, me));
        assertFalse(labels(planner.proposals(g, me, goals)).contains(AquasLeaf.FUNDRAISE));
    }

    private static List<String> labels(List<com.hf4all.game.bot.MacroAction> as) {
        List<String> out = new ArrayList<>();
        for (com.hf4all.game.bot.MacroAction a : as) out.add(a.label());
        return out;
    }

    private static CardInst take(GameState g, String id, int uid) {
        for (List<String> d : g.decks.values()) d.remove(id);
        return CardInst.patent(id, "w", uid);
    }

    /** P1 Y25-Y53: the Bernal away with the Crew, no Home, four cards valued toward ships not chosen, research barred, Fundraise paying nothing. */
    @Test
    void aLockedHandBeforeAHomeGoesUp() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String id : List.of("CT054", "CD092", "CD093", "CD099")) {
            for (List<String> d : g.decks.values()) d.remove(id);
            p.hand.add(id);
        }
        p.aquas = 6;
        assertFalse(BernalStack.hasHome(p));
        List<Goal> goals = Goals.standard(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        GoalPlanner.Plan plan = planner.plan(g, me, goals, null);
        List<String> labels = new ArrayList<>();
        plan.turns().get(0).decisions().get(0).candidates().forEach(s -> labels.add(s.action().label()));
        assertTrue(labels.stream().anyMatch(l -> l.startsWith("boost ") || l.startsWith("sell ")), "the Hand opens: " + labels + " " + StateOps.atBank(p, StateOps.bankNode(p)));
    }
    /** Change 93: a Fundraise of 1 Aqua opens the least valued card's sale like one of 0; two glory chits under the Paleoconservative Directive do not. */
    @Test
    void aOneAquaFundraiseIsNoIncomeBesideASale() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.glories.clear();
        g.assembly.law = "freedom";
        assertEquals(1, com.hf4all.game.engine.Politics.fundraiseIncome(g, me));
        assertTrue(AquasLeaf.poorIncome(g, me), "1 Aqua is no income");
        g.assembly.law = "honor";
        assertTrue(AquasLeaf.poorIncome(g, me), "0 Aquas is none");
    }
}
