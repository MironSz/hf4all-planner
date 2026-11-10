package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 225 (expansion-04, bugs.txt B013): seed 3327 g27 P1 Y24-Y33 - the kit's Hand [CD099, CD094, CG120, CD095] lacked a refinery and a
 * generator, the refinery top Basalt Fiber Spinning (CF073) and the generator top CG119 made no pair. Each missing deck was priced at
 * {@code CARD_COST} 3 Aquas of boost, the real refinery at 6, and the generator's useless top counted a cycle only with one deck missing, so
 * researching the refinery read as a loss on factory-kit (-0.04..-0.13) and the kit waited 12 years.
 */
class KitResearchTest {

    private static final BotParams PARAMS = BotParams.defaults();

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static double distance(GameState g, int me) {
        FactoryKitGoal goal = new FactoryKitGoal(Map.of("type", "S"), PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        return goal.distance(g, me);
    }

    @Test
    void researchingThePlannedRefineryTopBringsTheKitCloser() {
        GameState g = Json.read(TestSupport.fixture("g27-s3327-y24.json").toString(), GameState.class); // loop-games/g27-s3327/state-y24.json
        int me = 1;
        Player p = g.players.get(me);
        assertEquals(List.of("CD099", "CD094", "CG120", "CD095"), p.hand);
        assertEquals("CF073", g.decks.get("refinery").get(0));
        assertEquals("CG119", g.decks.get("generator").get(0));
        FactoryKitGoal.Kit before = FactoryKitGoal.kit(g, me, null);
        assertEquals(List.of("refinery", "generator"), before.missing(), "the g27 Y24 kit: no pair with the deck tops");
        assertTrue(before.cycle(), "the generator top is useless: its cycle counts with two decks missing too");
        double d0 = distance(g, me);
        p.hand.add(g.decks.get("refinery").remove(0)); // the research of Basalt Fiber Spinning
        FactoryKitGoal.Kit after = FactoryKitGoal.kit(g, me, null);
        assertEquals(List.of("generator"), after.missing());
        double d1 = distance(g, me);
        assertTrue(d1 < d0, "the researched refinery brings the kit closer: " + d0 + " -> " + d1);
    }
}
