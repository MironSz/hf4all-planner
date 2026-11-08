package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The user's rule of 2026-11-06: a Factory of the type that makes the kit's robonaut and refinery on their Black-Sides is wanted (doubly for a
 * Black-Side that needs no supports), and at such a Factory the kit is made into the Rocket, with no boost from home.
 */
class KitBlackSideTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    /** A robonaut and a refinery of the decks whose Black-Sides share a spectral type, and a Site of it. */
    private record Pair(GameState g, int me, String robo, String ref, String spec, String site) {}

    private static String spec(String id) { return Cards.sideStats(id, "b").spec; }

    /** The first pair whose Black-Sides alone, made at a Factory of their type with the Rocket standing there, make a kit that industrializes. */
    private static Pair pair() {
        GameState base = FactoryNetworkGoalTest.home();
        GameMap map = GameData.get().map;
        for (String robo : List.copyOf(base.decks.get("robonaut"))) for (String ref : List.copyOf(base.decks.get("refinery"))) {
            if (GameData.get().cards.def(robo).b == null || GameData.get().cards.def(ref).b == null) continue;
            String spec = spec(robo);
            if (spec == null || "ANY".equals(spec) || !spec.equals(spec(ref))) continue;
            String site = map.sites().stream().filter(n -> spec.equals(n.spec)).map(n -> n.id).findFirst().orElse(null);
            if (site == null) continue;
            GameState g = FactoryNetworkGoalTest.home();
            int me = g.current;
            Player p = g.players.get(me);
            for (String id : List.of(robo, ref)) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
            Site s = StateOps.site(g, site);
            s.claim = me;
            s.factory = true;
            p.stacks.rocket = Stack.at(site);
            StateOps.syncRocketDry(p);
            if (!FactoryKitGoal.etKits(g, me, null).isEmpty()) return new Pair(g, me, robo, ref, spec, site);
        }
        return null;
    }

    private static GoalContext ctx() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), new FactoryNetworkGoal(PARAMS)));
        return planner.context();
    }

    @Test
    void theKitIsMadeIntoTheRocketAtAFactoryOfItsBlackSideType() {
        Pair x = pair();
        assertNotNull(x, "a robonaut and a refinery with Black-Sides of one type that work alone");
        FactoryKitGoal.EtKit et = FactoryKitGoal.etKits(x.g(), x.me(), null).get(0);
        assertEquals(x.site(), et.node());
        GoalContext ctx = ctx();
        FactoryKitGoal goal = new FactoryKitGoal(Map.of("type", "any"), PARAMS);
        goal.begin(ctx);
        List<Boost> made = goal.boosts(x.g(), x.me(), ctx).stream().filter(b -> EtProduceLeaf.NAME.equals(b.to())).toList();
        assertEquals(et.flips().size(), made.size(), "one ET production per card: " + made);
        for (Boost b : made) {
            assertEquals(x.site(), b.params().get("site"));
            assertEquals("rocket", b.params().get("into"));
        }
        assertEquals(new Currency(PARAMS).turns(et.ops()), goal.distance(x.g(), x.me()), 1e-9, "the ET productions, no boost from home");
    }

    @Test
    void noKitIsMadeAwayFromTheFactoryTypeOrWithTheKitAboard() {
        Pair x = pair();
        assertNotNull(x);
        Site s = StateOps.site(x.g(), x.site());
        s.factory = false;
        assertTrue(FactoryKitGoal.etKits(x.g(), x.me(), null).isEmpty(), "no Factory, no ET production");
        s.factory = true;
        Player p = x.g().players.get(x.me());
        for (String id : List.of(x.robo(), x.ref())) {
            p.hand.remove(id);
            p.stacks.rocket.cards.add(com.hf4all.game.model.CardInst.patent(id, "b", 992000 + p.stacks.rocket.cards.size()));
        }
        StateOps.syncRocketDry(p);
        assertTrue(FactoryKitGoal.etKits(x.g(), x.me(), null).isEmpty(), "the kit is aboard already");
    }

    @Test
    void aFactoryTypeThatMakesTheKitOnItsBlackSideIsWanted() {
        Pair x = pair();
        assertNotNull(x);
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(x.g().players.get(x.me())));
        Site s = StateOps.site(x.g(), x.site());
        Map<String, Double> with = FactoryKitGoal.blackTypePull(x.g(), x.me(), null, PARAMS.factoryNetwork.kitBlackTypeBonus);
        assertFalse(with.containsKey(x.spec()), "a Factory of the type is ours: no pull");
        s.factory = false;
        s.claim = null;
        Map<String, Double> pull = FactoryKitGoal.blackTypePull(x.g(), x.me(), null, PARAMS.factoryNetwork.kitBlackTypeBonus);
        double expect = 0;
        for (String[] c : List.of(new String[]{x.robo(), "robonaut"}, new String[]{x.ref(), "refinery"}))
            expect += PARAMS.factoryNetwork.kitBlackTypeBonus * (FactoryKitGoal.aloneOnBlack(c[0], c[1], zone) ? 2 : 1);
        assertEquals(expect, pull.get(x.spec()), 1e-9);
        Map<String, Double> plain = new FactoryNetworkGoal(PARAMS).siteMap(FactoryNetworkGoalTest.home(), x.me(), null);
        Map<String, Double> wanted = new FactoryNetworkGoal(PARAMS).siteMap(x.g(), x.me(), null);
        String site = plain.keySet().stream().filter(n -> x.spec().equals(GameData.get().map.node(n).spec)).findFirst().orElseThrow();
        assertTrue(wanted.get(site) > plain.get(site) * (1 + expect) * 0.5, "the Site of the type pulls: " + plain.get(site) + " -> " + wanted.get(site));
        // Change 66: the rank's penalty of a less wanted Site grows with the pull, not only with the wanted type's bonus.
        FactoryNetworkGoal goal = FactoryNetworkGoalTest.goal();
        assertTrue(goal.rankBonus(x.g(), x.me()) >= expect - 1e-9, "rank bonus " + goal.rankBonus(x.g(), x.me()) + " >= " + expect);
    }
}
