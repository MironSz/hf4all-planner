package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Enterprise;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 4 - Exodus, part 6: the desperation starshot (4D3), its movement and exits, the mutiny and Project Exodus scoring (4E3, 4E4). */
class StarshipTest {

    private static final String CYCLER = "91", SIREN = "M2C181", GW = "M1W158", HEAT_PIPE = "CD093";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game() {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY", "CP"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g = StateOps.newGame(11, 4, ps, List.of("m0", "m1", "m2", "m4"), false, true);
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.firstPlayer = 0;
        g.current = 0;
        return g;
    }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** An isobank Bernal of player 0 at the Cycler, an Operational TW thruster there, augmented Colonists of players 0 and 1, and enough Isotopes. */
    private static GameState world() {
        GameState g = game();
        Player p = g.players.get(0);
        Stack b = Stack.at(CYCLER);
        b.cards.add(card(g, "M2B170", "w"));
        b.anchored = Operations.newUid(g);
        p.stacks.kalpana = b;
        Isobank.monetizeBernal(g, p, "kalpana");
        CardInst c0 = card(g, SIREN, "w");
        c0.aug = new ArrayList<>(List.of("goo:f", "jars:f"));
        b.cards.add(c0);
        Stack tw = Stack.at(CYCLER);
        tw.cards.add(card(g, GW, "p"));
        tw.cards.add(card(g, HEAT_PIPE, "w"));
        p.stacks.out1 = tw;
        Player o = g.players.get(1);
        Stack os = Stack.at(CYCLER);
        CardInst c1 = card(g, SIREN, "w");
        c1.aug = new ArrayList<>(List.of("goo:f"));
        os.cards.add(c1);
        o.stacks.out1 = os;
        p.enterprises = new ArrayList<>(List.of(new Enterprise("M4N253", "r")));
        g.isobank.vaults[0] = 4;
        g.isobank.vaults[1] = 9;
        g.isobank.vaults[2] = 3;
        return g;
    }

    private static String uidOf(Stack s) { return String.valueOf(s.cards.get(s.cards.size() - 1).uid); }

    private static void launch(GameState g) {
        Starship.launch(g);
        assertEquals("starshipPassenger", g.pending.type);
        assertEquals(0, g.pending.queue.get(0));
        Starship.resolvePassenger(g, g.pending.stacks.get(0));
        assertEquals(1, g.pending.queue.get(0));
        Starship.resolvePassenger(g, g.pending.stacks.get(0));
        assertNull(g.pending);
    }

    @Test
    void theFuelingTableAndTheLaunchRequirements() {
        GameState g = world();
        assertEquals(16, Starship.desperationMin(g));
        assertEquals(0, Starship.level(g, 15));
        assertEquals(1, Starship.level(g, 16));
        assertEquals(1, Starship.level(g, 31));
        assertEquals(2, Starship.level(g, 32));
        assertEquals(3, Starship.level(g, 49));
        assertNotNull(Starship.bestTw(g, CYCLER), "the promoted Dipole is an Operational TW thruster");
        assertTrue(Starship.requirements(g, g.players.get(0)).stream().allMatch(Starship.Req::ok), Starship.requirements(g, g.players.get(0)).toString());
        g.isobank.vaults[2] = 2;
        assertThrows(RuleError.class, () -> Starship.launch(g), "isototal 15 is below the desperation minimum 16");
        g.isobank.vaults[2] = 3;
        g.players.get(0).enterprises.clear();
        assertThrows(RuleError.class, () -> Starship.launch(g), "an Exodus contract must be completed (4D3a)");
        g.anarchy = true;
        var v = ViewModel.of(g).starship;
        assertTrue(v.canLaunch(), "Anarchy waives the Exodus contract");
        g.anarchy = false;
        g.players.get(0).enterprises.add(new Enterprise("M4N253", "r"));
        g.players.get(0).stacks.out1.cards.clear();
        assertThrows(RuleError.class, () -> Starship.launch(g), "no TW thruster at the isobank");
    }

    @Test
    void theLaunchPutsThePassengersAndTheCommanderInTheStarshipStack() {
        GameState g = world();
        launch(g);
        assertNotNull(g.starship);
        assertEquals(1, g.starship.commander, "player 1 has the most Isotopes in their isovault");
        assertEquals(0, g.starship.propulsion);
        assertEquals(List.of(0, 1), g.starship.passengers);
        Stack s = g.players.get(1).stacks.starship;
        assertNotNull(s);
        assertEquals(2, s.cards.size());
        assertEquals(CYCLER, s.node);
        assertEquals(Boolean.FALSE, g.contracts.exodusOpen, "the Exodus deck is deactivated (4D3c)");
        assertTrue(g.anarchy, "Exodus Anarchy");
        assertEquals(1, g.seniority);
        assertEquals(g.year + 9, g.starship.endYear);
        assertThrows(RuleError.class, () -> Starship.launch(g), "only one starship");
        // while it is on the map the "isobank" destinations are the starship
        assertEquals(CYCLER, g.starship.node);
        // the isobanker breaks a tie
        GameState h = world();
        h.isobank.vaults[1] = 4;
        h.isobank.vaults[2] = 8;
        launch(h);
        assertEquals(0, h.starship.commander, "tie: the isobanker is the commander");
    }

    @Test
    void noPassengerNoLaunch() {
        GameState g = world();
        Starship.launch(g);
        Starship.resolvePassenger(g, null);
        Starship.resolvePassenger(g, null);
        assertNull(g.pending);
        assertNull(g.starship);
    }

    private static void commanderTurn(GameState g) { g.current = g.starship.commander; }

    @Test
    void theStarshipFliesOnTheCommandersTurnWithNetThrustOneOrTwo() {
        GameState g = world();
        launch(g);
        assertThrows(RuleError.class, () -> Starship.start(g, false), "only the commander's Turn");
        commanderTurn(g);
        int before = g.isobank.vaults[1];
        Starship.start(g, true);
        assertEquals(before - 1, g.isobank.vaults[1], "the afterburn expends an Isotope of the commander's isovault");
        assertEquals(2, g.move.net);
        assertEquals(3, g.move.bonusPivots);
        assertEquals("starship", g.move.craft);
        assertFalse(Movement.options(g).isEmpty());
        assertTrue(Movement.options(g).stream().anyMatch(o -> o.legal), "some legal first step");
    }

    @Test
    void theStarshipNeverLandsAndExitsAtTheNeptuneAnchor() {
        GameState g = world();
        launch(g);
        commanderTurn(g);
        var exit = GameData.get().rules.exits.stream().filter(e -> e.id().equals("neptune")).findFirst().orElseThrow();
        // place the starship on a neighbour of the exit anchor with a legal step to it
        String from = null;
        for (var r : GameData.get().map.routes(exit.anchor())) {
            Stack s = g.players.get(1).stacks.starship;
            s.node = r.to;
            g.starship.node = r.to;
            Starship.start(g, false);
            boolean ok = Movement.options(g).stream().anyMatch(o -> o.to.equals(exit.anchor()) && o.legal);
            g.move = null;
            if (ok) { from = r.to; break; }
        }
        assertNotNull(from, "a neighbour of the Neptune exit anchor with a legal step");
        Starship.start(g, false);
        Movement.step(g, exit.anchor(), new Movement.StepChoices());
        assertEquals("exited", g.starship.phase);
        assertEquals("neptune", g.starship.exit);
        assertNull(g.move);
        assertFalse(g.anarchy, "Exodus Anarchy ends with the exit");
        assertEquals(Boolean.TRUE, g.contracts.exodusOpen);
    }

    @Test
    void theExitNeedsTheDesperationMinimum() {
        GameState g = world();
        launch(g);
        commanderTurn(g);
        g.isobank.vaults[2] = 0;
        var exit = GameData.get().rules.exits.stream().filter(e -> e.id().equals("oort")).findFirst().orElseThrow();
        String from = null;
        for (var r : GameData.get().map.routes(exit.anchor())) {
            g.players.get(1).stacks.starship.node = r.to;
            g.starship.node = r.to;
            Starship.start(g, false);
            boolean ok = Movement.options(g).stream().anyMatch(o -> o.to.equals(exit.anchor()) && o.legal);
            g.move = null;
            if (ok) { from = r.to; break; }
        }
        assertNotNull(from);
        Starship.start(g, false);
        Movement.step(g, exit.anchor(), new Movement.StepChoices());
        assertEquals("flying", g.starship.phase, "isototal below the minimum: no exit (4D3a)");
        assertNotNull(g.move);
    }

    @Test
    void theJupiterExitWaitsTwoTurnsAtTheSolarOberthThenEndsTheGameAtTheNextThreshold() {
        GameState g = world();
        launch(g);
        commanderTurn(g);
        var exit = GameData.get().rules.exits.stream().filter(e -> e.id().equals("jupiter")).findFirst().orElseThrow();
        String from = null;
        for (var r : GameData.get().map.routes(exit.anchor())) {
            g.players.get(1).stacks.starship.node = r.to;
            g.starship.node = r.to;
            Starship.start(g, false);
            boolean ok = Movement.options(g).stream().anyMatch(o -> o.to.equals(exit.anchor()) && o.legal);
            g.move = null;
            if (ok) { from = r.to; break; }
        }
        assertNotNull(from);
        Starship.start(g, false);
        Movement.step(g, exit.anchor(), new Movement.StepChoices());
        assertEquals("oberth", g.starship.phase);
        assertEquals(2, g.starship.oberthTurns);
        assertEquals("1486", g.players.get(1).stacks.starship.node);
        Starship.turnEnded(g, g.players.get(0));
        assertEquals(2, g.starship.oberthTurns, "only the commander's Turns count");
        Starship.turnEnded(g, g.players.get(1));
        assertEquals(1, g.starship.oberthTurns);
        Starship.turnEnded(g, g.players.get(1));
        assertEquals("exited", g.starship.phase);
        assertEquals("jupiter", g.starship.exit);
        assertTrue(g.starship.endYear <= g.year + 11, "the game ends at the next Seniority threshold");
    }

    @Test
    void aHazardRollIsSkippedWhenAPlayerPaysAnIsotopeAtTheirBank() {
        GameState g = world();
        launch(g);
        commanderTurn(g);
        Player p = g.players.get(2);
        Isobank.addBank(p, 1);
        int spec = g.isobank.speculator;
        assertFalse(Starship.hazard(g, true, 2, "test"));
        assertEquals(0, Isobank.bank(p));
        assertEquals(spec + 1, g.isobank.speculator);
        assertThrows(RuleError.class, () -> Starship.hazard(g, true, 2, "test"), "no Isotope left at the Bank");
    }

    @Test
    void aHazardDisasterDecommissionsTheStarshipAndKeepsTheAnarchy() {
        GameState g = world();
        launch(g);
        commanderTurn(g);
        rig(g, 1);
        assertTrue(Starship.hazard(g, false, null, "test"));
        assertEquals("lost", g.starship.phase);
        assertNull(g.starship.commander);
        assertNull(g.players.get(1).stacks.starship);
        assertTrue(g.anarchy);
        assertTrue(Starship.flying(g), "the Exodus Anarchy lasts to the end of the game");
        assertArrayEquals(new int[] {0, 0, 0}, Starship.score(g, 1));
    }

    @Test
    void losingThePropulsionThrusterDecommissionsTheStarship() {
        GameState g = world();
        launch(g);
        g.players.get(0).stacks.out1.cards.clear();
        StateOps.cleanupStacks(g, g.players.get(1));
        assertEquals("lost", g.starship.phase);
    }

    @Test
    void theExodusEndgameEndsTheGameWhenTheCubePassesTheSeniorityDisk() {
        GameState g = world();
        launch(g);
        g.assembly = null;
        g.year = g.starship.endYear;
        Events.endYear(g);
        assertNotNull(g.gameOver, "the cube would move beyond the Exodus disk");
        // the mutiny: the commander gets the default chit and is dishonored, the medallions go to the next passenger with the most Isotopes
        assertEquals(Boolean.TRUE, g.starship.dishonored);
        assertEquals(0, g.starship.commander);
        assertEquals(-6, Events.score(g, 1).defaultChit);
        assertEquals(4 + 4, Starship.score(g, 0)[1]);
    }

    @Test
    void cargoTransferLoadsIsotopesIntoTheGiversIsovaultAndOneAugmentedColonistPerPlayer() {
        GameState g = world();
        // player 1 stays behind; player 0 launches alone
        Starship.launch(g);
        Starship.resolvePassenger(g, g.pending.stacks.get(0));
        Starship.resolvePassenger(g, null);
        assertEquals(List.of(0), g.starship.passengers);
        // a Colocated stack of player 1 loads an Isotope FT and the augmented Colonist
        Player o = g.players.get(1);
        g.current = 1;
        o.stacks.out1.isoFts = 2;
        int before = Isobank.isototal(g);
        Starship.load(g, "out1", null, 2);
        assertEquals(before + 2, Isobank.isototal(g), "the Isotopes join the giver's isovault");
        assertEquals(11, g.isobank.vaults[1]);
        assertEquals(0, o.stacks.out1.isoFtsOr0());
        assertThrows(RuleError.class, () -> Starship.load(g, "out1", null, 1), "no Isotopes left");
        Starship.load(g, "out1", 0, 0);
        assertEquals(List.of(0, 1), g.starship.passengers);
        assertEquals(2, g.players.get(0).stacks.starship.cards.size());
        // one Colonist per player; a non-augmented Colonist or another card cannot go
        Stack more = o.stacks.out2 = Stack.at(CYCLER);
        more.cards.add(card(g, SIREN, "w"));
        assertThrows(RuleError.class, () -> Starship.load(g, "out2", 0, 0), "not augmented / one per player");
        // away from the starship nothing can be loaded
        o.stacks.out2.node = "90";
        o.stacks.out2.isoFts = 1;
        assertThrows(RuleError.class, () -> Starship.load(g, "out2", null, 1), "not Colocated");
    }

    private static void rig(GameState g, int... d6) {
        GameState t = new GameState();
        for (long r = 1; r < 50_000_000L; r++) {
            t.rng = r;
            boolean ok = true;
            for (int v : d6) if (1 + Dice.nextInt(t, 6) != v) { ok = false; break; }
            if (ok) { g.rng = r; return; }
        }
        throw new IllegalStateException("No RNG state rolls that.");
    }

    @Test
    void projectExodusScoringRanksIsovaultsAndPaysTheMedallionsAndAugmentations() {
        GameState g = world();
        launch(g);
        commanderTurn(g);
        g.isobank.vaults[0] = 4;
        g.isobank.vaults[1] = 9;
        g.isobank.vaults[2] = 3;
        g.isobank.speculator = 20; // isototal 36: the Crisis row (32+) for 3 players
        assertEquals(2, Starship.level(g, Isobank.isototal(g)));
        // not exited: only the medallions
        assertArrayEquals(new int[] {0, 4, 0}, Starship.score(g, 1));
        assertArrayEquals(new int[] {0, 4, 0}, Starship.score(g, 0));
        g.starship.phase = "exited";
        g.starship.exit = "neptune";
        // Crisis: 12 / 6 / 3 by isovault: player 1 (9), player 0 (4), player 2 (3)
        int[] s1 = Starship.score(g, 1), s0 = Starship.score(g, 0), s2 = Starship.score(g, 2);
        assertEquals(12, s1[0]);
        assertEquals(6, s0[0]);
        assertEquals(3, s2[0]);
        assertEquals(4, s1[1], "command medallion");
        assertEquals(4, s0[1], "propulsion medallion");
        assertEquals(1, s1[2], "one augmentation on the passenger Colonist");
        assertEquals(2, s0[2]);
        // ties split the places and round down
        g.isobank.vaults[0] = 9;
        assertEquals(9, Starship.score(g, 1)[0], "12 + 6 split two ways");
        assertEquals(9, Starship.score(g, 0)[0]);
        // the total shows in the player's score
        Score sc = Events.score(g, 1);
        assertEquals(Integer.valueOf(9 + 4 + 1), sc.exodus);
    }

    @Test
    void anEndgameStarshotNeedsNoLaunchOnlyTheRecklessIsototalAndATwThruster() {
        GameState g = world();
        int[] s = Starship.score(g, 0);
        assertNotNull(s, "isototal 16 reaches the Reckless row; the TW thruster is at the Bernal isobank");
        assertEquals(1, Starship.level(g, Isobank.isototal(g)));
        assertEquals(6, Starship.score(g, 1)[0]);
        assertEquals(3, Starship.score(g, 0)[0]);
        assertEquals(1, Starship.score(g, 2)[0]);
        assertEquals(4, Starship.score(g, 0)[1], "propulsion medallion");
        assertEquals(4, Starship.score(g, 1)[1], "command medallion: the most Isotopes");
        assertEquals(2, Starship.score(g, 0)[2], "any one Colonist of yours: the most augmentations");
        // below the minimum or without the thruster nothing scores
        g.isobank.vaults[2] = 2;
        assertNull(Starship.score(g, 0));
        g.isobank.vaults[2] = 3;
        g.players.get(0).stacks.out1.cards.clear();
        assertNull(Starship.score(g, 0));
    }

    private static void assertArrayEquals(int[] a, int[] b) { org.junit.jupiter.api.Assertions.assertArrayEquals(a, b); }
}
