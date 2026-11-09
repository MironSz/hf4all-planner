package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

/** Fragment 13: the endgame's conversions, one kit per card. */
class Fragment13Test {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    @Test
    void theEndgameConvertsAquasAndCards() {
        EndgameGoal endgame = new EndgameGoal(PARAMS);
        DirtsideBernalGoal dirtside = new DirtsideBernalGoal(PARAMS);
        ColoniesGoal colonies = new ColoniesGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(endgame, dirtside, colonies, new AquasLeaf(PARAMS)));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        HomeFixtures.anchorHome(g, me);
        g.year = g.config.cycles * 12 - 10; // 10 years left
        p.aquas = 25;
        p.hand.clear();
        // Our Factory without a Colony, a spare card and a second Bernal in the Hand. Change 149: a Site whose kind promotes that Bernal,
        // with an anchorage next to it (Phobos before: Mars orbits are anchorages, but no Bernal's dome matches Phobos).
        p.hand.add(g.decks.get("thruster").remove(0));
        String bernal = null;
        for (com.hf4all.game.data.GameMap.Node n : com.hf4all.game.data.GameData.get().map.sites()) {
            if (com.hf4all.game.engine.Operations.isLuna(n.id) || n.water <= 0) continue;
            Site s = StateOps.site(g, n.id);
            if (s.claim != null) continue;
            s.claim = me;
            s.factory = true;
            for (String id : new ArrayList<>(g.decks.get("bernal")))
                if (BernalKitTestSupport.notSpecial(id) && com.hf4all.game.engine.Promotion.colonyKind(com.hf4all.game.engine.Cards.sideStats(id, "w").dome, n) != null) {
                    p.hand.add(id);
                    if (!dirtside.anchorages(g, me).isEmpty()) { bernal = id; break; }
                    p.hand.remove(id);
                }
            if (bernal != null) break;
            s.claim = null;
            s.factory = false;
        }
        assertNotNull(bernal);
        g.decks.get("bernal").remove(bernal);
        planner.begin(List.of(endgame, dirtside, colonies, new AquasLeaf(PARAMS)));
        List<MacroAction> ps = Proposals.of(endgame, g, me, planner.context());
        assertTrue(ps.stream().anyMatch(a -> a.label().contains("endgame: cards into Aquas")), "a sale: " + ps);
        List<MacroAction> cs = Proposals.of(colonies, g, me, planner.context());
        assertTrue(cs.stream().anyMatch(a -> a.label().startsWith("fly the Crew to") && a.label().endsWith("for a Colony")), "the Colony trip: " + cs);
        assertTrue(dirtside.active(g, me), "the second Bernal is pursued in the endgame");
        List<MacroAction> ds = Proposals.of(dirtside, g, me, planner.context());
        assertTrue(ds.stream().anyMatch(a -> a.label().startsWith("construct the second Bernal")), "the second Bernal: " + ds);
    }

    @Test
    void aFactoryKitCardIsNotBoostedInTheRocketKit() {
        FactoryNetworkGoal factory = new FactoryNetworkGoal(PARAMS);
        GoodRocketGoal rocket = new GoodRocketGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), rocket, factory));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        HomeFixtures.anchorHome(g, me);
        p.hand.clear();
        p.aquas = 40;
        // The factory kit's cards in the Hand, then every thruster in turn: a rocket kit that takes one of them is never boosted.
        for (String d : List.of("robonaut", "refinery", "generator", "reactor", "radiator")) p.hand.addAll(g.decks.get(d));
        FactoryKitGoal.Kit kit = factory.kit(g, me);
        List<String> ids = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) ids.add(o.card().id);
        p.hand.clear();
        for (String id : ids) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
        planner.begin(List.of(new HomeBernalGoal(PARAMS), rocket, factory));
        FactoryKitGoal.Kit fk = factory.kit(g, me);
        GoodRocketGoal.Owned shared = fk.cards().stream().filter(o -> o.handIdx() >= 0).findFirst().orElseThrow();
        // A rocket kit with that card (7 P1: Cermet NERVA in both kits) is not boosted; one with a card of its own is.
        GoodRocketGoal.Kit withShared = new GoodRocketGoal.Kit(List.of(shared), null, 0, 0, true, 0, null);
        assertTrue(rocket.sharesFactoryKit(g, me, withShared), "the factory kit's " + shared.card().id + " stays out of the rocket kit");
        p.hand.add(g.decks.get("thruster").remove(0));
        GoodRocketGoal.Owned own = new GoodRocketGoal.Owned(com.hf4all.game.model.CardInst.patent(p.hand.get(p.hand.size() - 1), "w", 990400), p.hand.size() - 1, "thruster");
        assertFalse(rocket.sharesFactoryKit(g, me, new GoodRocketGoal.Kit(List.of(own), null, 0, 0, true, 0, null)), "a card of its own is boosted");
    }

    /** Bernal cards without a special anchoring (no Epic Hazard). */
    static final class BernalKitTestSupport {
        static boolean notSpecial(String id) {
            String n = GameData.get().cards.def(id).front().name;
            return !n.contains("Lofstrom") && !n.contains("GEO Elevator");
        }
    }
}
