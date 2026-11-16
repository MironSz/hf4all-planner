package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FW-28 (g114 P0, FW-26 round): the GW made into the Rocket, a support short, no support of ours that helps - the GW model's plan builder
 * stopped there ("no concrete plan" for 26 years). With it the plan's next step is the research of a support deck's top that helps (or, the
 * Hand over the academia limit, the room for it first).
 */
class GwSupportResearchTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private GwRocketGoal gw;
    private GoalPlanner planner;

    /** The scn2c position, P0's GW in its Rocket with no support of ours that helps; the support deck's top that helps on the given deck top. */
    private GameState setUp(BotParams params) throws Exception {
        GameState g = Json.read(new String(GwSupportResearchTest.class.getClassLoader().getResourceAsStream("fixtures/gw-scn2c-y52.json").readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null;
        g.current = 0;
        g.turn.op = null;
        g.turn.moved = false;
        planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(gw));
        gw.begin(planner.context());
        return g;
    }

    private static boolean sup(String id) { String d = GameData.get().cards.deckOf(id); return d != null && SupportChainGoal.SUPPORTS.contains(d); }

    /** Strips P0's supports until none of ours helps the GW; returns a support card (on a deck top) that does, or null. */
    private String strip(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        assertTrue(r.cards.stream().anyMatch(Isotope::isGw), "the GW in the Rocket");
        p.hand.removeIf(GwSupportResearchTest::sup);
        for (String k : com.hf4all.game.engine.StateOps.STACKS) {
            Stack o = p.stacks.get(k);
            if (o != null && o != r) o.cards.removeIf(c -> c.crew == null && sup(c.id));
        }
        String zone = GameData.get().map.zoneOf(r.node);
        assertEquals(0, GwRocketGoal.lack(r.cards, zone), "the scenario's GW Operational");
        // one support of the Rocket's taken off it, back on top of its deck: the GW one short, the card that helps on a deck top
        for (CardInst c : List.copyOf(r.cards)) {
            if (Isotope.isGw(c) || c.crew != null || !sup(c.id) || GameData.get().cards.def(c.id).w == null) continue;
            List<CardInst> without = new java.util.ArrayList<>(r.cards);
            without.remove(c);
            if (GwRocketGoal.lack(without, zone) == 0) continue;
            r.cards.remove(c);
            String d = GameData.get().cards.deckOf(c.id);
            g.decks.get(d).remove(c.id);
            g.decks.get(d).add(0, c.id);
            RocketKit.syncDryJettison(p);
            assertTrue(gw.fixes(g, me, "rocket").isEmpty(), "no support of ours: " + gw.fixes(g, me, "rocket"));
            return c.id;
        }
        return null;
    }

    @Test
    void aGwShortOfASupportWeHaveNoneOfResearchesOne() throws Exception {
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GameState g = setUp(params);
        int me = 0;
        String top = strip(g, me);
        assertNotNull(top, "a support that helps in some deck");
        Player p = g.players.get(me);
        p.hand.removeIf(id -> !Contracts.isContract(id)); // room in the Hand
        String deck = GwPlanBuilder.supportDeck(g, me, "rocket");
        assertEquals(GameData.get().cards.deckOf(top), deck, "the deck of the support that helps");
        // FW-34: the Rocket sets out for where the support comes aboard first, the research on the way (the Operation beside the move)
        MacroAction f = GwPlanBuilder.next(gw, g, me, planner.context(), params);
        assertNotNull(f, "the builder's first step with no support of ours");
        assertTrue(f.label().startsWith("fly the GW Rocket"), "the flight first: " + f.label());
        g.turn.moved = true;
        MacroAction a = GwPlanBuilder.next(gw, g, me, planner.context(), params);
        assertNotNull(a, "the builder's next step with no support of ours");
        assertTrue(a.label().contains("research " + GwPlanBuilder.name(top)), "the research of the support: " + a.label());
    }

    /**
     * FW-35 (g114 fw33b P0 Y43-Y64): no deck's visible top gives what the GW lacks, the card that does lies under a deck's top - the builder
     * cycles a support deck that holds such cards (its plan ends there, planned anew on the new top) instead of returning none.
     */
    @Test
    void noDeckTopThatHelpsCyclesASupportDeck() throws Exception {
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GameState g = setUp(params);
        int me = 0;
        String top = strip(g, me);
        assertNotNull(top, "a support that helps in some deck");
        Player p = g.players.get(me);
        p.hand.removeIf(id -> !Contracts.isContract(id));
        List<String> deck = g.decks.get(GameData.get().cards.deckOf(top));
        deck.remove(top);
        deck.add(3, top);
        assertEquals(null, GwPlanBuilder.supportDeck(g, me, "rocket"), "no deck top that helps");
        assertNotNull(GwPlanBuilder.cycleDeck(g, me, "rocket"), "a support deck with a card that helps under its top");
        g.turn.moved = true;
        MacroAction a = GwPlanBuilder.next(gw, g, me, planner.context(), params);
        assertNotNull(a, "the builder's step with no deck top that helps");
        assertTrue(a.label().startsWith(GwPlanBuilder.CYCLED), "the deck cycled: " + a.label());
    }

    @Test
    void aFullHandMakesRoomForTheSupportFirst() throws Exception {
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GameState g = setUp(params);
        int me = 0;
        String top = strip(g, me);
        assertNotNull(top, "a support that helps in some deck");
        Player p = g.players.get(me);
        p.hand.removeIf(id -> !Contracts.isContract(id));
        // five thrusters no goal of this planner values: over the academia limit (I2a)
        for (String id : List.copyOf(g.decks.get("thruster")).subList(0, 5)) { g.decks.get("thruster").remove(id); p.hand.add(id); }
        p.aquas = 0; // no discard paid for
        g.turn.moved = true; // FW-34: the flight goes first; the room is made beside it
        MacroAction a = GwPlanBuilder.next(gw, g, me, planner.context(), params);
        assertNotNull(a, "the builder's next step with a full Hand");
        assertTrue(a.label().startsWith("sell hand") || a.label().startsWith("discard") || a.label().startsWith("boost"),
                "room in the Hand for " + GwPlanBuilder.name(top) + ": " + a.label());
    }

    /**
     * FW-33 (g108 fw32 P1 Y59): the GW in the Outpost at Flora lacks a reactor (the reactor deck's top), the Rocket at the Bank with a Hand of
     * four kit patents. Plain, the builder flies the Rocket to the Outpost (the swapped GW then has no thrust and no fuel to reach a support);
     * with the preload, the support is taken aboard first - here its research (a card discarded for it: no goal of this planner keeps them).
     */
    @Test
    void aGwInAnOutpostTakesItsSupportAboardBeforeTheFetch() throws Exception {
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GameState g = Json.read(new String(GwSupportResearchTest.class.getClassLoader().getResourceAsStream("fixtures/g108-fw32-y59.json").readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null;
        int me = 1;
        g.current = me;
        planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(gw));
        gw.begin(planner.context());
        assertEquals("out1", GwRocketGoal.gwStack(g, me));
        MacroAction plain = GwPlanBuilder.next(gw, g, me, planner.context(), params);
        assertNotNull(plain);
        assertTrue(plain.label().startsWith("fly"), "plain: the fetch first: " + plain.label());
        MacroAction pre = GwPlanBuilder.next(gw, g, me, planner.context(), params, true);
        assertNotNull(pre, "the preload's step");
        assertTrue(pre.label().contains("research Penning Trap") || pre.label().startsWith("boost") || pre.label().startsWith("sell hand"),
                "the reactor's research (or the room for it) before the fetch: " + pre.label());
    }
}
