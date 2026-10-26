package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Enterprise;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 4 - Exodus, part 7: the solitaire games (4G1 flat 6 years, 4G3 the solitaire political assembly and its Laws, 4G4 the New World victory levels). */
class SolitaireTest {

    private static final String CYCLER = "91", SIREN = "M2C181", GW = "M1W158", HEAT_PIPE = "CD093";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState solo() {
        GameState g = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig(null, "CW", 0)), List.of("m0", "m1", "m2", "m4"), false, true);
        g.firstPlayer = 0;
        g.current = 0;
        return g;
    }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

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
    void theSolitaireAssemblyAddsACentristDelegateAndOnlyWithModulesZeroAndFour() {
        GameState g = solo();
        assertTrue(Politics.solo(g));
        assertEquals(1, Politics.count(g, Politics.CENTRIST, 0), "the additional delegate of your faction colour goes into centrist (4G3a)");
        assertEquals(1, Politics.count(g, Politics.factionIdeology(g.players.get(0)), 0));
        assertTrue(ViewModel.of(g).politics.solitaire());
        GameState noM4 = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig(null, "CW", 0)), List.of("m0", "m1", "m2"), false, false);
        assertFalse(Politics.solo(noM4), "the solitaire assembly belongs to Module 4");
        assertEquals(0, Politics.count(noM4, Politics.CENTRIST, 0));
        GameState two = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2", "m4"), false, false);
        assertFalse(Politics.solo(two));
    }

    @Test
    void aSolitaireContractIsAcquiredWithoutBiddingAndHasAFlatSixYears() {
        GameState g = solo();
        g.contracts.exodusOpen = true;
        Politics.fundraise(g, null, null, null);
        if (g.pending != null) Politics.resolveTally(g, g.pending.stacks.get(0)); // the centrist delegate ties with the faction Ideology
        assertEquals("fundraise", g.turn.op);
        Contracts.startAuction(g, Contracts.EXODUS);
        assertNull(g.pending, "no bidding (4G1)");
        Player p = g.players.get(0);
        assertNotNull(p.contract);
        assertEquals(g.year + 6, p.contract.deadline);
        assertTrue(p.hand.contains(p.contract.id));
    }

    @Test
    void launchContractsMakesBoostingAFreeActionWithoutNasaLaunchFees() {
        GameState g = solo();
        Player p = g.players.get(0);
        p.hand.add("CG105");
        g.assembly.law = "individuality";
        g.turn.op = "income"; // an Operation was already performed this Turn
        int before = p.aquas;
        Operations.boost(g, List.of(new Operations.BoostItem(p.hand.size() - 1, null)));
        assertEquals("income", g.turn.op, "boosting did not use the Operation");
        assertTrue(p.aquas < before, "it still costs Aquas");
        assertTrue(p.stacks.leo.cards.stream().anyMatch(c -> "CG105".equals(c.id)));
        p.hand.add("CG105");
        assertTrue(ViewModel.of(g).ops.get("boost").ok(), "the free action is offered although the Operation is used");
        // in any other Law (or a competitive game) boosting is an Operation as usual
        g.assembly.law = "freedom";
        assertThrows(RuleError.class, () -> Operations.boost(g, List.of(new Operations.BoostItem(p.hand.size() - 1, null))));
    }

    @Test
    void subsidizedResearchTakesTheTopCardAndOneBonusSupportForFreeAndASecondForTwoAquas() {
        GameState g = solo();
        Player p = g.players.get(0);
        g.assembly.law = "equality";
        String deck = null;
        search:
        for (String d : StateOps.patentDecks(g)) {
            List<String> ids = new ArrayList<>(g.decks.get(d));
            for (String id : ids) {
                g.decks.get(d).remove(id);
                g.decks.get(d).add(0, id);
                if (Operations.limitBlock(p, d) == null && Operations.researchOffer(g, d).cards.size() >= 3) { deck = d; break search; }
            }
        }
        assertNotNull(deck, "a card with two bonus supports");
        var offer = Operations.researchOffer(g, deck);
        assertEquals(0, offer.cost);
        assertEquals(1, offer.freeSupports);
        assertEquals(2, offer.extraCost);
        int aquas = p.aquas, hand = p.hand.size();
        Operations.research(g, deck);
        assertEquals(aquas, p.aquas, "free");
        assertEquals(hand + 2, p.hand.size(), "the top card and one bonus support");
        // a second one for 2 Aquas, in a fresh game
        GameState h = solo();
        Player q = h.players.get(0);
        h.assembly.law = "equality";
        String d2 = deck;
        List<String> ids = new ArrayList<>(h.decks.get(d2));
        for (String id : ids) { h.decks.get(d2).remove(id); h.decks.get(d2).add(0, id); if (Operations.researchOffer(h, d2).cards.size() >= 3) break; }
        List<String> both = new ArrayList<>();
        for (int i = 1; i < Operations.researchOffer(h, d2).cards.size(); i++) both.add(GameData.get().cards.deckOf(Operations.researchOffer(h, d2).cards.get(i)));
        int a2 = q.aquas;
        Operations.research(h, d2, both);
        assertEquals(a2 - 2, q.aquas);
        assertEquals(3, q.hand.size());
        // the Research Grants of the competitive Equality Law are not in force
        assertFalse(Operations.researchGrants(h));
    }

    @Test
    void regimeChangeChangesAnEventRollToInspirationOrCancelsAnInspirationAtTheCostOfAnAuthorityDelegate() {
        GameState g = solo();
        Player p = g.players.get(0);
        g.assembly.law = "authority";
        Politics.addDelegate(g, 0, "authority");
        g.assembly.law = "authority";
        rig(g, 4);
        Events.eventRoll(g);
        assertEquals("regimeChange", g.pending.type);
        Events.resolveRegime(g, true);
        assertEquals("Inspiration", g.lastEvent.name);
        assertEquals(0, Politics.count(g, "authority", 0), "the delegate was discarded");
        // an Inspiration roll is cancelled
        GameState h = solo();
        Politics.addDelegate(h, 0, "authority");
        h.assembly.law = "authority";
        rig(h, 1);
        Events.eventRoll(h);
        Events.resolveRegime(h, true);
        assertEquals("Inspiration cancelled", h.lastEvent.name);
        assertEquals(0, Politics.count(h, "authority", 0));
        // declining keeps the roll
        GameState k = solo();
        Politics.addDelegate(k, 0, "authority");
        k.assembly.law = "authority";
        rig(k, 3);
        Events.eventRoll(k);
        Events.resolveRegime(k, false);
        assertEquals("Glitch", k.lastEvent.name);
        assertEquals(1, Politics.count(k, "authority", 0));
        // without the Law in force there is no choice
        GameState m = solo();
        rig(m, 3);
        Events.eventRoll(m);
        assertTrue(m.pending == null || !"regimeChange".equals(m.pending.type));
    }

    @Test
    void solUnificationMakesLobbyingFreeAndReplacesTheBlueAnarchyWithInternationalAssistance() {
        GameState g = solo();
        Player p = g.players.get(0);
        g.assembly.law = "unity";
        assertEquals(0, Politics.lobbyCost(g));
        p.aquas = 0;
        String other = null;
        for (String id : Politics.ids()) if (Politics.count(g, id, 0) > 0 && !"unity".equals(id) && !Politics.CENTRIST.equals(id)) other = id;
        assertNotNull(other);
        assertNull(Politics.lobbyBlock(g, 0, other), "lobbying is free, and the UN General Assembly's ban does not apply");
        Politics.lobby(g, other);
        assertEquals(0, p.aquas);
        // season blue: Anarchy becomes International Assistance
        while (!"blue".equals(StateOps.season(g))) g.cyclePos = (g.cyclePos + 1) % 12;
        g.assembly.law = "unity";
        int base = Actions.finaoCost(g, p);
        rig(g, 5);
        Events.eventRoll(g);
        assertFalse(g.anarchy);
        assertEquals(Boolean.TRUE, g.assembly.intlAssist);
        assertEquals((base + 1) / 2, Actions.finaoCost(g, p), "FINAO costs half, rounded up");
        // the season ends: back to normal
        int last = -1;
        for (int i = 0; i < 12; i++) if ("blue".equals(GameData.get().rules.seasonAt(i)) && !"blue".equals(GameData.get().rules.seasonAt((i + 1) % 12))) last = i;
        g.cyclePos = last;
        g.turn.op = null;
        Events.endYear(g);
        assertNull(g.assembly.intlAssist);
        assertEquals(base, Actions.finaoCost(g, p));
    }

    @Test
    void paleoconservativeDirectiveIICountsOnlyChitsBroughtBackToLeo() {
        GameState g = solo();
        Player p = g.players.get(0);
        g.assembly.law = "honor";
        assertEquals(0, Politics.fundraiseIncome(g, 0));
        Player.Glory gl = new Player.Glory();
        gl.vp = 2;
        p.glories.add(gl);
        assertEquals(1, Politics.fundraiseIncome(g, 0));
        // the competitive Law also counts a chit still carried by the Crew
        p.stacks.leo.cards.get(0).glory = "earth";
        assertEquals(1, Politics.fundraiseIncome(g, 0), "a chit still on the Crew does not count in the solitaire game");
    }

    @Test
    void freeTradeActIISellsTwoCardsIncludingABlackSideCardInTheBank() {
        GameState g = solo();
        Player p = g.players.get(0);
        g.assembly.law = "freedom";
        Stack b = p.stacks.leo;
        CardInst black = card(g, "CD092", "b");
        Integer price = Operations.blackSalePrice(g, black);
        if (price == null) black = card(g, "CT047", "b");
        price = Operations.blackSalePrice(g, black);
        assertNotNull(price);
        b.cards.add(black);
        p.hand.add("CG105");
        int before = p.aquas;
        int bi = b.cards.size() - 1;
        Operations.sellTwo(g, "h:" + (p.hand.size() - 1), "b:leo:" + bi);
        assertEquals(before + 3 + price, p.aquas);
        assertEquals("freeMarket", g.turn.op);
        assertTrue(p.hand.contains(black.id), "the Black-Side card returns to the Hand");
        // two Hand cards fetch 5 together, as the Free Trade Act
        GameState h = solo();
        h.assembly.law = "freedom";
        h.players.get(0).hand.add("CG105");
        h.players.get(0).hand.add("CD092");
        int a = h.players.get(0).aquas;
        Operations.sellTwo(h, "h:0", "h:1");
        assertEquals(a + 5, h.players.get(0).aquas);
        // not in force: refused
        GameState k = solo();
        k.players.get(0).hand.add("CG105");
        k.players.get(0).hand.add("CD092");
        assertThrows(RuleError.class, () -> Operations.sellTwo(k, "h:0", "h:1"));
    }

    /** A solitaire isobank Bernal with a TW thruster, an augmented Colonist and plenty of Isotopes, launched: the starship stands next to the {@code exit} anchor. */
    private static GameState starshipNear(String exitId, int vault) {
        GameState g = solo();
        Player p = g.players.get(0);
        Stack b = Stack.at(CYCLER);
        b.cards.add(card(g, "M2B170", "w"));
        b.anchored = Operations.newUid(g);
        p.stacks.kalpana = b;
        Isobank.monetizeBernal(g, p, "kalpana");
        CardInst c = card(g, SIREN, "w");
        c.aug = new ArrayList<>(List.of("goo:f"));
        b.cards.add(c);
        Stack tw = Stack.at(CYCLER);
        tw.cards.add(card(g, GW, "p"));
        tw.cards.add(card(g, HEAT_PIPE, "w"));
        p.stacks.out1 = tw;
        p.enterprises = new ArrayList<>(List.of(new Enterprise("M4N253", "r")));
        g.isobank.vaults[0] = vault;
        Starship.launch(g);
        Starship.resolvePassenger(g, g.pending.stacks.get(0));
        assertNull(g.pending);
        var exit = GameData.get().rules.exits.stream().filter(e -> e.id().equals(exitId)).findFirst().orElseThrow();
        String from = null;
        for (var r : GameData.get().map.routes(exit.anchor())) {
            p.stacks.starship.node = r.to;
            g.starship.node = r.to;
            Starship.start(g, false);
            boolean ok = Movement.options(g).stream().anyMatch(o -> o.to.equals(exit.anchor()) && o.legal);
            g.move = null;
            if (ok) { from = r.to; break; }
        }
        assertNotNull(from);
        return g;
    }

    private static void exit(GameState g, String exitId) {
        var exit = GameData.get().rules.exits.stream().filter(e -> e.id().equals(exitId)).findFirst().orElseThrow();
        Starship.start(g, false);
        Movement.step(g, exit.anchor(), new Movement.StepChoices());
    }

    @Test
    void aSolitairePlayerWinsByExitingWithAMaxIsototalAndTheLevelIsTheCycle() {
        GameState g = starshipNear("neptune", 20); // 1 player: Max is 18+
        assertEquals(3, Starship.level(g, Isobank.isototal(g)));
        exit(g, "neptune");
        assertNotNull(g.gameOver, "the victorious exit ends the game");
        assertEquals("Polynesian", g.starship.victory);
        assertTrue(g.gameOver.result.startsWith("Victory: Polynesian"), g.gameOver.result);
        // later cycles: Columbus (6), Viking (7), none after
        GameState c = starshipNear("neptune", 20);
        c.year = 61;
        exit(c, "neptune");
        assertEquals("Columbus", c.starship.victory);
        GameState v = starshipNear("neptune", 20);
        v.year = 73;
        exit(v, "neptune");
        assertEquals("Viking", v.starship.victory);
        GameState late = starshipNear("neptune", 20);
        late.year = 85;
        exit(late, "neptune");
        assertNull(late.starship.victory);
        assertNull(late.gameOver, "no victory: the game goes on");
    }

    @Test
    void aSolitaireExitBelowMaxIsNoVictoryAndTheGameEndsWithoutOne() {
        GameState g = starshipNear("neptune", 8); // 1 player: Reckless 6+, Crisis 12+, Max 18+
        assertEquals(1, Starship.level(g, Isobank.isototal(g)));
        exit(g, "neptune");
        assertEquals("exited", g.starship.phase);
        assertNull(g.starship.victory);
        assertNull(g.gameOver);
        g.assembly = null;
        g.year = g.starship.endYear = g.year;
        Events.endYear(g);
        assertNotNull(g.gameOver);
        assertTrue(g.gameOver.result.startsWith("No victory"), g.gameOver.result);
    }
}
