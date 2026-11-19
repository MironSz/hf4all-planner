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
}
