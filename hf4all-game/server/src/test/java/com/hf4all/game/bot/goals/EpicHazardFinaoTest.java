package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.EpicHazards;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.AnchorLeaf;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 202 (opening-03), the user's rule of 2026-11-10: at an Epic Hazard the bot always pays FINAO; it rolls only during War or at the
 * end of the game when the FINAO money can no longer be raised; short of the money otherwise it waits. Anchoring a Bernal never rolls at all. Seed 91215 P0 Y15: the anchoring of
 * the GEO Elevator Bernal at 91 rolled a 1 with 2 Aquas in the purse, and the Home Bernal anchored in Y82.
 */
class EpicHazardFinaoTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    /** The GEO Elevator Bernal: anchoring it in a Home Orbit is an Epic Hazard (2B4i). */
    private static final String GEO_ELEVATOR = "M2B178";

    @Test
    void theRulePaysWaitsAndRollsOnlyAtTheEndOrInWar() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        int cost = Actions.epicFinaoCost(g, p);
        p.aquas = cost;
        assertEquals(EpicHazards.Choice.PAY, EpicHazards.choose(g, me, 0), "the purse pays: FINAO");
        p.aquas = cost - 2;
        assertEquals(EpicHazards.Choice.WAIT, EpicHazards.choose(g, me, 0), "short of it early in the game: wait for the money");
        assertEquals(2, EpicHazards.shortfall(g, me, 0));
        g.year = g.config.cycles * 12; // the last year: one Turn left, 2 Aquas short
        assertEquals(EpicHazards.Choice.ROLL, EpicHazards.choose(g, me, 0), "the money cannot be raised before the end: roll");
        assertEquals(EpicHazards.Choice.WAIT, EpicHazards.chooseAnchoring(g, me), "an anchoring never rolls, not even in the last year");
        g.year = 10;
        g.war = new com.hf4all.game.model.WarState();
        assertEquals(EpicHazards.Choice.ROLL, EpicHazards.choose(g, me, 0), "FINAO is forbidden during War: roll");
        assertEquals(EpicHazards.Choice.WAIT, EpicHazards.chooseAnchoring(g, me), "an anchoring waits for the end of the War");
        p.aquas = cost;
        assertEquals(EpicHazards.Choice.WAIT, EpicHazards.chooseAnchoring(g, me), "in War even with the money");
        g.war = null;
        assertEquals(EpicHazards.Choice.PAY, EpicHazards.chooseAnchoring(g, me));
    }

    @Test
    void theGeoElevatorBernalAnchorsWithFinaoOrWaitsForIt() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        List<String> bernals = g.decks.get("bernal");
        assertTrue(bernals.remove(GEO_ELEVATOR), "the GEO Elevator Bernal in the deck");
        bernals.add(0, GEO_ELEVATOR);
        BernalKit.Bundle b = HomeFixtures.bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, fig).args());
        p.stacks.get(fig).node = "91";
        g.turn = Turn.fresh();
        assertTrue(BernalStack.anchorOpt(g, p, fig, false).ok, BernalStack.anchorOpt(g, p, fig, false).reason);
        assertTrue(BernalStack.anchorOpt(g, p, fig, false).epicHazard, "anchoring the GEO Elevator Bernal at 91 is an Epic Hazard");

        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        AnchorLeaf leaf = new AnchorLeaf(AnchorLeaf.args(fig, "91"), PARAMS);
        planner.begin(List.of(leaf));

        p.aquas = Actions.epicFinaoCost(g, p) + 1;
        List<MacroAction> paid = leaf.propose(g, me, planner.context());
        assertEquals(1, paid.size(), "one anchoring: " + paid);
        assertTrue(paid.get(0).label().contains("FINAO"), paid.get(0).label());

        p.aquas = Actions.epicFinaoCost(g, p) - 2;
        assertTrue(leaf.propose(g, me, planner.context()).isEmpty(), "short of the FINAO early in the game: no anchoring with the roll");
        g.year = g.config.cycles * 12;
        assertTrue(leaf.propose(g, me, planner.context()).isEmpty(), "the Home Bernal never takes the risk, not even in the last year");
    }
}
