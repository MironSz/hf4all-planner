package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Mobile;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The end of a Module 1 game (D2b, 1E1) and its full score breakdown (M2 with 1E2): Mobile Factories (the big cube included) as
 * Factory cubes for the token VP and with no stock VP off a Claim, the stock price doubled by Space Elevators (1B9d), Colony
 * bonuses, the Rocket and heroism; nothing from the Purple-Side Futures (they are not played).
 */
class Module1ScoringTest {

    private static final String ARSIA = "341";     // C, Mars: end of the Mars elevator
    private static final String PHOBOS = "260";    // C, the other end
    private static final String NEREUS = "333";    // V, size 1
    private static final String CHARON = "798";    // D, astrobiology (Colony bonus 1)
    private static final String HAUMEA = "880";    // V, a Claim without a Factory

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(int cycles, int players) {
        List<StateOps.PlayerConfig> cfg = new ArrayList<>(List.of(
                new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)));
        return StateOps.newGame(11, cycles, cfg.subList(0, players), List.of("m1"));
    }

    private static Site site(GameState g, String node, Player owner, boolean factory) {
        Site s = StateOps.site(g, node);
        s.claim = owner.idx;
        s.factory = factory;
        return s;
    }

    @Test
    void aShortModule1GamePlaysToTheEndWithTheFullBreakdown() {
        GameState g = game(1, 3);
        Player a = g.players.get(0), b = g.players.get(1), c = g.players.get(2);
        // Player A: Factories on Arsia (C), Nereus (V) and Charon (D, with a Colony), a bare Claim on Haumea, a Rocket (with its Crew, on
        // Nereus: a Site, so no flare reaches it), a promoted Freighter Stack on Haumea and a Mobile Factory next to that Claim.
        site(g, ARSIA, a, true);
        site(g, NEREUS, a, true);
        site(g, CHARON, a, true).colony = true;
        site(g, HAUMEA, a, false);
        CardInst crew = a.stacks.leo.cards.remove(0);
        Stack rocket = Stack.at(NEREUS);
        rocket.cards.add(crew);
        rocket.cards.add(CardInst.patent("CT047", "w", Operations.newUid(g)));
        a.stacks.rocket = rocket;
        StateOps.syncRocketDry(a);
        Stack fs = Stack.at(HAUMEA);
        fs.cards.add(CardInst.patent("M1F167", "p", Operations.newUid(g)));
        a.stacks.freighter = fs;
        Mobile cube = Mobile.at(MobileFactory.ENTRY + Operations.newUid(g), HAUMEA);
        a.stacks.set(cube.id, cube);
        // Player B: one Factory on Phobos (C), the other end of the Mars Space Elevator.
        site(g, PHOBOS, b, true);
        g.elevators = new ArrayList<>(List.of("mars"));
        // Heroism (3 players): 2 VP to A.
        String chit = g.heroism.keySet().iterator().next();
        Events.awardHeroism(g, chit, a.idx);

        Score live = Events.score(g, a.idx);
        int cPrice = GameDataPrice.price(g, "C");
        assertEquals(5, cPrice, "two C Factories: the exploitation track pays 5");

        // Play the twelve years of a one-cycle game: every Turn ends, the Sunspot Cube goes round once, the last Seniority Disk goes.
        int turns = 0;
        while (g.gameOver == null) {
            assertNull(g.pending, "no decision in the way (year " + g.year + ")");
            Events.endTurn(g);
            turns++;
            assertTrue(turns <= 36, "the game ends after 12 years of 3 Turns");
        }
        assertEquals(36, turns);
        assertEquals(12, g.year);
        assertNotNull(g.elevators, "both ends stayed industrialized: the elevator stands");

        Score sa = g.gameOver.scores.get(0), sb = g.gameOver.scores.get(1), sc = g.gameOver.scores.get(2);
        // A: 4 Claims, 3 Factories, 1 Colony, the Rocket and 2 Mobile Factories (the cube and the big cube) = 11 token VP.
        assertEquals(4, sa.claims);
        assertEquals(3, sa.factories);
        assertEquals(1, sa.colonies);
        assertEquals(1, sa.rocket);
        assertEquals(Integer.valueOf(2), sa.mobile);
        assertEquals(11, sa.tokens);
        // Stock: Arsia 5 doubled by the elevator, Nereus 8, Charon 8 = 26; the Mobile Factories add nothing. The doubling is 5 of it.
        assertEquals(26, sa.stock);
        assertEquals(Integer.valueOf(5), sa.elevator);
        assertEquals(1, sa.colonyBonus);
        assertEquals(0, sa.glory);
        assertEquals(2, sa.heroism);
        assertEquals(11 + 26 + 1 + 2, sa.total);
        // B: Phobos, doubled by an elevator A's Factory is the other end of.
        assertEquals(1, sb.claims);
        assertEquals(1, sb.factories);
        assertNull(sb.mobile);
        assertEquals(10, sb.stock);
        assertEquals(Integer.valueOf(5), sb.elevator);
        assertEquals(2 + 10, sb.total);
        // C owns nothing.
        assertEquals(0, sc.total);
        assertNull(sc.mobile);
        assertNull(sc.elevator);
        // The final scores are the live scores.
        assertEquals(sa.total, Events.score(g, a.idx).total);
        assertEquals(live.tokens, sa.tokens);
        assertEquals(List.of(0, 1, 2), g.gameOver.ranking);
    }

    @Test
    void theBigCubeOnAClaimIsAFactoryNotAMobileFactoryToken() {
        GameState g = game(1, 2);
        Player a = g.players.get(0);
        Site s = site(g, NEREUS, a, true);
        s.big = Boolean.TRUE;
        Stack fs = Stack.at(NEREUS);
        fs.cards.add(CardInst.patent("M1F167", "p", Operations.newUid(g)));
        a.stacks.freighter = fs;
        Score on = Events.score(g, a.idx);
        assertNull(on.mobile, "counted once, as the Claim's Factory (token and stock VP)");
        assertEquals(1, on.factories);
        assertEquals(8, on.stock);
        s.big = null;
        s.factory = false;
        s.claim = null;
        Score off = Events.score(g, a.idx);
        assertEquals(Integer.valueOf(1), off.mobile, "off a Claim: a token, no stock");
        assertEquals(0, off.stock);
        assertEquals(1, off.tokens);
        // An unpromoted Freighter's big cube scores nothing; neither does the Purple-Side's Future text.
        fs.cards.get(0).side = "b";
        assertNull(Events.score(g, a.idx).mobile);
        assertEquals(0, Events.score(g, a.idx).total);
    }

    @Test
    void aFiveCycleModule1GameEndsAfterSixtyYears() {
        GameState g = game(5, 1);
        assertEquals(5, g.seniority);
        assertEquals(5, g.config.cycles);
        for (int year = 1; year <= 60; year++) {
            assertNull(g.gameOver, "year " + year);
            assertNull(g.pending, "year " + year);
            Events.endTurn(g);
        }
        assertNotNull(g.gameOver, "the last Seniority Disk goes after 60 years (D2b, 1E1)");
        assertEquals(60, g.year);
    }

    /** Stock price of a spectral type from the rules table, independent of the engine under test. */
    private static final class GameDataPrice {
        static int price(GameState g, String spec) {
            int n = 0;
            for (var e : g.sites.entrySet()) {
                if (e.getValue().factory && spec.equals(com.hf4all.game.data.GameData.get().map.node(e.getKey()).spec)) n++;
            }
            return new int[]{10, 8, 5, 4}[Math.min(n, 3)];
        }
    }
}
