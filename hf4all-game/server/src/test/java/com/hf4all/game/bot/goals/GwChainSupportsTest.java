package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GT-28 (gw-to-tw, projects.gw.chainSupports): j4-s73278 P0 Y60 - the Crew's Rocket with Amat-catalyzed Fission-fusion on our S Factory at
 * Europa: Conamara chaos (#562); the reactor it lacks is the Hand's Lyman Alpha Trap made there (Free Radical Hydrogen Trap), which needs a
 * Therm of its own (a radiator, none here). Off, the GW model reads "1 support, leg 0, ETA 3" and the production raises the ETA (to 6); on, it
 * counts the support's own and the production brings the GW nearer.
 */
class GwChainSupportsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState load() throws Exception {
        GameState g = Json.read(new String(GwChainSupportsTest.class.getClassLoader().getResourceAsStream("fixtures/gt28-j4-s73278-y60.json").readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null;
        g.current = 0;
        g.turn.op = null;
        g.turn.moved = false;
        return g;
    }

    private static GwRocketGoal gw(BotParams params) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        List<com.hf4all.game.bot.Goal> goals = Goals.standard(params);
        Goals.registerFactories(planner, params);
        planner.begin(goals);
        GwRocketGoal gw = null;
        for (var x : goals) { x.begin(planner.context()); if (x instanceof GwRocketGoal w) gw = w; }
        return gw;
    }

    /** The ET production of the Hand's CX085 at #562 into the Rocket, as the engine plays it. */
    private static GameState produced(GameState g) {
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        int hi = c.players.get(0).hand.indexOf("CX085");
        com.hf4all.game.api.Rpc.call(c, "ops.etProduce", Json.GSON.toJsonTree(List.of("562", hi, "rocket")).getAsJsonArray());
        return c;
    }

    @Test
    void offTheProductionOfTheFirstSupportReadsAsALoss() throws Exception {
        GameState g = load();
        GwRocketGoal gw = gw(GwMaroonedTest.k7Params());
        assertTrue(g.players.get(0).hand.contains("CX085"), "the Lyman Alpha Trap in the Hand");
        double before = gw.eta(g, 0).turns(), after = gw.eta(produced(g), 0).turns();
        assertTrue(after > before, "the bug: " + gw.eta(g, 0).line() + " -> " + gw.eta(produced(g), 0).line());
    }

    @Test
    void onTheSupportsOwnSupportIsCountedAndTheProductionGains() throws Exception {
        GameState g = load();
        BotParams params = GwMaroonedTest.k7Params();
        params.projects.gw.chainSupports = true;
        GwRocketGoal gw = gw(params);
        GwProject.Eta before = gw.eta(g, 0), after = gw.eta(produced(g), 0);
        assertTrue(before.line().contains("the support's own"), "the chain read: " + before.line());
        assertTrue(after.turns() < before.turns(), "the production brings the GW nearer: " + before.line() + " -> " + after.line());
    }
}
