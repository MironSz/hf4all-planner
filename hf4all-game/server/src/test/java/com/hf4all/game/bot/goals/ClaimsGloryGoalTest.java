package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Claims and glory: a round trip for a glory chit from the Home Bernal, the way home with a chit, the Crew home while the Bernal is boosted. */
class ClaimsGloryGoalTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private record Setup(HomeBernalGoal bernal, ClaimsGloryGoal goal, GoalPlanner planner) {}

    private static Setup setup() {
        HomeBernalGoal bernal = new HomeBernalGoal(PARAMS);
        ClaimsGloryGoal goal = new ClaimsGloryGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(bernal, new HandHygieneGoal(PARAMS), goal));
        return new Setup(bernal, goal, planner);
    }

    private static void run(GameState g, Cmd c) { Rpc.call(g, c.cmd(), c.args()); }

    /** Bernal and a generator that makes it fly into the Hand, with 40 Aquas: stage 3 of the Home Bernal goal. */
    static BernalKit.Bundle bundleInHand(GameState g, int me) {
        Player p = g.players.get(me);
        p.aquas = 40;
        String bernal = g.decks.get("bernal").remove(0);
        p.hand.add(bernal);
        for (String id : new ArrayList<>(g.decks.get("generator"))) {
            if (!BernalKit.goodGenerator(g, p, id)) continue;
            p.hand.add(id);
            if (BernalKit.bestBundle(g, me) != null) { g.decks.get("generator").remove(id); break; }
            p.hand.remove(id);
        }
        BernalKit.Bundle b = BernalKit.bestBundle(g, me);
        assertNotNull(b, "a flyable Bernal bundle");
        return b;
    }

    /** The Home Bernal anchored at 91, 30 Aquas at the Bank. */
    static void anchorHome(GameState g, int me) {
        Player p = g.players.get(me);
        BernalKit.Bundle b = bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        run(g, Cmd.of("ops.boost", items, fig));
        p.stacks.get(fig).node = "91";
        g.turn = Turn.fresh();
        run(g, Cmd.of("ops.anchor", fig, Map.of(), false, false));
        assertTrue(BernalStack.hasHome(p));
        p.aquas = 30;
        g.turn = Turn.fresh();
        g.pending = null; // an exomigration choice the anchoring may open (2A5f)
    }

    @Test
    void fromTheHomeBernalAGloryChitOnLunaIsWithinReach() {
        Setup s = setup();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        anchorHome(g, me);
        assertTrue(s.goal().active(g, me));
        List<ClaimsGloryGoal.Target> luna = new ArrayList<>();
        for (var n : com.hf4all.game.data.GameData.get().map.sites()) if (Operations.isLuna(n.id)) luna.addAll(s.goal().price(g, me, n.id));
        assertTrue(luna.stream().anyMatch(t -> t.kind().equals("glory") && t.distance() < Currency.UNREACHABLE),
                "a glory target on Luna: " + luna.stream().map(ClaimsGloryGoal.Target::describe).toList());
        assertEquals(me, g.current);
        List<MacroAction> ps = Proposals.of(s.goal(), g, me, s.planner().context());
        assertTrue(ps.stream().anyMatch(a -> a.label().startsWith("fly the Crew to")), "proposals: " + ps);
    }

    @Test
    void withAChitTheDistanceIsTheWayHome() {
        Setup s = setup();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        anchorHome(g, me);
        Player p = g.players.get(me);
        // The Crew in its Rocket at Earth-Luna L1 with fuel, carrying the Earth glory chit.
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        crew.glory = "earth";
        Stack r = Stack.at("116");
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 10, "water");
        ClaimsGloryGoal.Target t = s.goal().chase(g, me);
        assertNotNull(t);
        assertEquals("home", t.kind(), t.describe());
        assertTrue(t.distance() > 0 && t.distance() < Currency.UNREACHABLE, t.describe());
        assertNotNull(t.out(), "the route home");
        assertEquals(StateOps.bankNode(p).equals(t.out().end) || "90".equals(t.out().end), true, t.describe());
    }

    @Test
    void theCrewStaysHomeWhileTheBernalIsBoosted() {
        Setup s = setup();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        bundleInHand(g, me);
        assertEquals(3, s.bernal().assess(g, me).stage());
        assertFalse(s.goal().active(g, me));
    }
}
