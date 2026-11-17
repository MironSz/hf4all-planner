package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Enterprise;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * gw-to-tw (2026-11-17), rounds m1 and m2 of the merged master (24 seats: 11 Operational GW, no TW): the isotopes as the trip's fuel (GT-02),
 * Module 4's bar on the TW read by the GW model, the tw project and the contract's value (GT-01), the factory kit that leaves the working
 * GW its supports (GT-03).
 */
class GwToTwTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final String GW = "M1W156"; // Salt-water Zubrin: Black-Side S, 5 Therms; dome M (its TW Zubrin-GDM needs a pulsed generator)
    private static final String FOUNTAIN = "CD102"; // Black-Side Thermochemical Heatsink Fountain, 6 Therms

    private static GameState game(boolean m4) {
        List<StateOps.PlayerConfig> ps = List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0));
        GameState g = m4 ? StateOps.newGame(7, 7, ps, List.of("m0", "m1", "m2", "m4"), false, true, null, false, true, true)
                : StateOps.newGame(7, 7, ps, List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        g.year = 40;
        for (String id : List.of(GW, FOUNTAIN)) for (List<String> d : g.decks.values()) d.remove(id);
        return g;
    }

    private static String siteOf(String spec) {
        for (GameMap.Node n : GameData.get().map.sites()) if (spec.equals(n.spec) && n.syn == null && n.size < 6 && !n.atmo) return n.id;
        throw new IllegalStateException(spec);
    }

    private static Site factory(GameState g, String node) {
        Site s = StateOps.site(g, node);
        s.factory = true;
        s.claim = 0;
        return s;
    }

    /** The Rocket with the Crew, the GW on its Black-Side and its radiator (Operational), standing on {@code node}; iso-standard S. */
    private static void gwRocketAt(GameState g, String node) {
        Player p = g.players.get(0);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        StateOps.syncFuelDry(p, loc.key());
        p.stacks.rocket = Stack.at(node);
        p.stacks.rocket.cards.add(crew);
        p.stacks.rocket.cards.add(CardInst.patent(GW, "b", Operations.newUid(g)));
        p.stacks.rocket.cards.add(CardInst.patent(FOUNTAIN, "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        p.isoStd = "S";
        assertTrue(GwRocketGoal.operational(g, 0), "6 Therms aboard");
    }

    private static GoalContext ctx(BotParams params, Goal... goals) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        List<Goal> all = new ArrayList<>(List.of(new HomeBernalGoal(params)));
        all.addAll(List.of(goals));
        planner.begin(all);
        return planner.context();
    }

    /* ---------------------------------------------------------------- GT-02: the isotopes are the trip's fuel */

    @Test
    void awayFromTheIsoFactoryTheGwProjectIsDoneWithIsotopesAboard() {
        GameState g = game(false);
        String s = siteOf("S");
        factory(g, s);
        gwRocketAt(g, s);
        Player p = g.players.get(0);
        Stack r = p.stacks.rocket;
        r.setIsoFts(2);
        assertFalse(ProjectDefs.gwDone(g, 0), "2 of 3 isotope FTs: not done, as before");
        assertFalse(ProjectDefs.gwDone(g, 0, true), "on the iso Factory the target's FTs are still refuelled");
        r.node = StateOps.bankNode(p);
        assertFalse(ProjectDefs.gwDone(g, 0), "the old reading: the flight home reopened the project (m1-s73047 P0, 14 refuels)");
        assertTrue(ProjectDefs.gwDone(g, 0, true), "away from the iso Factory with isotopes aboard: done");
        r.setIsoFts(0);
        assertFalse(ProjectDefs.gwDone(g, 0, true), "burnt out: the refuel is due again");
        r.setIsoFts(3);
        assertTrue(ProjectDefs.gwDone(g, 0) && ProjectDefs.gwDone(g, 0, true), "the target's FTs aboard: done either way");
    }

    @Test
    void flyingOnItsIsotopesTheGoalAsksNoTripBackForMore() {
        BotParams on = BotParams.defaults();
        on.projects.gw.tripFuel = true;
        BotParams off = BotParams.defaults();
        GameState g = game(false);
        String s = siteOf("S");
        factory(g, s);
        gwRocketAt(g, s);
        Player p = g.players.get(0);
        p.stacks.rocket.setIsoFts(2);
        p.stacks.rocket.node = StateOps.bankNode(p);
        GwRocketGoal a = new GwRocketGoal(off), b = new GwRocketGoal(on);
        GoalContext ca = ctx(off, a), cb = ctx(on, b);
        assertTrue(a.distance(g, 0) > b.distance(g, 0) + 1e-9, "the isotope FT short of 3 costs only the old reading: " + a.distance(g, 0) + " vs " + b.distance(g, 0));
        assertEquals(0, b.distance(g, 0), 1e-9, "Operational, flying on isotopes: nothing left");
        assertTrue(b.boosts(g, 0, cb).stream().noneMatch(x -> com.hf4all.game.bot.goals.leaf.FlightLeaf.NAME.equals(x.to()) || com.hf4all.game.bot.goals.leaf.RefuelLeaf.NAME.equals(x.to())),
                "no flight back for isotopes: " + b.boosts(g, 0, cb));
        p.stacks.rocket.node = s; // on the iso Factory the refuel is asked as before
        assertTrue(b.boosts(g, 0, cb).stream().anyMatch(x -> com.hf4all.game.bot.goals.leaf.RefuelLeaf.NAME.equals(x.to())), "the top-up where it stands: " + b.boosts(g, 0, cb));
        assertNotNull(ca);
    }
}
