package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Pendings;
import com.hf4all.game.engine.OpenAuction;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Change 150: the initiator of a research auction wins a tie it is in (I2), so it matches a rival's bid instead of raising. */
class ResearchAuctionBidTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final OutOfTurn.Advisor WANTS_ALL = new OutOfTurn.Advisor() {
        @Override public boolean wantsCard(GameState g, String cardId, String deck) { return true; }
        @Override public String wantedIdeology(GameState g) { return null; }
        @Override public double cardValue(GameState g, String cardId) { return 1; }
        @Override public boolean timepieceBusy(GameState g, int seat) { return false; }
        @Override public ContractEvaluator.Eval contractEval(GameState g, String cardId, String side, int maxYears) { return null; }
    };

    private static GameState twoSeats() {
        return StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)),
                List.of("m0", "m1", "m2"), false, true);
    }

    @Test
    void theInitiatorMatchesARivalBidAndWinsTheTie() {
        GameState g = twoSeats();
        int me = g.current, rival = 1 - me;
        g.players.get(me).aquas = 10;
        g.players.get(rival).aquas = 10;
        String top = g.decks.get("thruster").get(0);
        Operations.startAuction(g, "thruster", null, null);
        OutOfTurn oot = new OutOfTurn(BotParams.defaults());

        Cmd open = oot.decide(g, me, Pendings.of(g), WANTS_ALL, new ArrayList<>());
        assertEquals("ops.bid", open.cmd());
        OpenAuction.bid(g, 0);
        Cmd rivalBid = oot.decide(g, rival, Pendings.of(g), WANTS_ALL, new ArrayList<>());
        assertEquals("[1]", rivalBid.args().toString(), "a rival must raise to win: " + rivalBid.label());
        OpenAuction.bid(g, 1);

        Cmd reply = oot.decide(g, me, Pendings.of(g), WANTS_ALL, new ArrayList<>());
        assertEquals("ops.bid", reply.cmd());
        assertEquals("[1]", reply.args().toString(), "the initiator matches: " + reply.label());
        OpenAuction.bid(g, 1);
        while (g.pending != null && OpenAuction.isAuction(g.pending)) {
            int seat = g.pending.turn;
            Cmd c = oot.decide(g, seat, Pendings.of(g), WANTS_ALL, new ArrayList<>());
            if ("ops.pass".equals(c.cmd())) OpenAuction.pass(g);
            else if ("ops.bid".equals(c.cmd())) OpenAuction.bid(g, c.args().get(0).getAsInt());
            else fail("unexpected " + c.cmd());
        }
        assertTrue(g.players.get(me).hand.contains(top), "the initiator won the tie at 1");
        assertEquals(9, g.players.get(me).aquas, "paid 1, not 2");
    }
}
