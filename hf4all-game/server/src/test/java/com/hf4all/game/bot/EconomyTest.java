package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.goals.Goals;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** economy-01 (changes 176-178): money turned into progress - the endgame fade of the Aqua, rich bid caps, the Black-Side sale (I3b). */
class EconomyTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String DIPOLE = "M1W158"; // Levitated Dipole 6Li-H Fusion (a GW card), on its Black-Side

    /* ---------------------------------------------------------------- change 176: the endgame fade */

    @Test
    void theFreeAquasFadeOverTheLastTwoCycles() {
        assertEquals(1, Currency.fade(PARAMS, 40), 1e-9, "two cycles or more left: no fade");
        assertEquals(1, Currency.fade(PARAMS, 24), 1e-9);
        assertEquals(0.55, Currency.fade(PARAMS, 12), 1e-9, "halfway: (0.1 + 1) / 2");
        assertEquals(PARAMS.aquas.endShare, Currency.fade(PARAMS, 0), 1e-9, "the last Turn: endShare");

        Currency cur = new Currency(PARAMS);
        try {
            Currency.freeze(Currency.purse(PARAMS, 30, true, 30));
            double early = cur.aquas(10), earlyWorth = cur.worth(30, true);
            Currency.freeze(Currency.purse(PARAMS, 30, true, 2));
            double late = cur.aquas(10), lateWorth = cur.worth(30, true);
            assertTrue(late < early * 0.25, "10 Aquas spent at Y82 cost far less than at Y54: " + late + " vs " + early);
            assertTrue(lateWorth < earlyWorth * 0.25, "a full purse is worth little at the end: " + lateWorth + " vs " + earlyWorth);

            // A shortfall keeps its full price: the Aquas a goal still waits for are raised as before.
            Currency.freeze(Currency.purse(PARAMS, -5, true, 30));
            double shortEarly = cur.aquas(3);
            Currency.freeze(Currency.purse(PARAMS, -5, true, 1));
            assertEquals(shortEarly, cur.aquas(3), 1e-12, "a debt is never faded");
            assertEquals(cur.fullAquas(3), shortEarly, 1e-12);
        } finally {
            Currency.freeze(null);
        }
    }

    /* ---------------------------------------------------------------- change 177: the rich bid cap */

    @Test
    void aRichPurseBidsMoreForAWantedCard() {
        int own = PARAMS.research.maxBidOwn, rival = PARAMS.research.maxBidRival;
        assertEquals(rival, OutOfTurn.bidCap(PARAMS, false, true, 5, 40), "a thin purse: the old cap");
        assertEquals(own, OutOfTurn.bidCap(PARAMS, true, false, 40, 40), "no Home Bernal: the old cap whatever the purse");
        assertEquals(rival, OutOfTurn.bidCap(PARAMS, false, true, PARAMS.aquas.highAfterHome, 40), "at aquas.high: the old cap");
        int rich = OutOfTurn.bidCap(PARAMS, false, true, 40, 40);
        assertTrue(rich > rival + 4, "40 free Aquas: the cap rises with the purse (" + rich + ")");
        assertTrue(rich <= PARAMS.research.maxBidRich);
        int mid = OutOfTurn.bidCap(PARAMS, false, true, 16, 40), midLate = OutOfTurn.bidCap(PARAMS, false, true, 16, 2);
        assertTrue(midLate > mid, "the same purse bids more in the last years: " + midLate + " > " + mid);
        assertTrue(OutOfTurn.bidCap(PARAMS, true, true, 13, 0) <= 13, "never above the free purse");
    }

    /* ---------------------------------------------------------------- change 178: the Black-Side sale at the Bank (I3b) */

    private static GameState rocketWithBlackSide(String node) {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        Player p = g.players.get(0);
        p.stacks.rocket = Stack.at(node);
        p.stacks.rocket.cards.add(CardInst.patent(DIPOLE, "b", Operations.newUid(g)));
        p.stacks.rocket.cards.add(CardInst.patent("CD095", "w", Operations.newUid(g))); // Ti / K Heat Pipe on its White-Side: never sold at stock
        StateOps.syncRocketDry(p);
        p.hand.clear();
        p.aquas = 2;
        return g;
    }

    @Test
    void aBlackSideAtTheBankIsProposedForSaleAtItsStockPrice() {
        GameState g = rocketWithBlackSide(GameData.get().map.leo);
        int me = 0;
        Player p = g.players.get(me);
        List<AquasLeaf.BlackSale> sales = AquasLeaf.blackSales(g, me);
        assertEquals(1, sales.size(), "only the Black-Side card: " + sales);
        AquasLeaf.BlackSale b = sales.get(0);
        assertEquals("rocket", b.key());
        assertEquals(DIPOLE, b.cardId());
        assertEquals(Operations.blackSalePrice(g, p.stacks.rocket.cards.get(b.idx())), b.price());
        assertTrue(b.price() > 3, "a stock price beats a Hand sale's 3: " + b.price());

        AquasLeaf goal = new AquasLeaf(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        List<MacroAction> props = goal.propose(g, me, planner.context());
        MacroAction sale = props.stream().filter(a -> a.label().startsWith("sell the Black-Side")).findFirst().orElse(null);
        assertNotNull(sale, "the sale is proposed: " + props);
        assertEquals(Boolean.TRUE, sale.evidence().get(GoalPlanner.EV_LOSES), "every goal weighs the lost Black-Side");

        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(sale.run(sim), sim.lastRefusal());
        Player after = sim.state().players.get(me);
        assertEquals(2 + b.price(), after.aquas, "paid the stock price");
        assertTrue(after.hand.contains(DIPOLE), "the card returns to the Hand (I3b)");
    }

    @Test
    void aBlackSideAwayFromTheBankIsNotForSale() {
        GameState g = rocketWithBlackSide("33");
        assertTrue(AquasLeaf.blackSales(g, 0).isEmpty(), "the Rocket is not at the Bank");
    }
}
