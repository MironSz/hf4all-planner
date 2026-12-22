package com.hf4all.game.bot.portfolio;

import com.hf4all.game.Main;
import com.hf4all.game.api.Pendings;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.ContractEvaluator;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PortfolioCoreTest {

    @BeforeAll
    static void loadData() {
        GameData.load(Main.gameRoot());
    }

    private static GameState freshGame(long seed) {
        List<StateOps.PlayerConfig> ps = List.of(
                new StateOps.PlayerConfig(null, "CW", 0),
                new StateOps.PlayerConfig(null, "CY", 0)
        );
        return StateOps.newGame(seed, 7, ps, List.of("m0", "m1", "m2", "m4"), false, true, null, true, false, false);
    }

    @Test
    void outerClusterPlannerFindsHighHydrationOuterHubs() {
        GameState g = freshGame(7);
        PortfolioConfig cfg = PortfolioConfig.defaults();
        Regime reg = Regime.analyze(g, 0, cfg);
        ShadowPrices sp = new ShadowPrices(g, 0, reg, cfg);

        List<OuterClusterPlanner.Cluster> clusters = OuterClusterPlanner.rankClusters(g, 0, reg, sp, null);
        assertFalse(clusters.isEmpty(), "Should discover outer-system Bernal anchorages");
        OuterClusterPlanner.Cluster top = clusters.get(0);
        assertTrue(OuterClusterPlanner.OUTER_ZONES.contains(top.zone()), "Top cluster must be in Jupiter+ zone");
        assertTrue(top.targetSites().size() >= 3, "Top cluster should have >=3 adjacent viable sites");
        assertTrue(top.avgHydration() >= 2.5, "Top cluster should have high average hydration, got " + top.avgHydration());
    }

    @Test
    void schedulerRespectsCommitmentHysteresisDisjointPackingAndStallGuard() {
        GameState g = freshGame(11);
        PortfolioConfig cfg = PortfolioConfig.defaults();
        cfg.commitBonusShare = 0.25;
        cfg.maxStallTurns = 2;
        Regime reg = Regime.analyze(g, 0, cfg);
        ShadowPrices sp = new ShadowPrices(g, 0, reg, cfg);
        PortfolioScheduler sched = new PortfolioScheduler(cfg);

        MpcProject pA = new MpcProject("projA", MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                "Factory A", "1061", Set.of("rocket"), Set.of("cardA"), Set.of(), 2, 1,
                10.0, 0.0, 0.0, 2, 1, true, ops -> true, st -> "step0");
        // pB is only 15% higher ROI -> should NOT break commitment to pA (needs >25%)
        MpcProject pB = new MpcProject("projB", MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                "Factory B", "623", Set.of("rocket"), Set.of("cardB"), Set.of(), 2, 1,
                11.5, 0.0, 0.0, 2, 1, true, ops -> true, st -> "step0");
        // pPar uses no rocket slot and no Operation -> packs cleanly in parallel!
        MpcProject pPar = new MpcProject("projPar", MpcProject.Kind.COLONY_IMPLANT, MpcProject.PriorityClass.BACKGROUND,
                "Free Colony", "1061", Set.of(), Set.of(), Set.of(), 0, 0,
                4.0, 0.0, 0.0, 1, 0, false, ops -> true, st -> "done");

        g.turnNo = 1;
        var s1 = sched.schedule(g, sp, 10, 5, List.of(pA, pPar));
        assertEquals("projA", s1.primary().id());
        assertEquals(1, s1.parallels().size());
        assertEquals("projPar", s1.parallels().get(0).id());
        assertTrue(s1.reservations().isCardReserved("cardA"));

        // Turn 2: pB arrives with +15% ROI -> hysteresis keeps projA
        g.turnNo = 2;
        var s2 = sched.schedule(g, sp, 10, 5, List.of(pA, pB, pPar));
        assertEquals("projA", s2.primary().id(), "Hysteresis should hold projA against +15% challenger");

        // Turn 3: milestone still "step0" -> stagnantTurns hits maxStallTurns (2) -> drops projA and switches to projB!
        g.turnNo = 3;
        var s3 = sched.schedule(g, sp, 10, 5, List.of(pA, pB, pPar));
        assertEquals("projB", s3.primary().id(), "Stall guard should blacklist stalled projA and switch to projB");
    }

    @Test
    void budgetCutsProtectsReservedCards() {
        GameState g = freshGame(13);
        Player p = g.players.get(0);
        // Add 2 real cards from patent decks to Hand for the Budget Cuts test
        String keepCard = g.decks.get("thruster").get(0);
        String dropCard = g.decks.get("radiator").get(0);
        p.hand.add(keepCard);
        p.hand.add(dropCard);

        PortfolioConfig cfg = PortfolioConfig.defaults();
        Regime reg = Regime.analyze(g, 0, cfg);
        ShadowPrices sp = new ShadowPrices(g, 0, reg, cfg);
        Reservations res = Reservations.empty();
        res.claim(new MpcProject("home", MpcProject.Kind.HOME_BERNAL, MpcProject.PriorityClass.PRIMARY,
                "Home", null, Set.of(), Set.of(keepCard), Set.of(), 0, 0,
                16.0, 0.0, 0.0, 2, 1, true, ops -> true, st -> "0"));

        List<List<Object>> opts = List.of(List.of(0), List.of(1));
        Pendings.View pv = new Pendings.View("budgetCuts", 0, "events.budgetCut", "", opts, List.of(), null, "");
        PortfolioOutOfTurn oot = new PortfolioOutOfTurn(cfg);
        ContractEvaluator ce = new ContractEvaluator(BotParams.defaults(), new InProcessRoutePlanner(BotParams.defaults()));

        Cmd cmd = oot.decide(g, 0, pv, reg, sp, res, ce, new ArrayList<>());
        assertEquals(1, cmd.args().get(0).getAsInt(), "Must discard unreserved " + dropCard + " instead of reserved " + keepCard);
    }

    @Test
    void fullSevenCycleGameCompletesCleanly() {
        BotGame.Config cfg = new BotGame.Config(7L, 7, List.of("CW", "CY"), List.of("m0", "m1", "m2", "m4"), true, true, false, false);
        DecisionLog log = new DecisionLog(false);
        BotGame.Result res = BotGame.play(cfg, List.of(BotParams.defaults()), log, 50_000, PortfolioBot::new);

        assertFalse(res.truncated(), "Game should reach gameOver without hitting act limit");
        assertNotNull(res.state().gameOver, "gameOver should be populated");
        assertEquals(2, res.scores().size());
        for (var sc : res.scores()) {
            assertTrue(sc.total > 0, "Each seat should earn positive VP, got " + sc.total);
        }
    }
}
