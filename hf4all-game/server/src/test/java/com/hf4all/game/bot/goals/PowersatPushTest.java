package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The user's rules of 2026-11-06: with the Powersat Ability a thruster that can be pushed is worth a little more; with such a thruster, a push Site is wanted a little more. */
class PowersatPushTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.GoodRocket.legacyShip(BotParams.defaults()); // SQ-11: tests of the old ship view (no Q)

    /** The first thruster of the deck with the push symbol on its White-Side. */
    private static String pushThruster(GameState g) {
        for (String id : g.decks.get("thruster")) if (GoodRocketGoal.pushable(CardInst.patent(id, "w", 0))) return id;
        return null;
    }

    @Test
    void aPushedThrusterIsWorthMoreWithThePowersat() {
        GameState g = null;
        int me = 0;
        Player p = null;
        GoodRocketGoal ship = new GoodRocketGoal(PARAMS);
        GoodRocketGoal.Kit without = null;
        for (String id : List.copyOf(FactoryNetworkGoalTest.home().decks.get("thruster"))) { // one that flies alone, its kit the best ship
            if (!GoodRocketGoal.pushable(CardInst.patent(id, "w", 0))) continue;
            g = FactoryNetworkGoalTest.home();
            me = -1;
            for (Player q : g.players) if (me < 0 && !StateOps.hasPowersat(g, q)) me = q.idx; // a faction without the Powersat privilege
            assertTrue(me >= 0, "a seat without the Powersat");
            p = g.players.get(me);
            g.decks.get("thruster").remove(id);
            p.hand.clear();
            p.hand.add(id);
            GoodRocketGoal.Kit k = ship.bestKit(g, me, List.of());
            if (k.cards().stream().anyMatch(o -> o.card().id.equals(id))) { without = k; break; }
        }
        assertNotNull(without, "a thruster with the push symbol that flies alone");
        p.powersat = true;
        GoodRocketGoal.Kit with = new GoodRocketGoal(PARAMS).bestKit(g, me, List.of());
        double gain = ship.view(without) - ship.view(with);
        assertTrue(StateOps.hasPowersat(g, p));
        assertTrue(gain > 0 && gain <= PARAMS.goodRocket.pushBonus + 1e-9, "the push bonus: " + gain);
    }

    @Test
    void aPushSiteIsWantedMoreWithAThrusterThatCanBePushed() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        GameMap map = GameData.get().map;
        p.hand.clear();
        Map<String, Double> plain = new FactoryNetworkGoal(PARAMS).siteMap(g, me, null);
        String push = plain.keySet().stream().filter(n -> map.node(n).push).findFirst().orElseThrow();
        String other = plain.keySet().stream().filter(n -> !map.node(n).push).findFirst().orElseThrow();
        String id = pushThruster(g);
        g.decks.get("thruster").remove(id);
        p.hand.add(id);
        Map<String, Double> pushed = new FactoryNetworkGoal(PARAMS).siteMap(g, me, null);
        assertEquals(plain.get(push) * (1 + PARAMS.siteMap.wPushSite), pushed.get(push), 1e-9);
        assertEquals(plain.get(other), pushed.get(other), 1e-9, "another Site keeps its want");
    }
}
