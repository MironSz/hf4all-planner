package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Site;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The miscount hunt (2026-11-08): an action a goal asks for must not read as a step away from that goal. */
class MiscountTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GoalContext ctx(com.hf4all.game.bot.Goal goal) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal));
        return planner.context();
    }

    /** The Freighter's ET production started a plain stack ("new"): the Freighter goal read it as the card lost (1.5 -> 2.0). */
    @Test
    void theFreighterMadeStartsTheFreighterStack() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        String site = GameData.get().map.sites().stream().filter(n -> n.size > 2).findFirst().orElseThrow().id;
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
        String card = g.decks.get("freighter").remove(0);
        g.players.get(me).hand.add(card);
        g.players.get(me).aquas = 30;
        FreighterGoal goal = new FreighterGoal(PARAMS);
        GoalContext ctx = ctx(goal);
        Boost et = goal.boosts(g, me, ctx).stream().filter(b -> EtProduceLeaf.NAME.equals(b.to())).findFirst().orElseThrow();
        EtProduceLeaf leaf = new EtProduceLeaf(et.params(), PARAMS);
        leaf.begin(ctx);
        leaf.receive(g, me, List.of(et));
        List<MacroAction> ps = leaf.propose(g, me, ctx);
        assertEquals(1, ps.size(), "proposals: " + ps);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(ps.get(0).run(sim), sim.lastRefusal());
        assertNotNull(sim.state().players.get(me).stacks.freighter, "the Freighter Stack");
        assertEquals(site, sim.state().players.get(me).stacks.freighter.node);
        assertEquals(0, goal.distance(sim.state(), me), 1e-9, "the Freighter works at our Factory");
    }
}
