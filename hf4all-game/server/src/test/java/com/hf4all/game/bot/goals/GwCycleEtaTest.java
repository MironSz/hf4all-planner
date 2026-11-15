package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FW-20b (g113 P0, FW-21 round, Y64): the GW deck cycled toward a card our Factory makes - the cycle's research puts a GW card no Factory
 * of ours makes into the Hand (a card to sell). The GW model read that card as "our GW" with no maker and closed the way: every cycle
 * step priced eta:gw -4.67. With it: the way is read from the deck as without the card.
 */
class GwCycleEtaTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState load() throws Exception {
        GameState g = Json.read(new String(GwCycleEtaTest.class.getClassLoader().getResourceAsStream("fixtures/gw-scn2c-y52.json").readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null;
        g.current = 0;
        g.players.get(0).stacks.rocket.cards.removeIf(c -> Isotope.isGw(c)); // P0 without its GW: the deck's way
        return g;
    }

    @Test
    void aGwCardToSellInTheHandDoesNotCloseTheDecksWay() throws Exception {
        GameState g = load();
        int me = 0;
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        FactoryNetworkGoal net = new FactoryNetworkGoal(params);
        planner.begin(List.of(gw, net));
        gw.begin(planner.context());
        net.begin(planner.context());
        // a card our Factory makes at the deck's bottom: the cycle's way is open
        String ours = null;
        for (int i = 100; i < 200 && ours == null; i++) {
            String id = "M1W" + i;
            if (Isotope.DECK.equals(com.hf4all.game.data.GameData.get().cards.deckOf(id)) && !g.decks.get(Isotope.DECK).contains(id)
                    && !GwRocketGoal.makers(g, me, id).isEmpty()) ours = id;
        }
        assertNotNull(ours, "a GW card a Factory of P0 makes");
        String o = ours;
        for (var p : g.players) { p.hand.remove(o); for (String k : List.of("rocket", "out1", "out2", "freighter")) { var st = p.stacks.get(k); if (st != null) st.cards.removeIf(x -> x.id.equals(o)); } }
        g.decks.get(Isotope.DECK).remove(o);
        g.decks.get(Isotope.DECK).add(o);
        GwProject.Eta before = gw.eta(g, me);
        assertTrue(before.open(), "the cycle's way: " + before.line());
        String dead = null;
        FactoryNetworkGoal.Assessment as = net.assess(g, me);
        String kitType = as.site() == null || as.site().node() == null ? null : com.hf4all.game.data.GameData.get().map.node(as.site().node()).spec;
        for (String id : g.decks.get(Isotope.DECK))
            if (GwRocketGoal.makers(g, me, id).isEmpty() && !gw.planTypes(g, me).contains(GwRocketGoal.blackSpec(id))
                    && !GwRocketGoal.blackSpec(id).equals(kitType)) { dead = id; break; }
        assertNotNull(dead, "a GW card P0 does not make");
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        c.decks.get(Isotope.DECK).remove(dead);
        c.players.get(me).hand.add(dead);
        GwProject.Eta after = gw.eta(c, me);
        assertFalse(after.why().contains("no maker Factory of ours") && !before.why().contains("no maker Factory of ours"),
                "the card to sell is not our GW: " + after.line() + " / without it: " + before.line());
        assertEquals(before.open(), after.open(), "the way as without the card: " + after.line() + " / " + before.line());
    }

    /**
     * FW-24 (g114 P1, FW-20c round, Y53-Y61): research is barred with 4+ patents in the Hand (I2a). The deck's way with a full Hand reads the
     * Operations that make room: one Turn more per card over the limit - a sale (or a boost) of a spare card is a step of the GW's way.
     */
    @Test
    void aFullHandCostsTheSalesBeforeTheResearch() throws Exception {
        GameState g = load();
        int me = 0;
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        FactoryNetworkGoal net = new FactoryNetworkGoal(params);
        planner.begin(List.of(gw, net));
        gw.begin(planner.context());
        net.begin(planner.context());
        String ours = null;
        for (int i = 100; i < 200 && ours == null; i++) {
            String id = "M1W" + i;
            if (Isotope.DECK.equals(com.hf4all.game.data.GameData.get().cards.deckOf(id)) && !g.decks.get(Isotope.DECK).contains(id)
                    && !GwRocketGoal.makers(g, me, id).isEmpty()) ours = id;
        }
        assertNotNull(ours, "a GW card a Factory of P0 makes");
        String o = ours;
        for (var p : g.players) { p.hand.remove(o); for (String k : List.of("rocket", "out1", "out2", "freighter")) { var st = p.stacks.get(k); if (st != null) st.cards.removeIf(x -> x.id.equals(o)); } }
        g.decks.get(Isotope.DECK).remove(o);
        g.decks.get(Isotope.DECK).add(o);
        g.players.get(me).hand.clear();
        GwProject.Eta empty = gw.eta(g, me);
        assertTrue(empty.open(), "the cycle's way: " + empty.line());
        List<String> spare = g.decks.get("radiator");
        for (int k = 0; k < 5; k++) g.players.get(me).hand.add(spare.remove(spare.size() - 1));
        GwProject.Eta five = gw.eta(g, me);
        g.players.get(me).hand.remove(0);
        GwProject.Eta four = gw.eta(g, me);
        assertTrue(five.open() && four.open(), five.line() + " / " + four.line());
        assertEquals(1.0, five.turns() - four.turns(), 1e-6, "one Hand card more over the limit is one sale more: " + five.line() + " / " + four.line());
        assertTrue(four.turns() > empty.turns(), "a full Hand is slower than an empty one: " + four.line() + " / " + empty.line());
    }
}
