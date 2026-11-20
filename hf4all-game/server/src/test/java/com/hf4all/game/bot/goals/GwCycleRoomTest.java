package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GT-25 (gw-to-tw, projects.gw.cycleRoom): k7-s87596 P1 Y53 - no GW card, 1 of the GW deck's 7 made by our D Factory, the top Spheromak (H)
 * a miss, three patents in the Hand. The research brings the miss and its bonus supports (I2g); before the fix their room read as sales
 * (and the sale branch's copy saw the card under the top face up), so the cycle's step read worse than a fundraise (game: eta:gw -0.069
 * against -0.028) and the deck was cycled once in 13 years.
 */
class GwCycleRoomTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState load() throws Exception {
        GameState g = Json.read(new String(GwCycleRoomTest.class.getClassLoader().getResourceAsStream("fixtures/gt25-s87596-y53.json").readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null;
        g.current = 1;
        g.turn.op = null;
        g.turn.moved = false;
        return g;
    }

    private record Setup(GoalPlanner planner, GwRocketGoal gw) {}

    private static Setup setup(BotParams params) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        List<com.hf4all.game.bot.Goal> goals = Goals.standard(params);
        Goals.registerFactories(planner, params);
        planner.begin(goals);
        GwRocketGoal gw = null;
        for (var x : goals) { x.begin(planner.context()); if (x instanceof GwRocketGoal w) gw = w; }
        return new Setup(planner, gw);
    }

    /** A planner's view of g: a copy whose simulation saw only the decks' tops of now. */
    private static GameState view(GameState g) {
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        c.sim = new SimHooks();
        for (List<String> d : g.decks.values()) if (!d.isEmpty()) c.sim.visible.add(d.get(0));
        return c;
    }

    /** The GW deck's research as the engine plays it (I2g): the top and the tops of its bonus support decks into the Hand, the Operation used. */
    private static GameState researched(GameState g) {
        GameState c = view(g);
        String top = c.decks.get(Isotope.DECK).remove(0);
        c.players.get(1).hand.add(top);
        CardDb.Req req = GameData.get().cards.def(top).front().req;
        if (req != null && req.gen != null && !req.gen.isEmpty()) c.players.get(1).hand.add(c.decks.get("generator").remove(0));
        if (req != null && req.reactor != null && !req.reactor.isEmpty()) c.players.get(1).hand.add(c.decks.get("reactor").remove(0));
        if (req != null && req.therms != null && req.therms != 0) c.players.get(1).hand.add(c.decks.get("radiator").remove(0));
        c.turn.op = "research";
        return c;
    }

    private static GameState fundraised(GameState g) {
        GameState c = view(g);
        c.turn.op = "fundraise";
        return c;
    }

    @Test
    void offTheCycleStepReadsWorseThanAFundraise() throws Exception {
        GameState g = load();
        Setup s = setup(GwMaroonedTest.k7Params());
        GameState r = researched(g);
        assertTrue(r.players.get(1).hand.size() >= 5, "the miss and its bonus supports: " + r.players.get(1).hand);
        double research = s.gw().eta(r, 1).turns(), fundraise = s.gw().eta(fundraised(g), 1).turns();
        assertTrue(research > fundraise, "the bug: the cycle's step " + research + " vs a fundraise " + fundraise);
    }

    @Test
    void onTheCycleStepGainsOnAFundraiseAndTheRoomIsAFreeDiscard() throws Exception {
        GameState g = load();
        BotParams params = GwMaroonedTest.k7Params();
        params.projects.gw.cycleRoom = true;
        Setup s = setup(params);
        GwProject.Eta before = s.gw().eta(view(g), 1);
        GameState r = researched(g);
        GwProject.Eta research = s.gw().eta(r, 1), fundraise = s.gw().eta(fundraised(g), 1);
        assertTrue(research.turns() < fundraise.turns(), "the cycle's step " + research.line() + " vs a fundraise " + fundraise.line());
        assertTrue(research.turns() <= before.turns() + 1e-9, "a research of a miss costs the way nothing: " + before.line() + " -> " + research.line());
        assertEquals(0, GwProject.handRoom(r, 1, 3.5, params, s.planner().context()), "the bonus supports and the miss leave for free (G6)");
        // the academia limit bars the next research: the free discard of a spare card is asked
        GameState full = load();
        full.players.get(1).hand.add(full.decks.get("generator").remove(0));
        assertTrue(GwRocketGoal.academiaBars(full, 1), "4 patents");
        List<Boost> asks = s.gw().boosts(full, 1, s.planner().context());
        assertTrue(asks.stream().anyMatch(b -> "discard".equals(b.to()) && "yes".equals(b.params().get("free"))),
                "a free discard asked: " + asks);
    }
}
