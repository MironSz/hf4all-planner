package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Seed 41 P0 Y10-Y84 of 2026-11-06: the anchoring at 91 failed its Epic Hazard and the generator went to the Hand; the Crew sat aboard the Bernal, the
 * LEO stack held thrusters and generators that need a reactor. The crewless ferry was asked for 60 years and never flown.
 */
class Seed41FerryTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static CardInst take(GameState g, String id, int uid) {
        for (List<String> d : g.decks.values()) d.remove(id);
        return CardInst.patent(id, "w", uid);
    }

    /** The position of P0 at Y24: the Bernal at 91 with the Crew and no generator, the LEO stack of the real game, Cascade Photovoltaic in the Hand. */
    private static GameState strandedBernal() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        p.aquas = 30;
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        int uid = 991400;
        Stack bernal = Stack.at("91");
        bernal.cards.add(take(g, "M2B175", uid++));
        bernal.cards.add(crew);
        p.stacks.kalpana = bernal;
        p.stacks.rocket = null;
        Stack leo = Stack.at(GameData.get().map.leo);
        for (String id : List.of("CG115", "CG108", "CX091", "CD100", "CX090", "CB057", "CT050", "CT048")) leo.cards.add(take(g, id, uid++));
        p.stacks.leo = leo;
        take(g, "CG106", 0);
        p.hand.add("CG106");
        return g;
    }

    @Test
    void aRocketAssembledWithoutTheCrewStandsAtTheBank() {
        GameState g = strandedBernal();
        int me = g.current;
        String bank = StateOps.bankNode(g.players.get(me));
        assertEquals("91", FlightLeaf.craftNode(g, me, "rocket"), "the Crew's Rocket: where the Crew is");
        FlightLeaf.Plan crewless = new FlightLeaf.Plan(null, null, 0, c -> false, 0, false).leaving(true);
        assertEquals(bank, FlightLeaf.craftNode(g, me, "rocket", crewless), "assembled at the Bank without the Crew");
    }

    @Test
    void theFerryFliesTheGeneratorThatMakesTheBernalFly() {
        GameState g = strandedBernal();
        int me = g.current;
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertTrue(a.detail().startsWith(HomeBernalGoal.CREWLESS), a.detail());
        Boost transport = goal.boosts(g, me, planner.context()).stream().filter(b -> "transport".equals(b.to())).findFirst().orElse(null);
        assertNotNull(transport, "a transport to the Bernal");
        TransportGoal.Plan plan = (TransportGoal.Plan) transport.payload();
        assertEquals(List.of("CG106"), plan.cards(), "Cascade Photovoltaic from the Hand, not a generator of LEO that needs a reactor");
        TransportGoal t = new TransportGoal(transport.params(), PARAMS);
        assertFalse(t.satisfiedBy(g, me, transport), "not there: the Crew aboard the Bernal at 91 is not the ferry");
        List<MacroAction> props = planner.proposals(g, me, List.of(goal));
        assertTrue(props.stream().anyMatch(m -> m.label().startsWith(HomeBernalGoal.CREWLESS)), "the ferry (the boost, then the flight) is proposed: " + props);
    }

    /** Seed 47 P0 Y36-Y84 (change 75): the Rocket at LEO carries a generator; its handover is not the only ask, a Hand generator is asked for beside it. */
    @Test
    void theHandsGeneratorIsAskedForBesideTheRocketsHandover() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        p.aquas = 8;
        String leo = GameData.get().map.leo;
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack bernal = Stack.at(leo);
        bernal.cards.add(take(g, "M2B175", 991500));
        p.stacks.kalpana = bernal;
        Stack r = Stack.at(leo);
        r.cards.add(take(g, "CT046", 991501));
        r.cards.add(take(g, "CX090", 991502));
        CardInst rectenna = take(g, "CG109", 991503);
        r.cards.add(rectenna);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        for (String id : List.of("CG112", "CG117")) { take(g, id, 0); p.hand.add(id); }
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        List<Boost> asks = goal.boosts(g, me, planner.context());
        assertTrue(asks.stream().anyMatch(b -> b.note() != null && b.note().startsWith("hand the ")), "the Rectenna's handover: " + asks);
        assertTrue(asks.stream().anyMatch(b -> b.note() != null && b.note().startsWith("boost a generator")), "beside it a Hand generator to boost: " + asks);
    }

    /** Seed 47 P0 Y19 (change 73): the Bernal on its Home Orbit a generator short has its orbit reached, however dear the ferry; its write-off loses that. */
    @Test
    void aBernalOnItsHomeOrbitASupportShortHasTheOrbitReached() {
        GameState g = strandedBernal();
        int me = g.current;
        g.players.get(me).aquas = 0;
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        assertEquals(List.of("kit", "anchored"), goal.stagesLeft(g, me), goal.assess(g, me).detail());
        double there = goal.distance(g, me);
        Player p = g.players.get(me);
        Stack bs = p.stacks.kalpana;
        p.stacks.kalpana = null;
        for (CardInst c : bs.cards) if (c.crew == null) p.hand.add(c.id);
        assertTrue(goal.distance(g, me) > there + 1e-9, "the write-off undoes the orbit: " + goal.distance(g, me) + " vs " + there);
    }
}
