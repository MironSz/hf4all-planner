package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Politics;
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

import java.util.ArrayList;
import java.util.List;

/** Fragment 9: the write-off instead of "unreachable", the factory kit dry run, the endgame delegates. */
class WriteOffTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final Currency CUR = new Currency(PARAMS);
    /** Mars: Hellas Basin, a Site a Rocket without fuel cannot leave. */
    private static final String MARS = "342";

    /** The stuck-ship goal of the Rocket (fragment 9: the only one that asks a write-off with the Crew), stuck for two real Turns. */
    private static StuckShipGoal stuckShip(GoalPlanner planner, GameState g) {
        StuckShipGoal goal = new StuckShipGoal("rocket", PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        assertNotNull(Fragment9Test.strandFar(g, g.current, planner.context()), "a dry Space where the Rocket is stuck");
        goal.realTurn(g, g.current);
        goal.realTurn(g, g.current);
        return goal;
    }

    private static GoalPlanner planner(com.hf4all.game.bot.Goal... goals) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goals));
        return planner;
    }

    /** The Crew (and {@code cargo}) in a Rocket without fuel on Mars. */
    private static Stack stranded(GameState g, int me, CardInst... cargo) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(MARS);
        r.cards.add(crew);
        for (CardInst c : cargo) r.cards.add(c);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        return r;
    }

    private static MacroAction writeOff(List<MacroAction> ps) {
        return ps.stream().filter(a -> a.label().startsWith("write off the rocket")).findFirst().orElse(null);
    }

    @Test
    void aStrandedCrewWithoutAFelonyCostsTheStrandedWriteOff() {
        CrewHomeGoal goal = new CrewHomeGoal(PARAMS);
        GoalPlanner planner = planner(goal);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        stranded(g, me);
        assertNotNull(Fragment9Test.strandFar(g, me, planner.context()), "a dry Space: on Mars the Crew's ISRU refuels its way home");
        assertFalse(StateOps.canFelony(g, g.players.get(me)));
        double d = goal.distance(g, me);
        assertEquals(CUR.turns(2) + PARAMS.writeOff.strandedCrew, d, 1e-9, "finite: the stranded-crew write-off");
        assertTrue(d < Currency.UNREACHABLE);
        assertTrue(writeOff(Proposals.of(goal, g, me, planner.context())) == null, "nothing to write off without a Felony");
    }

    @Test
    void withAFelonyTheWriteOffIsTheSuicideAndItIsProposed() {
        CrewHomeGoal home = new CrewHomeGoal(PARAMS);
        GoalPlanner planner = planner(home);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        stranded(g, me);
        assertNotNull(Fragment9Test.strandFar(g, me, planner.context()), "a dry Space");
        g.anarchy = true; // Felonious replaces the faction privilege
        assertTrue(StateOps.canFelony(g, g.players.get(me)));
        double d = home.distance(g, me);
        assertEquals(CUR.turns(2) + CUR.turns(1) + PARAMS.writeOff.felony, d, 1e-9, "the Murder/Suicide option");
        StuckShipGoal goal = stuckShip(planner, g);
        assertFalse(home.active(g, me), "the Rocket is stuck: crew-home leaves it to stuck-ship");
        assertTrue(goal.active(g, me));
        List<MacroAction> ps = Proposals.of(goal, g, me, planner.context());
        MacroAction w = writeOff(ps);
        assertNotNull(w, "proposals: " + ps);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(w.run(sim));
        Player after = sim.state().players.get(me);
        assertEquals(StateOps.bankNode(after), StateOps.crewLocation(sim.state(), after).node(), "the Crew is back at the Bank");
    }

    @Test
    void aStrandedKitIsDecommissionedToTheHand() {
        CrewHomeGoal home = new CrewHomeGoal(PARAMS);
        GoalPlanner planner = planner(home);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        String rad = g.decks.get("radiator").remove(0);
        String robo = g.decks.get("robonaut").remove(0);
        Stack r = stranded(g, me, CardInst.patent(rad, "w", 990001), CardInst.patent(robo, "w", 990002));
        int mass = Cards.massOf(r.cards.get(1)) + Cards.massOf(r.cards.get(2));
        CrewHomeGoal.Dropped d = home.dropped(g, me); // change 167: the Crew alone, the cargo in the Hand, may still get home after refuels
        assertEquals(d != null ? CUR.turns(d.steps()) : CUR.turns(2) + CUR.aquas(mass) + PARAMS.writeOff.strandedCrew, home.distance(g, me), 1e-9,
                "boosted again: the cards' mass, or the Crew's drop of the cargo");
        List<MacroAction> ps = Proposals.of(stuckShip(planner, g), g, me, planner.context());
        MacroAction w = writeOff(ps);
        assertNotNull(w, "the decommission-and-rebuild: " + ps);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(w.run(sim));
        Player after = sim.state().players.get(me);
        assertTrue(after.hand.contains(rad) && after.hand.contains(robo), "the cards are back in the Hand: " + after.hand);
        assertEquals(1, after.stacks.rocket.cards.size(), "the Crew stays (no Felony)");
    }

    private static boolean dryRun(GameState g, int me, String robo, String ref, String generatorSide) {
        List<GoodRocketGoal.Owned> own = new ArrayList<>();
        own.add(new GoodRocketGoal.Owned(CardInst.patent(robo, "w", 990011), -1, "robonaut"));
        own.add(new GoodRocketGoal.Owned(CardInst.patent(ref, "w", 990012), -1, "refinery"));
        if (generatorSide != null) own.add(new GoodRocketGoal.Owned(CardInst.patent("CG116", generatorSide, 990013), -1, "generator"));
        return FactoryKitGoal.industrializes(g, me, new FactoryKitGoal.Kit(own, true, List.of(), false, 0));
    }

    @Test
    void theKitDryRunRejectsAGeneratorThatCannotIndustrialize() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        // Magnetoshell Plasma Parachute (CG116 w) and Granular Rainbow Corral (its b side): the same electric generator,
        // but the Parachute has ab:noIndustrialize.
        assertTrue(Cards.stats(CardInst.patent("CG116", "w", 1)).ab("noIndustrialize"));
        assertFalse(Cards.stats(CardInst.patent("CG116", "b", 1)).ab("noIndustrialize"));
        for (String robo : g.decks.get("robonaut")) {
            for (String ref : g.decks.get("refinery")) {
                // a pair that needs the generator: not without it, yes with the Corral
                if (dryRun(g, me, robo, ref, null) || !dryRun(g, me, robo, ref, "b")) continue;
                assertFalse(dryRun(g, me, robo, ref, "w"), robo + "+" + ref + ": the Parachute cannot support the industrialization");
                return;
            }
        }
        throw new AssertionError("no robonaut + refinery pair that needs an electric generator");
    }

    @Test
    void theEndgameFundraisesADelegateFromEveryFreeCube() {
        EndgameGoal goal = new EndgameGoal(PARAMS);
        GoalPlanner planner = planner(goal);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        g.year = g.config.cycles * 12 - 6;
        String own = Politics.factionIdeology(g.players.get(me));
        while (Politics.cubesFree(g, me) > 5) g.assembly.delegates.get(own)[me]++;
        assertEquals(5, Politics.cubesFree(g, me));
        assertTrue(goal.active(g, me));
        assertTrue(goal.delegateTime(g, me), "6 years left <= 5 free cubes + 2");
        List<MacroAction> ps = Proposals.of(goal, g, me, planner.context());
        assertTrue(ps.stream().anyMatch(a -> a.label().startsWith("Fundraise with a delegate")), "proposals: " + ps);

        g.year = g.config.cycles * 12 - 8;
        assertFalse(goal.delegateTime(g, me), "8 years left: not yet");
    }
}
