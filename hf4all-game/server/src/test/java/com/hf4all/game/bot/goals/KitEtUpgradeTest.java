package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 160 (seed 131, 2026-11-09): with the Rocket at a Factory of ours, the factory kit's Hand cards of the Factory's type are made there on
 * their Black-Side into the Rocket when that betters the kit - P0 at its C Factory on Mars held the kit [Rock Splitter, CVD Molding, Cascade
 * Photovoltaic]; Cascade Photovoltaic's Black-Side Buckyball C60 is a lighter generator of the same power, so the boost of the rest is cheaper.
 */
class KitEtUpgradeTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String ROCK_SPLITTER = "CB061", CVD_MOLDING = "CF070", CASCADE = "CG106";
    private static final String MARS_NP = "340"; // a C Site

    private static GameState kitAtTheFactory(boolean factory) {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String id : List.of(ROCK_SPLITTER, CVD_MOLDING, CASCADE)) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
        Site s = StateOps.site(g, MARS_NP);
        s.claim = me;
        s.factory = factory;
        p.stacks.rocket = Stack.at(MARS_NP);
        StateOps.syncRocketDry(p);
        return g;
    }

    private static GoalContext ctx() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), new FactoryNetworkGoal(PARAMS)));
        return planner.context();
    }

    private static FactoryKitGoal goal(GoalContext ctx) {
        FactoryKitGoal goal = new FactoryKitGoal(Map.of("type", "any"), PARAMS);
        goal.begin(ctx);
        return goal;
    }

    /**
     * SQ-08 (q9-s11485 Y55-Y57): a committed plan's ET production kept the Hand index of plan time, so a boost of an earlier Hand card in
     * between shifted it onto another card. The production finds its card by id when it runs.
     */
    @Test
    void anEtProductionFindsItsCardAfterTheHandShifts() {
        GameState g = kitAtTheFactory(true);
        int me = g.current;
        GoalContext ctx = ctx();
        EtProduceLeaf leaf = new EtProduceLeaf(Map.of("site", MARS_NP, "card", CASCADE, "into", "new"), PARAMS);
        leaf.begin(ctx);
        List<com.hf4all.game.bot.MacroAction> made = leaf.propose(g, me, ctx);
        assertEquals(1, made.size(), "the production is proposed: " + made);
        Player p = g.players.get(me);
        assertEquals(2, p.hand.indexOf(CASCADE));
        p.hand.remove(ROCK_SPLITTER); // the Hand card before it leaves (a boost): Cascade is now index 1
        assertNull(made.get(0).invalid(g, me), "still valid after the shift");
        com.hf4all.game.bot.Simulator sim = new com.hf4all.game.bot.Simulator(g, me, PARAMS);
        assertTrue(made.get(0).run(sim), sim.lastRefusal());
        List<String> hand = sim.state().players.get(me).hand;
        assertTrue(!hand.contains(CASCADE) && hand.contains(CVD_MOLDING), "Cascade made, CVD Molding kept: " + hand);
    }

    @Test
    void theKitsCardOfTheFactorysTypeIsMadeIntoTheRocket() {
        assertEquals("C", GameData.get().map.node(MARS_NP).spec);
        GameState g = kitAtTheFactory(true);
        int me = g.current;
        GoalContext ctx = ctx();
        FactoryKitGoal goal = goal(ctx);
        assertTrue(FactoryKitGoal.kit(g, me, ctx).complete(), "the kit is whole in the Hand: " + FactoryKitGoal.kit(g, me, ctx));
        FactoryKitGoal.EtUpgrade up = goal.etUpgrade(g, me);
        assertNotNull(up, "Buckyball C60 Photovoltaic betters the kit");
        assertEquals(List.of(CASCADE), up.flips().stream().map(o -> o.card().id).toList());
        List<Boost> asks = goal.boosts(g, me, ctx).stream().filter(b -> EtProduceLeaf.NAME.equals(b.to())).toList();
        assertEquals(1, asks.size(), "one ET production: " + asks);
        assertEquals(Map.of("site", MARS_NP, "card", CASCADE, "into", "rocket"), asks.get(0).params());
        double before = goal.distance(g, me);

        // The ET production, as the engine makes it: the card leaves the Hand, its Black-Side joins the Rocket.
        Player p = g.players.get(me);
        p.hand.remove(CASCADE);
        p.stacks.rocket.cards.add(CardInst.patent(CASCADE, "b", 993000));
        StateOps.syncRocketDry(p);
        GoalContext ctx2 = ctx();
        FactoryKitGoal after = goal(ctx2);
        FactoryKitGoal.Kit kit = FactoryKitGoal.kit(g, me, ctx2);
        assertTrue(kit.complete() && kit.cards().stream().anyMatch(o -> o.card().id.equals(CASCADE) && "b".equals(o.card().side)), "the kit counts the made card aboard: " + kit);
        assertNull(after.etUpgrade(g, me), "nothing more to make");
        assertTrue(after.distance(g, me) < before - 1e-9, "the ET production is a gain: " + before + " -> " + after.distance(g, me));
    }

    /**
     * Change 161 (seed 139 P0 Y45-Y52, g08): at its D Factory on Hyperion the kit's Flywheel Tractor was made as Electrophoretic Sandworm (ISRU 1, no
     * supports); its quality credit was larger than the Turn left, the distance read 0 in the Hand already, and Froth Flotation (Femtochemistry,
     * the refinery needing nothing) was never made - the last ET production of a made kit must still gain.
     */
    @Test
    void theLastCardOfAMadeKitStillGains() {
        String hyperion = "1147", tractor = "CB059", froth = "CF076";
        assertEquals("D", GameData.get().map.node(hyperion).spec);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String id : List.of(tractor, froth)) g.decks.get(GameData.get().cards.deckOf(id)).remove(id);
        p.hand.add(froth);
        Site s = StateOps.site(g, hyperion);
        s.claim = me;
        s.factory = true;
        p.stacks.rocket = Stack.at(hyperion);
        p.stacks.rocket.cards.add(CardInst.patent(tractor, "b", 993100));
        StateOps.syncRocketDry(p);
        double before = goal(ctx()).distance(g, me);
        p.hand.remove(froth);
        p.stacks.rocket.cards.add(CardInst.patent(froth, "b", 993101));
        StateOps.syncRocketDry(p);
        GoalContext ctx = ctx();
        assertTrue(FactoryKitGoal.kit(g, me, ctx).onMap(), "the made kit is aboard");
        double after = goal(ctx).distance(g, me);
        assertTrue(after < before - 1e-9, "the last ET production gains: " + before + " -> " + after);
    }

    /**
     * Change 208 (the user's ideal of 2026-11-10: the robonaut and the refinery made on their Black-Sides, no supports, the Rocket takes both):
     * at our D Factory on Hyperion with the refinery Froth Flotation in the Hand (Femtochemistry, D, needs nothing), the robonaut deck's top
     * Flywheel Tractor (Electrophoretic Sandworm, D, no supports) is asked for, and the Hand card the made kit takes is worth keeping.
     */
    @Test
    void aRobonautMadeAloneOnItsBlackSideIsResearchedForTheMadeKit() {
        String hyperion = "1147", tractor = "CB059", froth = "CF076";
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String id : List.of(tractor, froth)) g.decks.get(GameData.get().cards.deckOf(id)).remove(id);
        p.hand.add(froth);
        g.decks.get("robonaut").add(0, tractor);
        Site s = StateOps.site(g, hyperion);
        s.claim = me;
        s.factory = true;
        p.stacks.rocket = Stack.at(hyperion);
        StateOps.syncRocketDry(p);
        GoalContext ctx = ctx();
        FactoryKitGoal goal = goal(ctx);
        List<Boost> asks = goal.boosts(g, me, ctx).stream().filter(b -> com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.NAME.equals(b.to()) && "robonaut".equals(b.params().get("deck"))).toList();
        assertTrue(asks.stream().anyMatch(b -> b.note().contains("no supports")), "the Black-Side robonaut is asked for: " + goal.boosts(g, me, ctx));
        p.hand.add(tractor);
        g.decks.get("robonaut").remove(tractor);
        GoalContext ctx2 = ctx();
        assertTrue(FactoryKitGoal.etKits(g, me, ctx2).stream().anyMatch(e -> e.node().equals(hyperion) && e.flips().size() == 2), "the kit made at Hyperion: " + FactoryKitGoal.etKits(g, me, ctx2));
    }

    @Test
    void noUpgradeAwayFromAFactory() {
        GameState g = kitAtTheFactory(false);
        GoalContext ctx = ctx();
        assertNull(goal(ctx).etUpgrade(g, g.current), "a Claim is no Factory");
    }
}
