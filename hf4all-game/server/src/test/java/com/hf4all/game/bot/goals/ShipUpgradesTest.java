package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The ship-upgrades session's switches (SU-01..SU-05, all off by default): what each changes, and that off they change nothing. */
class ShipUpgradesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static <T extends com.hf4all.game.bot.Goal> T begin(BotParams params, T goal) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goal));
        return goal;
    }

    private static void factory(GameState g, int me, String site) {
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
    }

    /** SU-05: no Freighter with fewer than freighter.minYearsLeft years left; 0 (the default) keeps the goal as it was. */
    @Test
    void noFreighterLateWithTheGate() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        factory(g, me, GameData.get().map.sites().stream().filter(n -> n.size > 2).findFirst().orElseThrow().id);
        g.year = g.config.cycles * 12 - 14;
        BotParams off = BotParams.defaults(), on = BotParams.defaults();
        on.freighter.minYearsLeft = 20;
        assertTrue(begin(off, new FreighterGoal(off)).active(g, me), "off: active as before");
        assertFalse(begin(on, new FreighterGoal(on)).active(g, me), "14 years left < 20: no Freighter");
        g.year = g.config.cycles * 12 - 30;
        assertTrue(begin(on, new FreighterGoal(on)).active(g, me), "30 years left");
    }

    /** SU-03: the use share is 1 while Q's whole horizon fits, falls to 0 at the end; off, the fade is the clock's. */
    @Test
    void theUseShareFollowsTheFlyingYearsLeft() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        BotParams off = BotParams.defaults(), on = BotParams.defaults();
        on.goodRocket.upFadeByUse = true;
        GoodRocketGoal a = begin(off, new CruiseEngineGoal(off)), b = begin(on, new CruiseEngineGoal(on));
        int end = g.config.cycles * 12;
        g.year = end - 30;
        assertEquals(1.0, b.useShare(g), 1e-9);
        g.year = end - 9;
        assertEquals(0.5, b.useShare(g), 1e-9, "9 of the 18 years of the horizon left");
        g.year = end;
        assertEquals(0.0, b.useShare(g), 1e-9);
        for (int y : new int[]{30, 50, 66, 75}) {
            g.year = y;
            assertEquals(a.fade(g), a.fadeFor(g, me), 1e-12, "off: the clock's fade at Y" + y);
            assertEquals(b.fade(g), b.fadeFor(g, me), 1e-12, "on, no Factory of ours (no set waits): the clock's fade at Y" + y);
        }
        g.year = end - 10;
        assertFalse(a.late(g));
        assertTrue(b.late(g), "10 years left < minYearsLeft 15: late");
    }

    /** SU-02: each Black-Side card the ship flies cuts its cruise cost by upBlackShare; 0 leaves it as it was. */
    @Test
    void aBlackSideCardCutsTheCruiseCost() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(bank);
        r.cards.add(crew);
        p.stacks.rocket = r;
        // a thruster whose Black-Side flies alone (no support named) with the Crew
        String id = null;
        for (String t : g.decks.get("thruster")) {
            CardDb.CardDef d = GameData.get().cards.def(t);
            if (d.b == null || d.b.thrust == null || d.b.req != null || d.b.thrust.f <= 0) continue;
            List<RocketKit.EngineInfo> es = RocketKit.enginesOf(g, me, List.of(CardInst.patent(t, "b", 997000)));
            if (es.stream().anyMatch(e -> e.engine().idx() == 1 && e.net() >= 1)) { id = t; break; }
        }
        assertNotNull(id, "some Black-Side thruster flies alone");
        g.decks.get("thruster").remove(id);
        r.cards.add(CardInst.patent(id, "b", 997001));
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 4, "water");
        g.year = 60; // Q's burns grow with the year: a cruise cost above the Powersat push bonus, which comes off the same part
        BotParams off = BotParams.defaults(), on = BotParams.defaults();
        on.goodRocket.upBlackShare = 0.1;
        GoodRocketGoal a = begin(off, new GoodRocketGoal(off)), b = begin(on, new GoodRocketGoal(on));
        GoodRocketGoal.Kit ka = a.bestKit(g, me, List.of()), kb = b.bestKit(g, me, List.of());
        assertEquals(id, ka.thrusterId(), "the Black-Side thruster is the ship");
        assertEquals(id, kb.thrusterId());
        assertTrue(ka.cruise() > 0, "a cruise cost to cut: " + ka.cruise());
        assertTrue(kb.cruise() < ka.cruise() - 1e-6, "one Black-Side card cuts the cruise cost: " + kb.cruise() + " < " + ka.cruise());
        assertEquals(ka.lander(), kb.lander(), 1e-12, "the landing part untouched");
        BotParams weak = BotParams.defaults();
        weak.goodRocket.upBlackShare = 0.1;
        weak.goodRocket.upBlackMinNet = 99; // SU-02b: no cut for a cruiser below that net
        GoodRocketGoal w = begin(weak, new GoodRocketGoal(weak));
        assertEquals(ka.cruise(), w.bestKit(g, me, List.of()).cruise(), 1e-12, "SU-02b: a weak cruiser keeps its cost");
    }

    /** SU-06: the bar of a set at the Factory where our Rocket stands is upHereMinVp; elsewhere, and off, upgradeMinVp. */
    @Test
    void aSetWhereTheRocketStandsHasTheLowerBar() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        String here = GameData.get().map.sites().get(0).id, there = GameData.get().map.sites().get(1).id;
        g.players.get(me).stacks.rocket = Stack.at(here);
        BotParams off = BotParams.defaults(), on = BotParams.defaults();
        on.goodRocket.upHereMinVp = 0.25;
        GoodRocketGoal a = begin(off, new GoodRocketGoal(off)), b = begin(on, new GoodRocketGoal(on));
        GoodRocketGoal.BlackSide atHere = new GoodRocketGoal.BlackSide(here, "x", "x", null, List.of(), 0), atThere = new GoodRocketGoal.BlackSide(there, "x", "x", null, List.of(), 0);
        assertEquals(off.goodRocket.upgradeMinVp, a.minWorth(g, me, atHere), 1e-12, "off: the trip's bar");
        assertEquals(0.25, b.minWorth(g, me, atHere), 1e-12);
        assertEquals(on.goodRocket.upgradeMinVp, b.minWorth(g, me, atThere), 1e-12, "a Factory elsewhere: the trip's bar");
    }
}
