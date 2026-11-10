package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Changes 172-174 (expansion-03, gap 4 of bot-blind-spots-01): the loop's games ended with about 1.7 Factories without a Colony per seat;
 * Homesteading (2A4: a Black-Side card from the Bank, a Colonist given up, no founder flying) was in ColonyLeaf, but no goal asked for it.
 */
class HomesteadTest {

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String SITE = "341";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GoalPlanner planner(ColoniesGoal goal) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        return planner;
    }

    /** Our anchored Home Bernal with a Colonist, a bare Factory of ours on {@link #SITE}. */
    private static GameState bareFactory() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        Site s = StateOps.site(g, SITE);
        s.claim = me;
        s.factory = true;
        Colonists.refill(g, p);
        return g;
    }

    /** Two Black-Side cards in the Bank stack (where the Crew stands). */
    private static void blackSidesAtTheBank(GameState g, int me) {
        Player p = g.players.get(me);
        Stack bank = p.stacks.get(StateOps.crewLocation(g, p).key());
        bank.cards.add(CardInst.patent("CG105", "b", Operations.newUid(g)));
        bank.cards.add(CardInst.patent("CT045", "b", Operations.newUid(g)));
    }

    @Test
    void homesteadingFoundsAColonyBeforeTheCrewsWindow() {
        GameState g = bareFactory();
        int me = g.current;
        g.year = 30;
        ColoniesGoal goal = new ColoniesGoal(PARAMS);
        GoalPlanner planner = planner(goal);
        assertFalse(ColoniesGoal.homesteadable(g, me), "no Black-Side card in the Bank yet");
        assertFalse(goal.active(g, me), "the Crew's window is far, the Crew busy");
        blackSidesAtTheBank(g, me);
        assertTrue(ColoniesGoal.homesteadable(g, me), Colonists.homesteadInfo(g, g.players.get(me)).colonists + " colonists");
        assertTrue(goal.active(g, me), "change 172: Homesteading needs no founder flying");
        assertTrue(goal.importance(g, me) > 0);
        assertTrue(goal.boosts(g, me, planner.context()).stream().noneMatch(b -> b.to().equals(TransportGoal.NAME)), "no Crew trip outside its window");
        assertEquals(new Currency(PARAMS).vp(ColoniesGoal.colonyVp(SITE) * PARAMS.colonies.stage("founded")), goal.distance(g, me), 1e-9, "a founder is ready: only the founding is left");
        List<MacroAction> ps = Proposals.of(goal, g, me, planner.context()).stream().filter(a -> a.label().startsWith("homestead")).toList();
        int colonists = Math.min(3, Colonists.homesteadInfo(g, g.players.get(me)).colonists.size());
        assertEquals(2 * colonists, ps.size(), "change 173: each card with each Colonist: " + ps);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(ps.get(0).run(sim), sim.lastRefusal());
        sim.resolvePending();
        assertTrue(sim.state().sites.get(SITE).colony, "the Colony dome");
    }

    @Test
    void theRocketBringsItsBlackSideCardsHomeInTheWindow() {
        GameState g = bareFactory();
        int me = g.current;
        Player p = g.players.get(me);
        g.year = g.config.cycles * 12 - 6;
        Stack r = Stack.at("341"); // on our Factory, the Crew at home
        r.cards.add(CardInst.patent("CT045", "b", Operations.newUid(g)));
        r.cards.add(CardInst.patent("CG105", "b", Operations.newUid(g)));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 20, "water");
        ColoniesGoal goal = new ColoniesGoal(PARAMS);
        GoalPlanner planner = planner(goal);
        assertTrue(goal.active(g, me));
        assertFalse(ColoniesGoal.homesteadable(g, me), "nothing to homestead with at home");
        boolean flies = RocketKit.shipOf(g, me, "rocket", planner.context()) != null;
        List<Boost> asks = goal.boosts(g, me, planner.context());
        boolean home = asks.stream().anyMatch(b -> b.to().equals(TransportGoal.NAME) && "ship".equals(b.params().get("cargo")) && StateOps.bankNode(p).equals(b.params().get("to")));
        assertEquals(flies, home, "change 174: the Rocket home with its Black-Side cards when it flies: " + asks);
    }
}
