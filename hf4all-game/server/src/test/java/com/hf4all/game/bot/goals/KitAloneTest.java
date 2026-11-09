package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 84: the rocket kit flies on its own cards; the factory kit it carries is Mass only. Seed 71 P0 Y59-Y69: Dumbo + D-T Gun Fusion + Marx
 * Capacitor Bank ran on the factory kit's Photon Tether Rectenna (Marx needs an electric generator), the Magnetoshell stayed in the Home Bernal,
 * and once the factory kit was left at Himalia the Rocket flew the Crew's engine.
 */
class KitAloneTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GoodRocketGoal.Owned card(String id, int uid, String deck) { return new GoodRocketGoal.Owned(CardInst.patent(id, "w", uid), -1, deck); }

    private static final GoodRocketGoal.Owned DUMBO = card("CT054", 990601, "thruster");
    private static final GoodRocketGoal.Owned MARX = card("CG117", 990602, "generator");
    private static final GoodRocketGoal.Owned DT_GUN = card("CX091", 990603, "reactor");
    private static final GoodRocketGoal.Owned MAGNETOSHELL = card("CG116", 990604, "generator");

    @Test
    void aKitWithoutItsOwnGeneratorDoesNotStandAlone() {
        GameState g = Fragment7Test.kitRocketAtHome(Fragment7Test.setup(), 4);
        int me = g.current;
        assertFalse(GoodRocketGoal.standsAlone(g, me, List.of(DUMBO, DT_GUN, MARX), 1), "Marx needs an electric generator");
        assertTrue(GoodRocketGoal.standsAlone(g, me, List.of(DUMBO, DT_GUN, MARX, MAGNETOSHELL), 1), "the Magnetoshell powers the chain");
    }
}
