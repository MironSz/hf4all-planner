package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Seed 7 (fragment 11 analysis), Y12: the last player of the year anchored an L1 Climate Control Bernal at L1 and became the 1st
 * Player (2B4c); the Turn passed back to the other two, who played a second Turn that year. D: "Starting with the 1st Player and
 * going clockwise, each player takes one Turn" - the new 1st Player leads from the next year on.
 */
class TurnOrderTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final String CLIMATE = "M2B172", L1 = "80";

    @Test
    void aFirstPlayerChangeDuringTheYearGivesNoSecondTurn() {
        GameState g = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0),
                new StateOps.PlayerConfig("C", "CP", 0)), List.of("m2"));
        int n = g.players.size();
        int first = g.firstPlayer;
        int last = (first + n - 1) % n;
        g.current = last; // the year's last Turn
        Player p = g.players.get(last);
        // An Anchored L1 Climate Control Bernal of the last player at L1.
        Stack s = Stack.at(L1);
        s.cards.add(CardInst.patent(CLIMATE, "w", Operations.newUid(g)));
        s.anchored = Operations.newUid(g);
        p.stacks.kalpana = s;
        BernalAbilities.sync(g);
        assertEquals(last, g.firstPlayer, "always the 1st Player (2B4c)");
        assertNull(StateOps.nextPlayer(g), "the year ends: nobody plays twice in it");

        int year = g.year;
        Events.endTurn(g);
        assertEquals(year + 1, g.year, "the next year began");
        assertEquals(last, g.current, "the new 1st Player opens it");
        assertNull(g.yearFirst);
        assertEquals(Integer.valueOf(first), StateOps.nextPlayer(g), "then clockwise");
    }
}
