package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OT-15 ({@code projects.commit.newTypeSlack}): the plan to a type we lack leaves out every Site of a type of ours. Joint round j2: 18 of 51
 * Factories repeated a type of the seat ("no plan to a S Site within the horizon; Mars: north pole (C) kept", j2-s91978 P0: C C C C D).
 */
class NewTypeSitesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void theSitesOfOurTypesAreLeftOutAndNoOthers() {
        GameState g = StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)),
                List.of("m0", "m1", "m2", "m4"), false, true);
        int me = g.current;
        var map = GameData.get().map;
        assertTrue(GoalBot.ownedTypes(g, me).isEmpty(), "no Factory yet");
        String c = null;
        for (var nd : map.nodes().values()) if (nd.isSite() && "C".equals(nd.spec)) { c = nd.id; break; }
        StateOps.site(g, c).claim = me;
        StateOps.site(g, c).factory = true;
        assertEquals(Set.of("C"), GoalBot.ownedTypes(g, me));
        Set<String> out = GoalBot.ownedTypeSites(g, me);
        for (var nd : map.nodes().values()) {
            if (!nd.isSite()) { assertFalse(out.contains(nd.id), "a Space is never left out: " + nd.id); continue; }
            assertEquals(nd.spec == null || "C".equals(nd.spec), out.contains(nd.id), nd.id + " (" + nd.spec + ")");
        }
        assertTrue(GoalBot.ownedTypes(g, 1 - me).isEmpty(), "a rival's Factory is not ours");
    }

    /**
     * OT-21 ({@code projects.commit.etaKeepsNewType}): j4-s13736 P1 Y37, a C Factory on Elara and the laser's Claim on Hygiea (C). OT-15 took
     * the plan to Lutetia (M); the expected-ETA choice weighed the sure plan to Hygiea against it and built the second C. With the flag that
     * sure plan is not weighed while our Factories have fewer than fewTypes types; a sure plan of the first plan's type, or of a type we lack,
     * still is.
     */
    @Test
    void aSurePlanToATypeOfOursIsNotWeighedAgainstANewType() {
        GameState g = StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)),
                List.of("m0", "m1", "m2", "m4"), false, true);
        int me = g.current;
        String elara = "1079", hygiea = "480", lutetia = "1029", hertha = "429", vesta = "365";
        var map = GameData.get().map;
        assertEquals("C", map.node(elara).spec);
        assertEquals("C", map.node(hygiea).spec);
        assertEquals("M", map.node(lutetia).spec);
        assertEquals("M", map.node(hertha).spec);
        StateOps.site(g, elara).claim = me;
        StateOps.site(g, elara).factory = true;
        StateOps.site(g, hygiea).claim = me;
        BotParams off = BotParams.defaults();
        assertFalse(GoalBot.sureDuplicate(g, me, lutetia, hygiea, off), "off: weighed as before");
        BotParams on = BotParams.defaults();
        on.projects.commit.etaKeepsNewType = true;
        assertTrue(GoalBot.sureDuplicate(g, me, lutetia, hygiea, on), "a sure C against the M we lack: not weighed");
        assertFalse(GoalBot.sureDuplicate(g, me, lutetia, hertha, on), "a sure Site of the first plan's type is weighed");
        assertFalse(GoalBot.sureDuplicate(g, me, lutetia, vesta, on), "a sure Site of another type we lack is weighed");
        assertFalse(GoalBot.sureDuplicate(g, me, hygiea, elara, on), "a first plan to a type of ours: nothing to keep");
        // OT-21b: a Size-1 Site of a type we lack (Deimos, D, p 1/6) is a gamble whose Bust falls back on the same duplicate - weighed as before
        String deimos = "261";
        assertEquals("D", map.node(deimos).spec);
        assertTrue(com.hf4all.game.bot.goals.FactoryNetworkGoal.claimChanceAt(g, me, lutetia) >= on.projects.commit.etaKeepsMinChance, "Lutetia's chance is kept");
        assertTrue(com.hf4all.game.bot.goals.FactoryNetworkGoal.claimChanceAt(g, me, deimos) < on.projects.commit.etaKeepsMinChance, "Deimos' is not");
        assertFalse(GoalBot.sureDuplicate(g, me, deimos, hygiea, on), "OT-21b: a 1-in-6 Claim is weighed against the sure duplicate");
        BotParams any = BotParams.defaults();
        any.projects.commit.etaKeepsNewType = true;
        any.projects.commit.etaKeepsMinChance = 0;
        assertTrue(GoalBot.sureDuplicate(g, me, deimos, hygiea, any), "with no minimum chance it is kept");
        for (String t : List.of("V", "S", "D")) {
            for (var nd : map.nodes().values()) if (nd.isSite() && t.equals(nd.spec) && StateOps.site(g, nd.id).claim == null) {
                StateOps.site(g, nd.id).claim = me;
                StateOps.site(g, nd.id).factory = true;
                break;
            }
        }
        assertEquals(4, GoalBot.ownedTypes(g, me).size());
        assertFalse(GoalBot.sureDuplicate(g, me, lutetia, hygiea, on), "four types (C V S D, M still lacking): the user's rule is met, weighed as before");
    }
}
