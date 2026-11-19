package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GT-24 (gw-to-tw, projects.gw.maroonedFree): k7-s50028 P0 Y54 - the Operational Mini-Mag Orion (M1W162, iso-standard M) in the Rocket
 * without the Crew on our V Factory at Ganymede: Uruk Sulcus (#568), its tank empty after the kit's flight, no isotopes of ours there.
 * Off, the GW Rocket on our Factory waits there (change 136) and the GW goal holds its cards - it stood there to Y84, the Rocket slot held.
 * On, it is stuck, the GW goal holds none of its cards and stuck-ship's write-off takes the GW along to the Hand.
 */
class GwMaroonedTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState load() throws Exception {
        GameState g = Json.read(new String(GwMaroonedTest.class.getClassLoader().getResourceAsStream("fixtures/gt24-s50028-y54.json").readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null;
        g.current = 0;
        return g;
    }

    private record Setup(GoalPlanner planner, GwRocketGoal gw, StuckShipGoal stuck) {}

    private static Setup setup(BotParams params) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = new GwRocketGoal(params);
        StuckShipGoal stuck = new StuckShipGoal("rocket", params);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(gw, stuck));
        gw.begin(planner.context());
        stuck.begin(planner.context());
        return new Setup(planner, gw, stuck);
    }

    private static BotParams params(boolean on) throws Exception {
        BotParams params = k7Params();
        params.projects.gw.maroonedFree = on;
        return params;
    }

    /** The game's own params: bot-params.json with the k7 round's keys over it (fixtures/gt24-k7-params.json). */
    static BotParams k7Params() throws Exception {
        com.google.gson.JsonObject base;
        try (var in = BotParams.class.getResourceAsStream("/bot/bot-params.json")) {
            base = com.google.gson.JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
        com.google.gson.JsonObject over = com.google.gson.JsonParser.parseString(new String(GwMaroonedTest.class.getClassLoader()
                .getResourceAsStream("fixtures/gt24-k7-params.json").readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        merge(base, over);
        return BotParams.parse(base.toString());
    }

    private static void merge(com.google.gson.JsonObject into, com.google.gson.JsonObject from) {
        for (var e : from.entrySet()) {
            if (e.getKey().startsWith("_")) continue;
            if (e.getValue().isJsonObject() && into.has(e.getKey()) && into.get(e.getKey()).isJsonObject())
                merge(into.getAsJsonObject(e.getKey()), e.getValue().getAsJsonObject());
            else into.add(e.getKey(), e.getValue());
        }
    }

    private static Integer gwUid(Stack r) {
        for (CardInst c : r.cards) if (com.hf4all.game.engine.Isotope.isGw(c)) return c.uid;
        return null;
    }

    @Test
    void offTheMaroonedGwRocketOnOurFactoryWaits() throws Exception {
        GameState g = load();
        BotParams params = params(false);
        Setup s = setup(params);
        Stack r = g.players.get(0).stacks.rocket;
        assertTrue(StuckShipGoal.helpPoint(g, 0, r.node), "#568 is our Factory");
        assertTrue(GwRocketGoal.operational(g, 0), "the GW is Operational");
        assertTrue(StuckShipGoal.marooned(g, 0, s.planner().context(), r), "no fuel takes it home");
        assertFalse(StuckShipGoal.gwMarooned(g, 0, s.planner().context(), r, params), "the flag is off");
        assertFalse(StuckShipGoal.stuck(g, 0, s.planner().context(), "rocket", params), "change 136: the GW Rocket on our Factory waits");
        assertTrue(s.gw().reservedUids(g, 0).contains(gwUid(r)), "the GW goal holds the GW card");
    }

    @Test
    void onTheMaroonedGwRocketIsWrittenOffWithItsGw() throws Exception {
        GameState g = load();
        BotParams params = params(true);
        Setup s = setup(params);
        Stack r = g.players.get(0).stacks.rocket;
        assertTrue(StuckShipGoal.gwMarooned(g, 0, s.planner().context(), r, params), "marooned, nothing of its GW made at #568");
        assertTrue(StuckShipGoal.stuck(g, 0, s.planner().context(), "rocket", params), "it holds the Rocket slot for nothing");
        Set<Integer> held = s.planner().context().reservedUids(g, 0);
        assertFalse(held.contains(gwUid(r)), "the GW goal holds none of its cards: " + held);
        assertTrue(s.stuck().variants(g, 0).stream().anyMatch(v -> "write-off".equals(v.kind())), "stuck-ship prices the write-off: " + s.stuck().variants(g, 0));
        MacroAction a = WriteOff.action(g, 0, "rocket", s.stuck(), "stuck", true, null, held);
        assertNotNull(a, "the write-off of the whole Rocket");
        @SuppressWarnings("unchecked") List<String> ids = (List<String>) a.evidence().get(GoalPlanner.EV_DISCARDS);
        assertTrue(ids != null && ids.contains("M1W162"), "the GW to the Hand: " + ids);
    }
}
