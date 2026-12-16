package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.StateCopy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HybridArchitectureTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState freshStandardGame(int cycles) {
        return StateOps.newGame(7, cycles,
                List.of(new StateOps.PlayerConfig("P0", "CW", 0),
                        new StateOps.PlayerConfig("P1", "CY", 0)),
                List.of("m0", "m1", "m2"), false, true);
    }

    @Test
    void phaseManagerCurvesAreSmoothAndBounded() {
        GameState g = freshStandardGame(7);
        g.year = 0;
        double earlyVp = PhaseManager.vpWeight(g);
        double earlyDamper = PhaseManager.auctionDamper(g);
        assertEquals(1.0, earlyVp + PhaseManager.engineWeight(g), 1e-9);
        assertEquals("EARLY", PhaseManager.phaseName(g));

        g.year = 42;
        double midVp = PhaseManager.vpWeight(g);
        assertEquals("MID", PhaseManager.phaseName(g));

        g.year = 78;
        double lateVp = PhaseManager.vpWeight(g);
        double lateDamper = PhaseManager.auctionDamper(g);
        assertEquals("LATE", PhaseManager.phaseName(g));
        assertTrue(PhaseManager.isEndgame(g));

        assertTrue(earlyVp < midVp && midVp < lateVp);
        assertTrue(lateVp > 0.75 && earlyVp < 0.15);
        assertTrue(earlyDamper > 0.99 && lateDamper < earlyDamper && lateDamper >= 0.15);
    }

    @Test
    void milestoneManagerGatesLateGoalsUntilPrerequisitesMet() {
        GameState g = freshStandardGame(7);
        MilestoneManager.Snapshot init = MilestoneManager.evaluate(g, 0);
        assertFalse(init.homeBernal());
        assertFalse(init.firstFactory());
        assertFalse(init.allowGwPlanning());
        assertFalse(init.allowFreighterPlanning());
        assertFalse(init.allowDirtsideBernal());

        // Simulate anchored Home Bernal + 1st Factory
        Stack bernal = new Stack();
        bernal.node = "91";
        bernal.anchored = 1;
        g.players.get(0).stacks.kalpana = bernal;
        String siteId = GameData.get().map.sites().get(0).id;
        Site site = StateOps.site(g, siteId);
        site.claim = 0;
        site.factory = true;

        MilestoneManager.Snapshot mid = MilestoneManager.evaluate(g, 0);
        assertTrue(mid.homeBernal());
        assertTrue(mid.firstFactory());
        assertTrue(mid.allowGwPlanning());
        assertTrue(mid.allowFreighterPlanning());
        assertTrue(mid.allowDirtsideBernal());
        assertTrue(mid.allowFuturesPlanning());
    }

    @Test
    void auctionValuatorRespectsCapsAndLateDamper() {
        BotParams params = BotParams.defaults();
        AuctionValuator val = new AuctionValuator(params);
        GameState g = freshStandardGame(7);
        g.players.get(0).aquas = 12;

        OutOfTurn.Advisor advisor = new OutOfTurn.Advisor() {
            @Override public boolean wantsCard(GameState gs, String cardId, String deck) { return !"reactor".equals(deck); }
            @Override public String wantedIdeology(GameState gs) { return "unity"; }
            @Override public double cardValue(GameState gs, String cardId) {
                return "reactor".equals(GameData.get().cards.deckOf(cardId)) ? 0.0 : 1.0;
            }
            @Override public boolean timepieceBusy(GameState gs, int seat) { return false; }
            @Override public ContractEvaluator.Eval contractEval(GameState gs, String cardId, String side, int maxYears) { return null; }
        };

        String unwanted = g.decks.get("reactor").get(0);
        assertEquals(-1, val.maxBid(g, 0, unwanted, "reactor", true, advisor));

        String thruster = g.decks.get("thruster").get(0);
        int earlyOwnBid = val.maxBid(g, 0, thruster, "thruster", true, advisor);
        int earlyRivalBid = val.maxBid(g, 0, thruster, "thruster", false, advisor);
        assertTrue(earlyOwnBid >= 1 && earlyOwnBid <= params.research.maxBidOwn);
        assertTrue(earlyRivalBid >= 1 && earlyRivalBid <= params.research.maxBidRival);

        g.year = 83;
        int lateBid = val.maxBid(g, 0, thruster, "thruster", true, advisor);
        assertTrue(lateBid <= earlyOwnBid);
    }

    @Test
    void stateEvaluatorIsFastAndMonotonic() {
        BotParams params = BotParams.defaults();
        StateEvaluator eval = new StateEvaluator(params);
        GameState base = freshStandardGame(7);

        double baseScore = eval.eval(base, 0);

        GameState withFactory = StateCopy.copy(base);
        String siteId = GameData.get().map.sites().get(0).id;
        Site fSite = StateOps.site(withFactory, siteId);
        fSite.claim = 0;
        fSite.factory = true;
        assertTrue(eval.eval(withFactory, 0) > baseScore, "adding a Factory raises Eval(S)");

        GameState withHome = StateCopy.copy(base);
        Stack hb = new Stack();
        hb.node = "91";
        hb.anchored = 1;
        withHome.players.get(0).stacks.kalpana = hb;
        assertTrue(eval.eval(withHome, 0) > baseScore, "anchoring Home Bernal raises Eval(S)");

        long t0 = System.nanoTime();
        double sum = 0;
        for (int i = 0; i < 1000; i++) sum += eval.eval(withFactory, 0);
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue(sum > 0);
        assertTrue(ms < 500, "1000 StateEvaluator calls should finish well under 500ms, took " + ms + "ms");
    }

    @Test
    void hybridBotRegisteredAndPlaysCleanShortGame() {
        assertTrue(BotKinds.known(BotKinds.HYBRID));
        DecisionLog log = new DecisionLog();
        BotGame.Result r = BotGame.play(BotGame.Config.twoSeats(7), List.of(BotParams.defaults()), log, 50_000, Long.MAX_VALUE, 10, HybridBot::new);
        assertTrue(r.state().year >= 10 || r.state().gameOver != null, "opening reached year 10: Y" + r.state().year);
        assertTrue(r.millis() < 120_000, "10-year opening finished within budget: " + r.millis() + "ms");
        assertEquals(0, log.refusals(), "0 engine refusals");
        assertEquals(0, log.hardViolations(), "0 hard invariant violations");
        assertEquals(2, r.state().players.size());
    }
}
