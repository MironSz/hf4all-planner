package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Enterprise;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Module 4 - Exodus end to end: a scripted game driven through the same command registry the browser uses ({@link Rpc#call}) - a contract auction and its
 * fulfillment, an implant, isobank deposits and the exchange, the desperation starshot with its exit, and the final scores - and a Module 0 + 4 game without
 * Modules 1 and 2 (contracts only). Fixtures set only what no command can: the board position, the isovault counts and the contracts' destinations
 * ({@code GameState.forcedDestinations}).
 */
class Module4IntegrationTest {

    private static final String CYCLER = "91", SIREN = "M2C181", GW = "M1W158", HEAT_PIPE = "CD093", HARD = "M4N242", EXODUS_CONTRACT = "M4N253";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static void rpc(GameState g, String name, String json) { Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    private static GameState game(String... modules) {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY", "CP"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g = StateOps.newGame(11, 4, ps, List.of(modules), false, modules.length > 2);
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.firstPlayer = 0;
        g.current = 0;
        return g;
    }

    /** Resolve the decisions a year change or the end of the game opens, with the first option each time. */
    private static void drain(GameState g) {
        for (int guard = 0; guard < 30 && g.pending != null && g.gameOver == null; guard++) {
            String t = g.pending.type;
            switch (t) {
                case "politicsLegacy" -> rpc(g, "politics.resolveLegacy", "[\"" + g.pending.stacks.get(0) + "\"]");
                case "politicsTally" -> rpc(g, "politics.resolveTally", "[\"" + g.pending.stacks.get(0) + "\"]");
                case "politicsBaton" -> rpc(g, "politics.resolveBaton", "[" + g.pending.stacks.get(0) + "]");
                default -> throw new IllegalStateException("unexpected decision " + t);
            }
        }
    }

    /** Everybody ends their Turn in turn order until it is player {@code pi}'s Turn (the next year if need be). */
    private static void passTo(GameState g, int pi) {
        for (int guard = 0; guard < 12 && !(g.current == pi && g.turn.op == null && !g.turn.moved && g.gameOver == null && fresh(g)); guard++) {
            if (g.gameOver != null) return;
            rpc(g, "events.endTurn", "[]");
            drain(g);
        }
    }

    private static boolean fresh(GameState g) { return g.turn.op == null; }

    private static int cardIdx(Player p, String key, String id) {
        for (int i = 0; i < p.stacks.get(key).cards.size(); i++) if (id.equals(p.stacks.get(key).cards.get(i).id)) return i;
        return -1;
    }

    @Test
    void aFullExodusGameFromTheContractAuctionToTheStarshotAndTheFinalScores() {
        GameState g = game("m0", "m1", "m2", "m4");
        Player p0 = g.players.get(0), p1 = g.players.get(1), p2 = g.players.get(2);

        /* ---- 1. a contract auction (4B3): fundraise, the Active Law decides the deck, the lowest bid in years wins ---- */
        rpc(g, "ops.fundraise", "[]");
        g.assembly.law = "authority"; // fixture: the Active Law
        List<String> deck = g.contracts.decks.get("authority-equality");
        deck.remove(HARD);
        deck.add(0, HARD);
        int aquas = p0.aquas;
        rpc(g, "contracts.startAuction", "[\"authority-equality\"]");
        assertEquals("contractAuction", g.pending.type);
        rpc(g, "contracts.resolveAuction", "[{\"0\":8,\"1\":6},null]"); // player 1 under-bids: 6 years
        assertNull(g.pending);
        assertEquals(HARD, p1.contract.id, "the lowest bid wins");
        assertEquals(g.year + 6, p1.contract.deadline);
        assertEquals(aquas + 1, p0.aquas, "the initiator takes the finder's fee: the fundraise income and 1 Aqua of the advance");
        // a second contract for the initiator at a flat bid
        passTo(g, 0);
        assertEquals(2, g.year);
        g.anarchy = false; // fixture: this seed's year-2 Event Roll may be an Anarchy, which forbids contract auctions (4B3b)
        rpc(g, "ops.fundraise", "[]");
        g.assembly.law = "authority";
        g.contracts.decks.get("authority-equality").remove("M4N243");
        g.contracts.decks.get("authority-equality").add(0, "M4N243");
        rpc(g, "contracts.startAuction", "[\"authority-equality\"]");
        rpc(g, "contracts.resolveAuction", "[{\"0\":9},null]");
        assertEquals("M4N243", p0.contract.id);
        int contractVpBefore = Events.score(g, 0).contracts;

        /* ---- 2. boost the contract card, fulfill it at the Bank (4B4) ---- */
        passTo(g, 0);
        p0.aquas = 30;
        int hi = p0.hand.indexOf("M4N243");
        assertTrue(hi >= 0);
        rpc(g, "ops.boost", "[[{\"handIdx\":" + hi + "}]]");
        g.forcedDestinations = Set.of("M4N243"); // fixture: the destination is reached
        int ci = cardIdx(p0, "leo", "M4N243");
        assertTrue(ci >= 0);
        int steps = Contracts.dest("M4N243", p0.contract.side).steps();
        for (int i = 0; i < steps + 1 && p0.contract != null; i++) rpc(g, "contracts.fulfill", "[\"leo\"," + cardIdx(p0, "leo", "M4N243") + "]");
        assertNull(p0.contract, "fulfilled: the timepiece is back");
        assertEquals(1, p0.enterprises.size());
        assertTrue(Events.score(g, 0).contracts > contractVpBefore);

        /* ---- 3. fixtures of the cybernetics world: a Home Bernal with Colonists at a BEO Colony, and the isobank ---- */
        Stack b = Stack.at(CYCLER);
        b.cards.add(card(g, "M2B170", "w"));
        b.anchored = Operations.newUid(g);
        p0.stacks.kalpana = b;
        Site beo = null;
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && "M".equals(n.spec) && n.syn == null && !Operations.isLuna(n.id)) { beo = StateOps.site(g, n.id); break; }
        beo.claim = 0;
        beo.factory = true;
        beo.colony = true;
        Colonists.recordBeo(g);
        for (String shape : new String[] {"goo", "jars"}) {
            for (var c : GameData.get().cards.deck("contract")) if (c.f != null && c.f.icons != null && c.f.icons.contains(shape)) { p0.enterprises.add(new Enterprise(c.id, "f")); break; }
        }
        CardInst c0 = card(g, SIREN, "w");
        b.cards.add(c0);
        Isobank.monetizeBernal(g, p0, "kalpana"); // the Home Bernal is the isobank: it is Anchored (4D2)
        assertEquals("bernal", g.isobank.kind);
        assertEquals(Boolean.TRUE, g.contracts.exodusOpen);

        /* ---- 4. an implant (4C4) ---- */
        passTo(g, 0);
        rpc(g, "ops.implant", "[\"" + CYCLER + "\",null,false,null,null,[\"" + c0.uid + ":goo:f\"]]");
        assertEquals(List.of("goo:f"), c0.aug);
        assertTrue(ViewModel.of(g).implant != null);

        /* ---- 5. isotopes: deposit them in the isovault, the Blue/Gold exchange ---- */
        Stack out = Stack.at(CYCLER);
        out.cards.add(card(g, "CD092", "w"));
        out.isoFts = 6;
        p0.stacks.out2 = out;
        p0.isoStd = "M"; // fixture: the iso-standard a GW thruster in space sets (1C-b)
        rpc(g, "isobank.deposit", "[\"out2\",5]");
        assertEquals(5 + 1, g.isobank.vaults[0], "5 deposited, plus the bead of the Pool that founded the isobank");
        Isobank.addBank(p0, 1);
        int before = p0.aquas;
        rpc(g, "isobank.exchange", "[\"sell\"]");
        assertEquals(before + Isobank.rate(g), p0.aquas, "1 Isotope sold for the exchange rate");

        /* ---- 6. the desperation starship (4D3): fixtures of a rival's Colonist, Isotopes and an Operational TW thruster ---- */
        Stack tw = Stack.at(CYCLER);
        tw.cards.add(card(g, GW, "p"));
        tw.cards.add(card(g, HEAT_PIPE, "w"));
        p0.stacks.out1 = tw;
        CardInst c1 = card(g, SIREN, "w");
        c1.aug = new ArrayList<>(List.of("goo:f"));
        Stack rival = Stack.at(CYCLER);
        rival.cards.add(c1);
        p1.stacks.out1 = rival;
        g.isobank.vaults[1] = 12;
        g.isobank.vaults[2] = 2;
        p0.enterprises.add(new Enterprise(EXODUS_CONTRACT, "r")); // fixture: an Exodus contract completed
        assertTrue(Isobank.isototal(g) >= Starship.desperationMin(g));
        passTo(g, 0);
        assertTrue(ViewModel.of(g).starship.canLaunch(), String.valueOf(ViewModel.of(g).starship.reqs()));
        rpc(g, "starship.launch", "[]");
        assertEquals("starshipPassenger", g.pending.type);
        rpc(g, "starship.resolvePassenger", "[\"" + g.pending.stacks.get(0) + "\"]");
        rpc(g, "starship.resolvePassenger", "[\"" + g.pending.stacks.get(0) + "\"]");
        assertEquals(1, g.starship.commander, "player 1 has the most Isotopes in their isovault");
        assertTrue(g.anarchy, "Exodus Anarchy");
        // the commander flies on their Turn and takes the Neptune exit
        passTo(g, 1);
        var exit = GameData.get().rules.exits.stream().filter(e -> e.id().equals("neptune")).findFirst().orElseThrow();
        String from = null;
        for (var r : GameData.get().map.routes(exit.anchor())) {
            p1.stacks.starship.node = r.to;
            g.starship.node = r.to;
            rpc(g, "movement.startStarship", "[false]");
            boolean ok = Movement.options(g).stream().anyMatch(o -> o.to.equals(exit.anchor()) && o.legal);
            g.move = null;
            if (ok) { from = r.to; break; }
        }
        assertNotNull(from);
        rpc(g, "movement.startStarship", "[false]");
        rpc(g, "movement.step", "[\"" + exit.anchor() + "\",{}]");
        assertEquals("exited", g.starship.phase);
        assertFalse(g.anarchy);

        /* ---- 7. the end: the Sunspot Cube passes the Exodus Seniority Disk; the final scores ---- */
        g.year = g.starship.endYear;
        g.assembly.yearEnd = null;
        g.current = 2;
        g.turn = com.hf4all.game.model.Turn.fresh();
        rpc(g, "events.endTurn", "[]");
        drain(g);
        assertNotNull(g.gameOver, "the game is over");
        Score s0 = g.gameOver.scores.get(0), s1 = g.gameOver.scores.get(1);
        assertNotNull(s1.exodus, "a starshot exited: Project Exodus scores");
        assertEquals(s1.exodusRank + s1.exodusMedals + s1.exodusAug, s1.exodus);
        assertTrue(s1.exodusMedals >= 4, "the commander's medallion");
        assertTrue(s0.exodusMedals >= 4, "the propulsion medallion: player 0's TW thruster");
        assertEquals(1, s1.exodusAug, "one augmentation on the passenger Colonist");
        assertEquals(1, s0.exodusAug);
        assertTrue(s0.contracts >= 4, "fulfilled contract + the isobanker medallion");
        assertNull(g.gameOver.result, "no solitaire verdict in a competitive game");
        int sum = 0;
        for (Score s : g.gameOver.scores) sum += s.total;
        assertTrue(sum > 0);
    }

    @Test
    void aModuleZeroAndFourGameWithoutModulesOneAndTwoPlaysContractsToTheEnd() {
        GameState g = game("m0", "m4");
        assertNotNull(g.contracts);
        assertNull(g.isobank, "isotope monetization needs Modules 1 and 2");
        Player p0 = g.players.get(0);
        // fundraise, the contract auction, boost, fulfillment - all as commands
        rpc(g, "ops.fundraise", "[]");
        g.assembly.law = "authority";
        g.contracts.decks.get("authority-equality").remove(HARD);
        g.contracts.decks.get("authority-equality").add(0, HARD);
        rpc(g, "contracts.startAuction", "[\"authority-equality\"]");
        rpc(g, "contracts.resolveAuction", "[{\"0\":7},null]");
        assertEquals(HARD, p0.contract.id);
        assertEquals(g.year + 7, p0.contract.deadline);
        passTo(g, 0);
        p0.aquas = 20;
        rpc(g, "ops.boost", "[[{\"handIdx\":" + p0.hand.indexOf(HARD) + "}]]");
        g.forcedDestinations = Set.of(HARD);
        rpc(g, "contracts.fulfill", "[\"leo\"," + cardIdx(p0, "leo", HARD) + "]");
        assertNull(p0.contract);
        assertEquals(3, Events.score(g, 0).contracts);
        assertNull(ViewModel.of(g).starship, "no starship without the isobank");
        // the last year: the final Seniority Disk goes, the legacy and the final vote follow
        g.seniority = 1;
        g.cyclePos = 11;
        g.current = 2;
        g.turn = com.hf4all.game.model.Turn.fresh();
        rpc(g, "events.endTurn", "[]");
        drain(g);
        assertNotNull(g.gameOver);
        Score s = g.gameOver.scores.get(0);
        assertEquals(3, s.contracts);
        assertNull(s.exodus, "no Project Exodus without the isobank");
        assertEquals(3, g.gameOver.scores.size());
    }
}
