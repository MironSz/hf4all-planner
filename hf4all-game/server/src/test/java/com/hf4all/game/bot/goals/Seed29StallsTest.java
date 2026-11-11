package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

/** The stalls of the seed 29 game (2026-11-06): a Bernal bundle that lost its kit stage by the sale that paid for it, a kit left on our Claim at the end. */
class Seed29StallsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String L4 = "M2B170", MAGNETOCALORIC = "CD099", RANKINE = "CG110", DD = "CX087";

    private static <T extends Goal> T goal(Class<T> type) {
        List<Goal> goals = Goals.standard(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(goals);
        for (Goal goal : goals) if (type.isInstance(goal)) { goal.begin(planner.context()); return type.cast(goal); }
        throw new AssertionError("no " + type.getSimpleName());
    }

    /** P0 Y5: the bundle alone in the Hand at the academia limit, 7 Aquas short of its boost, but the Bernal with some supports affordable. */
    @Test
    void aBundleWhosePartialBoostIsPaidDoesNotBarTheHand() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String id : List.of(L4, MAGNETOCALORIC, RANKINE, DD)) {
            for (List<String> d : g.decks.values()) d.remove(id);
            p.hand.add(id);
        }
        HomeBernalGoal hb = goal(HomeBernalGoal.class);
        p.aquas = 11;
        assertFalse(hb.stagesLeft(g, me).contains("kit"), "the partial boost opens the Hand: " + hb.stagesLeft(g, me) + " " + hb.assess(g, me).detail());
        p.aquas = 1;
        assertTrue(hb.stagesLeft(g, me).contains("kit"), "nothing paid opens it: " + hb.stagesLeft(g, me));
    }

    /**
     * P1 Y73: the kit landed on our Claim on Vesta with 11 years left; the goal stays until the Factory is built. A rival's Claim in reach
     * is no such exception (change 72); the goal then stands on the next kit's time fit (change 243).
     */
    @Test
    void aKitOnOurClaimIsFinishedWhateverTheYearsLeft() {
        GameState g = RaygunClusterTest.scenario(List.of(new String[]{"CT047", "w"}, new String[]{"CB061", "w"}), 0);
        int me = g.current;
        Player p = g.players.get(me);
        g.year = g.config.cycles * 12 - 11;
        FactoryNetworkGoal fn = goal(FactoryNetworkGoal.class);
        assertFalse(fn.active(g, me), "too late for a new Factory");
        Site vesta = new Site();
        vesta.claim = me;
        g.sites.put("365", vesta);
        p.stacks.rocket.node = "365";
        assertTrue(fn.active(g, me), "the kit stands on our Claim");
        assertTrue(fn.importance(g, me) > 0);
        p.stacks.rocket.node = StateOps.bankNode(p);
        assertFalse(fn.active(g, me));
        p.stacks.rocket.node = "369"; // seed 43 P1 Y73 (change 72): the laser's hub, Vesta in reach
        assertTrue(fn.active(g, me), "a landing away from our Claim");
        vesta.claim = 1 - me;
        assertFalse(FactoryNetworkGoal.finishing(g, me), "a rival's Claim in reach finishes nothing");
        // Change 243 (economy-02): what is left is the next kit's time fit (change 179/241) - here 3 cards to research, the boost, the flight,
        // the prospect and the industrialization: 11 Turns of the 12 left (this year's through the last), so it is still pursued; 2 years
        // later it no longer fits.
        assertTrue(fn.fits(g, me) && fn.active(g, me), "the next kit's 11 Turns fit in the 12 left: " + fn.assess(g, me).detail());
        g.year += 2;
        assertFalse(fn.active(g, me), "with 9 years left the next kit no longer fits: " + fn.assess(g, me).detail());
    }
}
