package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

/**
 * A heatsink fountain is no radiator for a Bernal: the flight flips it (5 Therms, 1 once used), and the Bernal, not Operational at the end of it,
 * cannot anchor. Seed 23 P1 Y12-Y20: GEO Elevator Bernal, In-core Thermionic (2 Therms), Li Heatsink Fountain, with a Dielectric X-ray Window in the Hand.
 */
class BernalFountainTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String BERNAL = "M2B178", THERMIONIC = "CG108", NERVA = "CX090", FOUNTAIN = "CD102", WINDOW = "CD100";

    private static HomeBernalGoal goal() {
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        return goal;
    }

    /** The Bernal Stack at LEO with these cards, the Hand with those. */
    private static GameState atLeo(List<String> stack, String... hand) {
        GameState g = HomeBernalGoalTest.game();
        Player p = g.players.get(g.current);
        p.hand.clear();
        p.aquas = 30;
        Stack s = Stack.at(GameData.get().map.leo);
        int uid = 990200;
        for (String id : stack) {
            for (List<String> d : g.decks.values()) d.remove(id);
            s.cards.add(CardInst.patent(id, "w", uid++));
        }
        p.stacks.kalpana = s;
        for (String id : hand) {
            for (List<String> d : g.decks.values()) d.remove(id);
            p.hand.add(id);
        }
        return g;
    }

    @Test
    void aBernalCooledByAFountainAloneWaitsForARealRadiator() {
        HomeBernalGoal goal = goal();
        GameState g = atLeo(List.of(BERNAL, THERMIONIC, NERVA, FOUNTAIN), WINDOW);
        int me = g.current;
        Stack s = g.players.get(me).stacks.kalpana;
        assertFalse(HomeBernalGoal.bernalSupported(s), "the bot reads the fountain at its 1 Therm, also on the heavy side");
        assertFalse(HomeBernalGoal.holdsAfterFlight(s), "and dead once it has cooled the flight");
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(-1, a.stage(), a.detail());
        assertEquals("radiator", a.missingDeck(), a.detail());
        assertTrue(a.detail().startsWith("boost a radiator"), a.detail());
        assertTrue(BernalKit.reserved(g, me).contains(WINDOW), "the Window is the Bernal's");
    }

    @Test
    void aSecondRadiatorLetsItFly() {
        GameState g = atLeo(List.of(BERNAL, THERMIONIC, NERVA, FOUNTAIN, WINDOW));
        Stack s = g.players.get(g.current).stacks.kalpana;
        assertTrue(HomeBernalGoal.holdsAfterFlight(s));
        assertFalse(goal().assess(g, g.current).detail().contains("radiator"), goal().assess(g, g.current).detail());
    }

    @Test
    void theFountainIsNotTheRadiatorInTheHand() {
        GameState g = atLeo(List.of(BERNAL, THERMIONIC, NERVA), FOUNTAIN, WINDOW);
        Player p = g.players.get(g.current);
        assertEquals(1, HomeBernalGoal.supportInHand(g, p, "radiator", null), "the Window, not the fountain before it");
        p.hand.remove(WINDOW);
        assertEquals(-1, HomeBernalGoal.supportInHand(g, p, "radiator", null));
    }

    @Test
    void aFountainIsAOneThermRadiatorForResearchToo() {
        assertFalse(com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.matches(FOUNTAIN, "therms>=2"));
        assertTrue(com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.matches(FOUNTAIN, "therms>=1"));
    }

    @Test
    void aBundleCooledByTheFountainAloneIsNoBundle() {
        GameState g = atLeo(List.of(), BERNAL, THERMIONIC, NERVA, FOUNTAIN);
        Player p = g.players.get(g.current);
        p.stacks.kalpana = null;
        assertEquals(null, BernalKit.bestBundle(g, g.current), "no flight on the fountain alone");
        assertEquals("radiator", BernalKit.missingDeck(p.hand, 0));
    }
}
