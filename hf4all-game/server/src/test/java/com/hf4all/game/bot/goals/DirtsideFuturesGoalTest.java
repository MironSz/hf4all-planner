package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

/** The Dirtside Bernal and the Futures goals. */
class DirtsideFuturesGoalTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GoalPlanner planner(com.hf4all.game.bot.Goal... goals) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goals));
        return planner;
    }

    /** A Site with water, not on Luna (Luna's Factories are never Dirtsides, 2A5a), next to a Space a Bernal may anchor in. */
    private static String factorySite() {
        GameMap map = GameData.get().map;
        for (GameMap.Node n : map.sites()) {
            if (n.water <= 0 || Operations.isLuna(n.id)) continue;
            for (String a : map.adj(n.id)) {
                GameMap.Node A = map.node(a);
                if (A != null && !A.isSite() && A.land == 0 && A.haz == null && !"radhaz".equals(A.t) && !"decorative".equals(A.t) && !BernalStack.isHomeOrbit(a)) return n.id;
            }
        }
        throw new IllegalStateException("no Site for a Dirtside");
    }

    @Test
    void aSecondBernalIsPursuedOnlyWithAFactory() {
        DirtsideBernalGoal goal = new DirtsideBernalGoal(PARAMS);
        planner(goal);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        ClaimsGloryGoalTest.anchorHome(g, me);
        assertFalse(goal.active(g, me), "no Factory of ours: pointless");
        String site = factorySite();
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
        assertTrue(goal.active(g, me));
        double d = goal.distance(g, me);
        assertTrue(d > 0 && d < Currency.UNREACHABLE, "a finite distance: " + d);
        assertTrue(goal.importance(g, me) > 0, "the Factory's hydration makes it worth it");
    }

    /** As FuturesTest: the TW thruster Future M1W160 (Purple-Side) at 217 with its supports, the Crew next to it, a Dirtside of an H Site. */
    private static GameState futureReady() {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        Player p = g.players.get(0);
        Stack s = Stack.at("217");
        s.cards.add(CardInst.patent("M1W160", "p", Operations.newUid(g)));
        for (String[] sup : List.of(new String[] {"CG111", "b"}, new String[] {"CD093", "w"}, new String[] {"CD092", "w"})) s.cards.add(CardInst.patent(sup[0], sup[1], Operations.newUid(g)));
        p.stacks.set("out1", s);
        Stack c = Stack.at("217");
        c.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out2 = c;
        GameMap map = GameData.get().map;
        String site = null;
        for (GameMap.Node n : map.nodes().values()) if (n.isSite() && "H".equals(n.spec) && n.syn == null && !Operations.isLuna(n.id)) { site = n.id; break; }
        Site f = StateOps.site(g, site);
        f.factory = true;
        f.claim = 0;
        String next = null;
        for (GameMap.Node n : map.nodes().values()) if (!n.isSite() && !BernalStack.isHomeOrbit(n.id) && map.adjacentSites(n.id).contains(site)) { next = n.id; break; }
        Stack b = Stack.at(next);
        b.cards.add(CardInst.patent("M2B170", "p", Operations.newUid(g)));
        b.anchored = Operations.newUid(g);
        p.stacks.set("kalpana", b);
        p.aquas = 20;
        return g;
    }

    @Test
    void aReadyFutureIsAttemptedWithFinao() {
        FuturesGoal goal = new FuturesGoal(PARAMS);
        GoalPlanner planner = planner(goal);
        GameState g = futureReady();
        assertTrue(goal.active(g, 0));
        assertEquals(new Currency(PARAMS).turns(1), goal.distance(g, 0), 1e-9);
        List<MacroAction> ps = Proposals.of(goal, g, 0, planner.context());
        assertTrue(ps.stream().anyMatch(a -> a.label().startsWith("attempt the ")), "proposals: " + ps);

        GameState none = HomeBernalGoalTest.game();
        none.config.futures = null;
        assertFalse(goal.active(none, none.current), "no Futures in play");
    }
}
