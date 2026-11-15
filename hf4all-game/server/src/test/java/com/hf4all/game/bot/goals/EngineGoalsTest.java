package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The two rocket goals: a thrifty engine for the way, a strong one for the landing, one ship they both read. */
class EngineGoalsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.GoodRocket.legacyShip(BotParams.defaults()); // SQ-11: tests of the old ship view (no Q)

    private record Setup(CruiseEngineGoal cruise, LanderEngineGoal lander, GoodRocketGoal ship, GoalPlanner planner) {}

    private static Setup setup() {
        CruiseEngineGoal cruise = new CruiseEngineGoal(PARAMS);
        LanderEngineGoal lander = new LanderEngineGoal(PARAMS);
        GoodRocketGoal ship = new GoodRocketGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(cruise, lander, ship));
        return new Setup(cruise, lander, ship, planner);
    }

    /** A thruster that flies with the Crew, with the support it needs (or none). */
    private record Flyer(List<String> ids, RocketKit.EngineInfo engine) {}

    private static List<Flyer> flyers(GameState g, int me) {
        List<Flyer> out = new ArrayList<>();
        for (String t : g.decks.get("thruster")) {
            Flyer f = flyer(g, me, t, null);
            if (f == null) for (String d : GoodRocketGoal.SUPPORTS) for (String s : g.decks.get(d)) {
                if (f == null) f = flyer(g, me, t, s);
            }
            if (f != null) out.add(f);
        }
        return out;
    }

    private static Flyer flyer(GameState g, int me, String thruster, String support) {
        List<CardInst> cards = new ArrayList<>(List.of(CardInst.patent(thruster, "w", 997000)));
        List<String> ids = new ArrayList<>(List.of(thruster));
        if (support != null) { cards.add(CardInst.patent(support, "w", 997001)); ids.add(support); }
        for (RocketKit.EngineInfo e : RocketKit.enginesOf(g, me, cards)) if (e.engine().idx() == 1 && e.net() >= 1) return new Flyer(ids, e);
        return null;
    }

    private static void toHand(GameState g, Player p, List<String> ids) {
        for (String id : ids) if (!p.hand.contains(id)) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
    }

    @Test
    void theTwoGoalsAreListedAndShareTheGoodRocketsImportance() {
        List<String> ids = Goals.standard(PARAMS).stream().map(Goal::id).toList();
        assertTrue(ids.contains(CruiseEngineGoal.ID) && ids.contains(LanderEngineGoal.ID), ids.toString());
        assertFalse(ids.contains(GoodRocketGoal.NAME), "the whole ship is created by the goals that ask for it");
        Setup s = setup();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        assertTrue(s.cruise().importance(g, me) > 0 && s.lander().importance(g, me) > 0);
        assertEquals(0, s.ship().importance(g, me), 1e-9, "no importance of its own");
        // Opening-01: no rocket before the Home Bernal is anchored (Module 2), then from the start of the expansion.
        assertFalse(s.cruise().active(g, me) || s.lander().active(g, me), "not before the Home Bernal");
        HomeFixtures.anchorHome(g, me);
        assertTrue(s.cruise().active(g, me) && s.lander().active(g, me), "from the anchoring");
    }

    @Test
    void theCruisePartWantsLittleFuelAndALineAtFourAndTheLanderPartOnlyThrust() {
        Setup s = setup();
        BotParams.GoodRocket r = PARAMS.goodRocket;
        assertEquals(4, r.thriftyFuel);
        assertEquals(1 * r.wFuel + 3 * r.wMass + s.cruise().waterTerm(1, 3), s.cruise().cruisePart(1, 3), 1e-9, "below the line only the fuel, the mass and the water of the trips ahead");
        assertEquals(6 * r.wFuel + 2 * r.wFuelOver + 3 * r.wMass + s.cruise().waterTerm(6, 3), s.cruise().cruisePart(6, 3), 1e-9, "above the line dearer");
        assertTrue(s.cruise().waterTerm(1, 3) < s.cruise().waterTerm(6, 3), "a thirstier engine burns more water");
        assertTrue(s.cruise().cruisePart(0.5, 3) < s.cruise().cruisePart(3, 3), "closer to zero is better");
        assertEquals(3 * r.wNet, s.lander().landerPart(4, 7), 1e-9);
        assertEquals(0, s.lander().landerPart(9, 7), 1e-9, "nothing above what is wanted");
    }

    @Test
    void theWantedNetRisesFromAboveSixTowardSeventeen() {
        Setup s = setup();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        int years = g.config.cycles * 12;
        g.year = 0;
        assertEquals(7, s.lander().wantedNet(g), 1e-9);
        double start = s.lander().distance(g, me), cruiseStart = s.cruise().distance(g, me);
        g.year = years / 2;
        assertEquals(12, s.lander().wantedNet(g), 1e-9);
        g.year = years;
        assertEquals(17, s.lander().wantedNet(g), 1e-9);
        assertTrue(s.lander().distance(g, me) > start, "the same ship is short of more thrust later");
        assertEquals(cruiseStart, s.cruise().distance(g, me), 1e-9, "the cruise part does not age");
    }

    @Test
    void aThriftyThrusterServesTheCruiseGoalAndAStrongOneTheLanderGoal() {
        GameState probe = HomeBernalGoalTest.game();
        List<Flyer> all = flyers(probe, probe.current);
        assertTrue(all.size() >= 2, "thrusters to compare: " + all.size());
        Flyer thrifty = all.stream().min(java.util.Comparator.comparingDouble(f -> f.engine().fuelPerBurn())).orElseThrow();
        Flyer strong = all.stream().max(java.util.Comparator.comparingInt(f -> f.engine().net())).orElseThrow();
        assertTrue(strong.engine().net() > thrifty.engine().net(), "two different engines");

        Setup s = setup();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        RocketKit.crewCard(p).nonOp = true; // no Crew's triangle to compare with
        double cruiseBase = s.cruise().raw(g, me), landerBase = s.lander().raw(g, me);
        toHand(g, p, strong.ids());
        assertTrue(s.lander().raw(g, me) < landerBase, "the strong thruster serves the lander goal: " + landerBase + " -> " + s.lander().raw(g, me));
        toHand(g, p, thrifty.ids());
        assertTrue(s.cruise().raw(g, me) < cruiseBase, "the thrifty thruster serves the cruise goal: " + cruiseBase + " -> " + s.cruise().raw(g, me));
    }

    @Test
    void theShipIsJudgedAtTheFactoryKitsMass() {
        // The ship is judged at the Mass of the factory kit it will carry (game H of 2026-11-04, P1: a net-13 Solar Moth was net 1 under a Mass-10 kit).
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        FactoryNetworkGoal fn = new FactoryNetworkGoal(PARAMS);
        GoodRocketGoal light = new GoodRocketGoal(PARAMS), loaded = new GoodRocketGoal(PARAMS);
        GoalPlanner p1 = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(p1, PARAMS);
        p1.begin(List.of(light));
        GoalPlanner p2 = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(p2, PARAMS);
        p2.begin(List.of(new HomeBernalGoal(PARAMS), fn, loaded));
        FactoryNetworkGoalTest.kitInHand(fn, g, me);
        assertTrue(fn.active(g, me), "the factory network is on");
        int cargo = GoodRocketGoal.massOf(loaded.cargo(g, me));
        assertTrue(cargo > 0, "the kit has Mass");
        assertTrue(light.cargo(g, me).isEmpty(), "without the factory goal nothing rides along");
        GoodRocketGoal.Kit a = light.bestKit(g, me, List.of()), b = loaded.bestKit(g, me, List.of());
        assertNotNull(a);
        assertNotNull(b);
        assertEquals(a.engine().dry() + cargo, b.engine().dry(), "the kit's Mass rides along: " + a.engine() + " vs " + b.engine());
        assertTrue(b.engine().net() <= a.engine().net(), "a heavier class is never stronger: " + a.engine().net() + " -> " + b.engine().net());
    }

    @Test
    void theCrewIsAnEngineLikeAnyOther() {
        Setup s = setup();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        RocketKit.EngineInfo crew = RocketKit.bestEngineOf(g, me, List.of());
        GoodRocketGoal.Kit alone = s.ship().bestKit(g, me, List.of());
        assertEquals(crew.net(), alone.engine().net(), "its net counts for the landing");
        assertEquals(s.lander().landerPart(crew.net(), s.lander().wantedNet(g)), alone.lander(), 1e-9);
        assertEquals(s.cruise().cruisePart(crew.fuelPerBurn(), crew.dry()), alone.cruise(), 1e-9, "its fuel per Burn for the way");
    }

    @Test
    void theShipFliesOnBothWhenThePairPays() {
        GameState probe = HomeBernalGoalTest.game();
        List<Flyer> all = flyers(probe, probe.current);
        Flyer thrifty = all.stream().min(java.util.Comparator.comparingDouble(f -> f.engine().fuelPerBurn())).orElseThrow();
        Flyer strong = all.stream().max(java.util.Comparator.comparingInt(f -> f.engine().net())).orElseThrow();
        Setup s = setup();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        toHand(g, p, strong.ids());
        toHand(g, p, thrifty.ids());
        GoodRocketGoal.Kit k = s.ship().bestKit(g, me, List.of());
        assertNotNull(k);
        assertEquals(k.cruise() + k.lander(), k.quality(), 1e-9, "the parts sum up");
        assertEquals(k.quality() + k.single() + k.steps(), k.distance(), 1e-9);
        assertEquals(k.cruise() + k.steps() / 2, s.cruise().own(k.cruise(), k.lander()) + s.cruise().stepShare() * k.steps(), 1e-9, "each reads its part and half the steps");
        assertEquals(k.lander() + k.steps() / 2, s.lander().own(k.cruise(), k.lander()) + s.lander().stepShare() * k.steps(), 1e-9);
        assertTrue(k.thrifty().fuelPerBurn() <= k.engine().fuelPerBurn());
    }

    @Test
    void bothGoalsAskTheSameBoostOfTheSameKit() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 200;
        p.hand.clear();
        List<String> ids = GoodRocketGoalTest.bestPair(s.ship(), g, me);
        assertNotNull(ids);
        toHand(g, p, ids);
        List<Boost> a = s.cruise().boosts(g, me, s.planner().context()).stream().filter(b -> BoostLeaf.NAME.equals(b.to())).toList();
        List<Boost> b = s.lander().boosts(g, me, s.planner().context()).stream().filter(x -> BoostLeaf.NAME.equals(x.to())).toList();
        assertFalse(a.isEmpty());
        assertEquals(a.get(0).params(), b.get(0).params(), "one kit, one boost");
    }

    @Test
    void onlyTheLanderGoalAnswersForTheGlitch() {
        Setup s = setup();
        assertTrue(s.lander().ownsGlitch());
        assertFalse(s.cruise().ownsGlitch());
    }
}
