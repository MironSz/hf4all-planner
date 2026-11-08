package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An Aqua is worth less the fuller the free purse: the curve, the prices read from a frozen purse, the money leaf. */
class AquasCurveTest {

    private static final BotParams PARAMS = BotParams.defaults();
    private static final Currency CUR = new Currency(PARAMS);
    private static final double FULL = PARAMS.weights.aqua;

    @BeforeAll
    static void load() { GameData.load(com.hf4all.game.Main.gameRoot()); }

    @AfterEach
    void thaw() { Currency.freeze(null); }

    /** What {@code n} Aquas out of a free purse of {@code from} cost, in full Aquas. */
    private static double cost(double from, double n, boolean home) {
        Currency.freeze(Currency.purse(PARAMS, from, home));
        return CUR.aquas(n) / FULL;
    }

    @Test
    void aFullPurseHardlyFeelsALoss() {
        assertEquals(1.0, cost(40, 20, true), 1e-9, "40 -> 20 after the Home Bernal");
        assertEquals(1.0, cost(40, 20, false), 1e-9, "40 -> 20 before it");
        assertEquals(0.25, cost(20, 5, true), 1e-9, "20 -> 15");
        assertEquals(0.25, cost(20, 5, false), 1e-9, "20 -> 15");
    }

    @Test
    void thePurseThinsGradually() {
        assertEquals(0.46, cost(15, 5, true), 0.005, "15 -> 10 after");
        assertEquals(1.95, cost(15, 5, false), 0.005, "15 -> 10 before");
        assertEquals(1.6, cost(12, 5, true), 0.05, "12 -> 7 after");
        assertEquals(3.9, cost(12, 5, false), 0.05, "12 -> 7 before");
        assertEquals(3.7, cost(8, 5, true), 0.05, "8 -> 3 after");
        assertEquals(5.0, cost(8, 5, false), 1e-9, "8 -> 3 before");
    }

    @Test
    void whatIsShortOfThePurseCostsInFull() {
        assertEquals(10.0, cost(0, 10, true), 1e-9, "from an empty purse");
        assertEquals(10.0, cost(-5, 10, false), 1e-9, "in debt to the demands");
        assertEquals(10 * FULL, CUR.fullAquas(10), 1e-9, "whatever is frozen");
    }

    @Test
    void outsideATurnAnAquaCostsItsFullPrice() {
        assertNull(Currency.frozen());
        assertEquals(7 * FULL, CUR.aquas(7), 1e-9);
        assertEquals(1.0, Currency.frozenShare(7), 1e-9);
    }

    @Test
    void theShareOfAPriceKeptInTurnsFollowsThePurse() {
        Currency.freeze(Currency.purse(PARAMS, 40, true));
        assertEquals(PARAMS.aquas.floor, Currency.frozenShare(20), 1e-9);
        Currency.freeze(Currency.purse(PARAMS, 0, true));
        assertEquals(1.0, Currency.frozenShare(20), 1e-9);
        assertEquals(1.0, Currency.frozenShare(0), 1e-9, "nothing to pay");
    }

    @Test
    void theLeafFollowsTheCurveAndAlwaysCounts() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        g.players.get(me).hand.clear();
        AquasLeaf leaf = new AquasLeaf(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(leaf));
        leaf.receive(g, me, List.of());
        g.players.get(me).aquas = 40;
        assertEquals(PARAMS.aquas.priority, leaf.importance(g, me), 1e-9, "a constant importance: the curve says what a rich bot feels");
        double rich = leaf.distance(g, me);
        g.players.get(me).aquas = 39;
        assertEquals(PARAMS.aquas.floor * FULL, leaf.distance(g, me) - rich, 1e-9, "the 40th Aqua");
        g.players.get(me).aquas = 2;
        double poor = leaf.distance(g, me);
        g.players.get(me).aquas = 1;
        assertEquals(FULL, leaf.distance(g, me) - poor, 1e-9, "the 2nd Aqua");
    }

    @Test
    void anAskTakesItsAquasOutOfTheFreePurse() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        g.players.get(me).hand.clear();
        g.players.get(me).aquas = 30;
        AquasLeaf leaf = new AquasLeaf(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(leaf));
        leaf.receive(g, me, List.of(Boost.of(GoalId.of("other"), AquasLeaf.NAME, Map.of("amount", "25"), Boost.Strength.MID, "a")));
        double asked = leaf.distance(g, me);
        g.players.get(me).aquas = 29;
        double m = (leaf.distance(g, me) - asked) / FULL;
        assertTrue(m > PARAMS.aquas.floor * 10, "5 free Aquas are dear: " + m);
    }

    @Test
    void spendingOnWhatAServedGoalAskedForPaysTheAsk() {
        GameState before = HomeBernalGoalTest.game();
        int me = before.current;
        before.players.get(me).hand.clear();
        before.players.get(me).aquas = 30;
        AquasLeaf leaf = new AquasLeaf(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(leaf));
        String asker = GoalId.of("other").toString();
        leaf.receive(before, me, List.of(Boost.of(GoalId.of("other"), AquasLeaf.NAME, Map.of("amount", "26"), Boost.Strength.MID, "a")));
        double start = leaf.distance(before, me);
        GameState after = com.hf4all.game.bot.Sim.copy(before);
        after.players.get(me).aquas = 4;
        assertEquals(start, leaf.distanceAfter(before, after, me, Set.of(asker)), 1e-9, "the asked money was never free");
        assertTrue(leaf.distanceAfter(before, after, me, Set.of("somebody-else")) - start > 20 * FULL, "the same money spent on anything else is dear");
        after.players.get(me).aquas = 27;
        assertEquals(start, leaf.distanceAfter(before, after, me, Set.of(asker)), 1e-9, "a part of the ask: no gain either");
        after.players.get(me).aquas = 0;
        assertTrue(leaf.distanceAfter(before, after, me, Set.of(asker)) > start, "what goes beyond the ask comes out of the free purse");
    }

    @Test
    void aPlanThawsWhatItFroze() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        BotParams params = BotParams.defaults();
        params.planner.horizon = 1;
        AquasLeaf leaf = new AquasLeaf(params);
        GoalPlanner planner = new GoalPlanner(params, null, null, null);
        Goals.registerFactories(planner, params);
        planner.plan(g, me, List.of(leaf), null);
        assertNull(Currency.frozen());
    }
}
