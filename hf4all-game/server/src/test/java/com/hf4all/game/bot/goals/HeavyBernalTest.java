package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 87: a Bernal Stack whose weight hides the Bernal card's engine is too heavy, not short of a support (seed 81 P0 Y10-Y84,
 * 2026-11-08: L3 Lofstrom Loop, thrust 3, Mass 30 at LEO, every card Operational; with no engine read the stack counted as not
 * Operational and every reactor, generator and radiator boosted for it went aboard, for the whole game).
 */
class HeavyBernalTest {

    private static final BotParams PARAMS = BotParams.defaults();

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aBernalWhoseEngineTheWeightHidesShedsACard() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        BernalKit.Bundle b = HomeFixtures.bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        p.aquas = 60;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, fig).args());
        Stack s = p.stacks.get(fig);
        assertTrue(HomeBernalGoal.bernalSupported(s), "the bundle flies: supported and Operational");
        assertTrue(HomeBernalGoal.heavyNoEngine(s), "the Bernal card has its own triangle");
        // Spare thrusters aboard until no engine is read from the stack (the empty tank with one dirt tank, as HomeRoutes.bestEngine reads it).
        List<String> spare = new ArrayList<>();
        for (String deck : List.of("thruster", "robonaut", "refinery")) spare.addAll(g.decks.getOrDefault(deck, List.of()));
        for (int k = 0; k < spare.size() && engines(g, me, fig) > 0; k++) {
            s.cards.add(CardInst.patent(spare.get(k), "w", 956000 + k));
            StateOps.syncFuelDry(p, fig);
        }
        assertEquals(0, engines(g, me, fig), "the weight hides the engine, Mass " + StateOps.cargoMass(p, fig));
        assertTrue(HomeBernalGoal.bernalSupported(s), "still supported and Operational");

        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(-1, a.stage(), a.detail());
        assertEquals(HomeBernalGoal.SHED, a.missingDeck(), "shed, never another support aboard: " + a.detail());
        assertTrue(a.detail().contains("net none"), a.detail());
    }

    /** Change 127: a Bernal a radiator short that the radiator in the Hand leaves too weak to fly (net 0, nothing to shed) is the write-off. */
    @Test
    void aBernalTooWeakEvenWithItsMissingSupportIsTheWriteOff() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        String fig = BernalStack.freeFigures(p).get(0);
        Stack s = Stack.at(StateOps.bankNode(p));
        for (String id : List.of("M2B175", "CG108", "CX085")) { // L3 Lofstrom Loop, In-core Thermionic, Lyman Alpha Trap (seed 109 P1 Y29)
            for (List<String> d : g.decks.values()) d.remove(id);
            s.cards.add(CardInst.patent(id, "w", 957000 + s.cards.size()));
        }
        p.stacks.set(fig, s);
        StateOps.syncFuelDry(p, fig);
        for (List<String> d : g.decks.values()) d.remove("CD092");
        p.hand.add("CD092"); // Bubble Membrane: the radiator it lacks
        p.aquas = 14;
        assertFalse(HomeBernalGoal.bernalSupported(s), "a radiator short");
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        assertTrue(goal.tooWeakWith(g, me, fig, "CD092"), "Operational at net 0 with the radiator");
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertTrue(a.detail().contains("write-off"), a.detail());
    }

    /** Change 131: an Operational Bernal on a free Home Orbit anchors, whatever its net thrust: it has nowhere to fly (seed 109 fix124 P1 Y43). */
    @Test
    void anOperationalBernalOnAFreeHomeOrbitAnchorsAtAnyThrust() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        String fig = BernalStack.freeFigures(p).get(0);
        Stack s = Stack.at("80"); // Lagrange Burn #80: a Home Orbit
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        StateOps.syncFuelDry(p, loc.key());
        for (String id : List.of("M2B175", "CD094", "CG109", "CX080")) { // L3 Lofstrom Loop, Microtube Array, Photon Tether Rectenna, Pebble Bed Fission (weight)
            for (List<String> d : g.decks.values()) d.remove(id);
            s.cards.add(CardInst.patent(id, "w", 957100 + s.cards.size()));
        }
        s.cards.add(crew);
        p.stacks.set(fig, s);
        StateOps.syncFuelDry(p, fig);
        assertTrue(HomeBernalGoal.bernalSupported(s), "Operational with the Rectenna");
        assertTrue(BernalStack.anchorOpt(g, p, fig, false).ok, BernalStack.anchorOpt(g, p, fig, false).reason);
        int net = Engines.of(g, fig).stream().filter(h -> BernalStack.isBernalCard(s.cards.get(h.idx()))).mapToInt(Engines.Handle::net).max().orElse(0);
        assertTrue(net < PARAMS.homeBernal.minNetThrust, "the case: the Bernal card's net " + net + " is below the minimum");
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(5, a.stage(), a.detail());
    }

    /** Change 88: the AMTEC aboard waits for a stationary reactor, so a burst reactor in the Hand is no support of it. */
    @Test
    void theReactorBoostedIsOfTheTypeTheStackWaitsFor() {
        GameState g = HomeBernalGoalTest.game();
        Player p = g.players.get(g.current);
        Stack s = Stack.at("90");
        s.cards.add(CardInst.patent("M2B175", "w", 957001)); // L3 Lofstrom Loop: an electric generator
        s.cards.add(CardInst.patent("CG104", "w", 957002)); // AMTEC Thermoelectric: electric, needs a stationary reactor and 1 Therm
        assertEquals(List.of("stationary"), HomeBernalGoal.reactorsWanted(s));
        p.hand.clear();
        p.hand.add("CX081"); // Project Orion: a burst reactor
        assertEquals(-1, HomeBernalGoal.supportInHand(g, p, "reactor", s), "the burst reactor supports nothing aboard");
        assertEquals(0, HomeBernalGoal.supportInHand(g, p, "reactor", null), "without the stack any reactor does");
        p.hand.add("CX080"); // Pebble Bed Fission: a stationary reactor
        assertEquals(1, HomeBernalGoal.supportInHand(g, p, "reactor", s));
    }

    /** Change 89: 3 Therms short with a 2-Therm radiator in the Hand is two radiators short, each a kit stage of its own. */
    @Test
    void aBernalTwoRadiatorsShortCountsTwoKitStages() {
        GameState g = HomeBernalGoalTest.game();
        Player p = g.players.get(g.current);
        Stack s = Stack.at("90");
        s.cards.add(CardInst.patent("M2B175", "w", 958001)); // L3 Lofstrom Loop
        s.cards.add(CardInst.patent("CG104", "w", 958002)); // AMTEC Thermoelectric
        s.cards.add(CardInst.patent("CX084", "w", 958003)); // D-T Fusion Tokamak: the stationary reactor
        assertTrue(HomeBernalGoal.reactorsWanted(s).isEmpty(), "supported, only the Therms are short");
        p.hand.clear();
        p.hand.add("CD103"); // Qu Tube: 2 Therms
        assertEquals(2, HomeBernalGoal.radiatorsShort(g, p, s), "3 Therms short, 2 a radiator");
        p.hand.set(0, "CD096"); // Salt-cooled Reflux Tube: 3 Therms
        assertEquals(1, HomeBernalGoal.radiatorsShort(g, p, s));
        p.hand.clear();
        assertEquals(2, HomeBernalGoal.radiatorsShort(g, p, s), "none in the Hand: 2 Therms a card");
        p.hand.add("CD103");
        assertEquals(2, HomeBernalGoal.supportsShort(g, p, s), "the Qu Tube, then one more radiator");
        assertEquals(List.of("CD103"), p.hand, "the Hand is restored");

        Stack noReactor = Stack.at("90");
        noReactor.cards.add(CardInst.patent("M2B175", "w", 958011));
        noReactor.cards.add(CardInst.patent("CG104", "w", 958012));
        p.hand.clear();
        assertEquals(1, HomeBernalGoal.supportsShort(g, p, noReactor), "a reactor, none in the Hand: the count ends there");
        p.hand.add("CX080"); // Pebble Bed Fission: the stationary reactor, then the Therms are short
        assertTrue(HomeBernalGoal.supportsShort(g, p, noReactor) >= 2, "the reactor and a radiator after it");
    }

    /**
     * Change 97: at the Bank, a support the stack lacks and the Hand does not hold is researched first, a stage of its own (seed 101 P1 Y12-Y28:
     * the Bernal at LEO a radiator short, only Li Heatsink Fountain in the Hand; the research changed no stage and lost to Fundraises of +1).
     */
    @Test
    void aSupportNotInTheHandIsAKitStageOfItsOwnAtTheBank() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String id : List.of("M2B175", "CG104", "CX084")) { for (List<String> d : g.decks.values()) d.remove(id); p.hand.add(id); }
        g.decks.values().forEach(d -> d.remove("CD096"));
        p.aquas = 60;
        String fig = BernalStack.freeFigures(p).get(0);
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", List.of(Map.of("handIdx", 0), Map.of("handIdx", 1), Map.of("handIdx", 2)), fig).args());
        assertTrue(p.hand.isEmpty(), "all three boosted: " + p.hand);
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(-1, a.stage(), a.detail());
        assertEquals("radiator", a.missingDeck(), a.detail());
        long none = goal.stagesLeft(g, me).stream().filter("kit"::equals).count();
        p.hand.add("CD096"); // Salt-cooled Reflux Tube: 3 Therms, the stack's radiator
        HomeBernalGoal fresh = new HomeBernalGoal(PARAMS);
        GoalPlanner pl2 = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(pl2, PARAMS);
        pl2.begin(List.of(fresh));
        fresh.begin(pl2.context());
        long held = fresh.stagesLeft(g, me).stream().filter("kit"::equals).count();
        assertEquals(held + 2, none, "two radiators short (89) and the research first (97): " + none + " vs " + held);
    }

    private static int engines(GameState g, int me, String key) {
        GameState c = Sim.asCurrent(g, me);
        Stack cs = c.players.get(me).stacks.get(key);
        if (FuelTrack.fuelSteps(cs.fuel) == 0) {
            if (cs.fuel == null) cs.fuel = FuelTrack.preview(Math.max(1, StateOps.cargoMass(c.players.get(me), key)));
            if (FuelTrack.stepToPos(cs.fuel.wet).mass() < FuelTrack.MAX_MASS) FuelTrack.addFuel(cs.fuel, 1, "dirt");
        }
        int n = 0;
        for (Engines.Handle h : Engines.of(c, key)) if (h.idx() < cs.cards.size() && BernalStack.isBernalCard(cs.cards.get(h.idx()))) n++;
        return n;
    }
}
