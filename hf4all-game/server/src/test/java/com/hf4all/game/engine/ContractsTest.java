package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 4 - Exodus, part 1: contract decks, the contract auction, contracts in play, fulfillment, late fees, default, repayment and scoring. */
class ContractsTest {

    private static final String HARD = "M4N242";      // authority-equality, blue: Hardened Base - unmanned, mass 2, advance 9, late fee 3, VP 3, one destination
    private static final String FUGITIVE = "M4N250";  // individuality-freedom, blue: Fugitive - manned, mass 1, advance 7, late fee 3, VP 1
    private static final String MAGNETO = "M4N252";   // honor-unity, blue: Green Magnetosphere - unmanned, mass 4, advance 14, late fee 5, VP 3, two destination steps
    private static final String LARGEST = "M4N247";   // honor-unity, blue: Largest Object - unmanned, mass 3, advance 16, late fee 6, VP 3, "Comet Holmes"

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** A Module 0 + Module 4 game of three players (White, Yellow, Purple) with no delegates in the assembly, so no tally ever interferes. */
    private static GameState game() { return game(11, "m0", "m4"); }

    private static GameState game(long seed, String... modules) {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY", "CP"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g = StateOps.newGame(seed, 4, ps, List.of(modules));
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.firstPlayer = 0;   // player 0 is the 1st Player and acts first
        g.current = 0;
        return g;
    }

    private static void rpc(GameState g, String name, String json) { Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    /** Put the card on top of its deck. */
    private static void top(GameState g, String id) {
        List<String> d = g.contracts.decks.get(Contracts.deckOf(id));
        d.remove(id);
        d.add(0, id);
    }

    /** Player 0 fundraises (the auction step opens) and the Active Law is {@code law}. */
    private static void fundraise(GameState g, String law) {
        Politics.fundraise(g, null, null, null);
        g.assembly.law = law;
    }

    private static Map<Integer, Double> bids(Object... kv) {
        Map<Integer, Double> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((Integer) kv[i], ((Number) kv[i + 1]).doubleValue());
        return m;
    }

    /** Player 0 wins {@code id} by bidding {@code years} (nobody else bids), law as needed. */
    private static void win(GameState g, String id, String law, int years) {
        top(g, id);
        fundraise(g, law);
        Contracts.startAuction(g, Contracts.deckOf(id));
        Contracts.resolveAuction(g, bids(0, years), null);
    }

    private static void endYear(GameState g) {
        int y = g.year;
        for (int guard = 0; guard < 12 && g.year == y; guard++) {
            if (g.pending != null) throw new IllegalStateException("pending " + g.pending.type);
            Events.endTurn(g);
        }
        assertEquals(y + 1, g.year);
    }

    /* ---------------------------------------------------------------------------------------------- setup */

    @Test
    void setupBuildsThreeShuffledDecksAndALockedExodusDeck() {
        GameState g = game();
        assertNotNull(g.contracts);
        for (String pair : Contracts.PAIRS) {
            assertEquals(12, g.contracts.decks.get(pair).size(), pair);
            for (String id : g.contracts.decks.get(pair)) assertEquals(pair, GameData.get().cards.def(id).pair);
        }
        assertEquals(6, g.contracts.decks.get(Contracts.EXODUS).size());
        assertEquals(6, g.contracts.exodusSides.size());
        assertNull(g.contracts.exodusOpen);
        assertNull(g.contracts.gold);
        assertNull(g.contracts.defaultHolder);
        for (Player p : g.players) { assertNull(p.contract); assertNull(p.enterprises); }
        assertEquals(6, g.players.get(0).aquas);
    }

    @Test
    void module4NeedsModule0AndItsOwnGameLength() {
        List<StateOps.PlayerConfig> ps = List.of(new StateOps.PlayerConfig(null, "CW", 0), new StateOps.PlayerConfig(null, "CY", 0));
        assertThrows(RuleError.class, () -> StateOps.newGame(1, 4, ps, List.of("m4")));
        assertThrows(RuleError.class, () -> StateOps.newGame(1, 2, ps, List.of("m0", "m4")));
        assertThrows(RuleError.class, () -> StateOps.newGame(1, 6, ps, List.of("m0", "m4")));
        assertEquals(5, StateOps.newGame(1, 5, ps, List.of("m0", "m4")).config.cycles);
        GameState fut = StateOps.newGame(1, 6, ps, List.of("m0", "m1", "m2", "m4"), false, true);
        assertEquals(6, fut.config.cycles);
        assertEquals(7, StateOps.newGame(1, 4, ps, List.of("m0", "m1", "m2", "m4"), false, true).config.cycles);
    }

    @Test
    void aGameWithoutModule4CarriesNothingNew() {
        List<StateOps.PlayerConfig> ps = List.of(new StateOps.PlayerConfig(null, "CW", 0), new StateOps.PlayerConfig(null, "CY", 0));
        GameState g = StateOps.newGame(3, 4, ps, List.of("m0"));
        assertNull(g.contracts);
        var json = Json.parse(Json.write(g)).getAsJsonObject();
        assertTrue(json.get("contracts").isJsonNull(), "no contract state in the JSON of another game");
        assertTrue(json.getAsJsonArray("players").get(0).getAsJsonObject().get("contract").isJsonNull());
        assertTrue(json.getAsJsonArray("players").get(0).getAsJsonObject().get("enterprises").isJsonNull());
        assertNull(ViewModel.of(g).contracts);
    }

    @Test
    void theExodusDeckIsLockedAndNotInspired() {
        GameState g = game();
        List<String> ex = new ArrayList<>(g.contracts.decks.get(Contracts.EXODUS));
        List<String> blue = new ArrayList<>(g.contracts.decks.get("honor-unity"));
        Contracts.inspiration(g);
        assertEquals(ex, g.contracts.decks.get(Contracts.EXODUS), "a locked Exodus deck is not inspired");
        assertEquals(blue.subList(1, 12), g.contracts.decks.get("honor-unity").subList(0, 11));
        assertEquals(blue.get(0), g.contracts.decks.get("honor-unity").get(11));
        g.contracts.exodusOpen = true;
        Contracts.inspiration(g);
        assertEquals(ex.get(1), g.contracts.decks.get(Contracts.EXODUS).get(0));
    }

    @Test
    void theFirstIsostandardFlipsTheThreeDecksToGold() {
        GameState none = game();
        Contracts.isostandardEstablished(none);
        assertNull(none.contracts.gold, "the gold-side is a Module 1 + 2 rule: no flip without both");
        GameState g = game(11, "m0", "m1", "m2", "m4");
        List<String> before = new ArrayList<>(g.contracts.decks.get("honor-unity"));
        Contracts.isostandardEstablished(g);
        assertTrue(g.contracts.gold);
        List<String> rev = new ArrayList<>(before);
        java.util.Collections.reverse(rev);
        assertEquals(rev, g.contracts.decks.get("honor-unity"), "the bottom card is on top now");
        assertEquals("r", Contracts.deckSide(g, "honor-unity", rev.get(0)));
        Contracts.isostandardEstablished(g);
        assertEquals(rev, g.contracts.decks.get("honor-unity"), "flips only once");
    }

    /* ---------------------------------------------------------------------------------------------- the auction */

    @Test
    void theAuctionIsTheLastStepOfAFundraiseAndNeedsAnActiveLawOfThePair() {
        GameState g = game();
        assertThrows(RuleError.class, () -> Contracts.startAuction(g, "honor-unity"), "no Fundraise yet");
        Politics.fundraise(g, null, null, null);
        assertThrows(RuleError.class, () -> Contracts.startAuction(g, "honor-unity"), "centrist matches no deck");
        g.assembly.law = "authority";
        assertThrows(RuleError.class, () -> Contracts.startAuction(g, "honor-unity"), "authority is not in honor-unity");
        assertThrows(RuleError.class, () -> Contracts.startAuction(g, Contracts.EXODUS), "the Exodus deck is locked");
        ViewModel.ContractsView v = ViewModel.of(g).contracts;
        assertTrue(v.step().ok());
        assertTrue(v.step().decks().stream().filter(d -> d.deck().equals("authority-equality")).findFirst().get().ok());
        assertFalse(v.step().decks().stream().filter(d -> d.deck().equals("honor-unity")).findFirst().get().ok());
        Contracts.startAuction(g, "authority-equality");
        assertEquals("contractAuction", g.pending.type);
        assertEquals(10, g.pending.amount);
    }

    @Test
    void theUnGeneralAssemblyLetsEveryIdeologyWithTwoDelegatesCount() {
        GameState g = game();
        Politics.fundraise(g, null, null, null);
        g.assembly.law = "unity";
        Politics.addDelegate(g, 1, "freedom");
        Politics.addDelegate(g, 2, "freedom");
        Politics.addDelegate(g, 1, "honor");
        assertEquals(List.of("freedom", "unity"), Contracts.auctionLaws(g), "unity itself and freedom (2 delegates)");
        assertThrows(RuleError.class, () -> Contracts.startAuction(g, "authority-equality"));
        Contracts.startAuction(g, "individuality-freedom"); // freedom has 2 delegates: its pair is available
        assertNotNull(g.pending);
    }

    @Test
    void connectionsLetsYouChooseAnyDeckWhereYouHaveADelegate() {
        GameState g = game();
        String conn = null;
        for (CardDb.CardDef c : GameData.get().cards.deck("contract")) for (String s : new String[] {"f", "r"}) if ("connections".equals(Contracts.side(c.id, s).kw)) conn = c.id + ":" + s;
        assertNotNull(conn);
        g.players.get(0).enterprises = new ArrayList<>(List.of(new com.hf4all.game.model.Enterprise(conn.split(":")[0], conn.split(":")[1])));
        Politics.addDelegate(g, 0, "equality");
        Politics.fundraise(g, null, null, null);
        g.assembly.law = Politics.CENTRIST;
        assertEquals(1, Contracts.has(g, g.players.get(0), "connections"));
        Contracts.startAuction(g, "authority-equality"); // equality is where P0 has a delegate, though the Active Law is centrist
        assertNotNull(g.pending);
    }

    @Test
    void noAuctionInAnarchyOrWithoutAFreeTimepiece() {
        GameState g = game();
        fundraise(g, "honor");
        g.anarchy = true;
        assertThrows(RuleError.class, () -> Contracts.startAuction(g, "honor-unity"));
        g.anarchy = false;
        ContractRec r = new ContractRec();
        r.id = HARD;
        r.side = "f";
        r.deadline = 5;
        g.players.get(0).contract = r;
        assertThrows(RuleError.class, () -> Contracts.startAuction(g, "honor-unity"), "the timepiece is on the Sunspot Cycle");
    }

    @Test
    void theLowestBidWinsTheTimepieceGoesThatManyYearsAheadAndTheAdvanceIsPaid() {
        GameState g = game();
        top(g, LARGEST);
        fundraise(g, "honor");
        Contracts.startAuction(g, "honor-unity");
        int w0 = g.players.get(1).aquas, i0 = g.players.get(0).aquas;
        Contracts.resolveAuction(g, bids(0, 10, 1, 7, 2, 9), null);
        Player w = g.players.get(1);
        assertEquals(1 + 7, w.contract.deadline);
        assertEquals(LARGEST, w.contract.id);
        assertEquals("f", w.contract.side);
        assertTrue(w.hand.contains(LARGEST));
        assertEquals(w0 + 16 - 1, w.aquas, "the advance, 1 less for the finder's fee");
        assertEquals(i0 + 1, g.players.get(0).aquas, "the initiator takes the finder's fee");
        assertFalse(g.contracts.decks.get("honor-unity").contains(LARGEST), "the card left the deck");
        assertNull(g.pending);
        assertTrue(g.turn.contractDone);
    }

    @Test
    void theInitiatorWinsTiesTheyAreInAndOtherwiseChoosesAndTheMarketeerAlwaysWins() {
        GameState g = game();
        top(g, LARGEST);
        fundraise(g, "honor");
        Contracts.startAuction(g, "honor-unity");
        int a0 = g.players.get(0).aquas;
        Contracts.resolveAuction(g, bids(0, 4, 1, 4, 2, 6), null);
        assertEquals(LARGEST, g.players.get(0).contract.id, "the initiator wins the tie they are in");
        assertEquals(a0 + 16, g.players.get(0).aquas, "no finder's fee when the initiator wins");

        GameState h = game();
        top(h, LARGEST);
        fundraise(h, "honor");
        Contracts.startAuction(h, "honor-unity");
        assertThrows(RuleError.class, () -> Contracts.resolveAuction(h, bids(0, 6, 1, 3, 2, 3), null), "not involved: the initiator chooses");
        assertThrows(RuleError.class, () -> Contracts.resolveAuction(h, bids(0, 6, 1, 3, 2, 3), 0), "the chosen player must be among the tied");
        Contracts.resolveAuction(h, bids(0, 6, 1, 3, 2, 3), 2);
        assertEquals(LARGEST, h.players.get(2).contract.id);

        GameState m = game();
        m.players.get(1).privilege = "marketeer";
        top(m, LARGEST);
        fundraise(m, "honor");
        Contracts.startAuction(m, "honor-unity");
        Contracts.resolveAuction(m, bids(0, 4, 1, 4), null);
        assertEquals(LARGEST, m.players.get(1).contract.id, "the Marketeer wins every tie");
    }

    @Test
    void bidsCannotExceedTheStartingBidOrCoverTheEndOfTheGame() {
        GameState g = game();
        top(g, LARGEST);
        fundraise(g, "honor");
        Contracts.startAuction(g, "honor-unity");
        assertThrows(RuleError.class, () -> Contracts.resolveAuction(g, bids(0, 10, 1, 11), null));
        assertThrows(RuleError.class, () -> Contracts.resolveAuction(g, bids(0, 10, 1, -1), null));
        Contracts.resolveAuction(g, bids(1, 0), null); // 0 years is allowed; the initiator opened at 10
        assertEquals(1, g.players.get(1).contract.deadline);

        GameState late = game();
        late.year = 45;                                  // 3 years left in a 48-year game
        top(late, LARGEST);
        fundraise(late, "honor");
        Contracts.startAuction(late, "honor-unity");
        assertEquals(3, late.pending.amount);
        assertThrows(RuleError.class, () -> Contracts.resolveAuction(late, bids(0, 4), null));
        Contracts.resolveAuction(late, bids(0, 3), null);
        assertEquals(48, late.players.get(0).contract.deadline);
    }

    @Test
    void onlyPlayersWithAFreeTimepieceMayBidAndTheDefaultChitBarsMannedContracts() {
        GameState g = game();
        ContractRec busy = new ContractRec();
        busy.id = HARD;
        busy.side = "f";
        busy.deadline = 9;
        g.players.get(1).contract = busy;
        top(g, LARGEST);
        fundraise(g, "honor");
        Contracts.startAuction(g, "honor-unity");
        assertThrows(RuleError.class, () -> Contracts.resolveAuction(g, bids(0, 10, 1, 2), null), "P1's timepiece is on the Sunspot Cycle");
        assertNotNull(ViewModel.of(g).contracts.bidBlocks().get(1));
        Contracts.resolveAuction(g, bids(0, 10, 2, 5), null);
        assertEquals(LARGEST, g.players.get(2).contract.id);

        GameState d = game();
        d.contracts.defaultHolder = 0;
        d.contracts.defaultSide = "f";
        top(d, FUGITIVE);
        fundraise(d, "individuality");
        assertThrows(RuleError.class, () -> Contracts.startAuction(d, "individuality-freedom"), "the holder of the default chit cannot initiate a manned auction");
        GameState e = game();
        e.contracts.defaultHolder = 1;
        e.contracts.defaultSide = "f";
        top(e, FUGITIVE);
        fundraise(e, "individuality");
        Contracts.startAuction(e, "individuality-freedom");
        assertThrows(RuleError.class, () -> Contracts.resolveAuction(e, bids(0, 10, 1, 4), null), "nor bid on one");
        Contracts.resolveAuction(e, bids(0, 10, 2, 4), null);
        assertEquals(FUGITIVE, e.players.get(2).contract.id);
    }

    @Test
    void proposalReviewDiscardsTheTopCardOnceAndTheAuctionIsAbandonable() {
        GameState g = game();
        List<String> deck = new ArrayList<>(g.contracts.decks.get("honor-unity"));
        fundraise(g, "honor");
        Contracts.discardTop(g, "honor-unity");
        assertEquals(deck.get(1), g.contracts.decks.get("honor-unity").get(0));
        assertEquals(deck.get(0), g.contracts.decks.get("honor-unity").get(11));
        assertThrows(RuleError.class, () -> Contracts.discardTop(g, "honor-unity"), "once");
        g.assembly.law = "authority";
        assertThrows(RuleError.class, () -> Contracts.startAuction(g, "authority-equality"), "the reviewed deck is the one to auction");
        g.assembly.law = "honor";
        Contracts.abandon(g);
        assertTrue(g.turn.contractDone);
        assertThrows(RuleError.class, () -> Contracts.startAuction(g, "honor-unity"));
    }

    @Test
    void theRpcCommandsRunTheAuctionAndTheViewShowsIt() {
        GameState g = game();
        top(g, LARGEST);
        rpc(g, "ops.fundraise", "[null, null, null]");
        g.assembly.law = "honor";
        ViewModel.ContractsView v = ViewModel.of(g).contracts;
        assertTrue(v.step().ok());
        assertEquals(LARGEST, v.step().decks().stream().filter(d -> d.deck().equals("honor-unity")).findFirst().get().top());
        rpc(g, "contracts.startAuction", "[\"honor-unity\"]");
        assertEquals(10, g.pending.amount);
        rpc(g, "contracts.resolveAuction", "[{\"0\": 10, \"1\": 5}, null]");
        assertEquals(LARGEST, ViewModel.of(g).contracts.players().get(1).contract().id());
        assertEquals("hand", ViewModel.of(g).contracts.players().get(1).contract().where());
    }

    /* ---------------------------------------------------------------------------------------------- contracts in play */

    @Test
    void aContractIsNotAPatentAndIsBoostedOnItsSideForItsMass() {
        GameState g = game();
        Player p = g.players.get(0);
        List<String> four = new ArrayList<>(g.decks.get("thruster").subList(0, 4));
        g.decks.get("thruster").removeAll(four);
        p.hand.addAll(four);                                          // four patent cards: the academia limit
        assertFalse(Operations.canBid(g, 0));
        win(g, HARD, "authority", 5);
        assertEquals(5, p.hand.size());
        assertFalse(Operations.canBid(g, 0), "still four patents");
        p.hand.remove(four.get(3));
        assertTrue(Operations.canBid(g, 0), "the contract does not count against the academia limit");
        assertNotNull(Operations.freeMarketBlock(GameData.get().cards.def(HARD)));
        assertThrows(RuleError.class, () -> Actions.discardHand(g, p.hand.indexOf(HARD)));
        // a new Turn: boost it to LEO (the Fundraise was this Turn's Operation)
        g.turn = com.hf4all.game.model.Turn.fresh();
        p.aquas = 10;
        int before = p.aquas;
        assertEquals(2, Operations.boostCost(g, List.of(new Operations.BoostItem(p.hand.indexOf(HARD), null))), "the boost costs its Mass");
        Operations.boost(g, List.of(new Operations.BoostItem(p.hand.indexOf(HARD), null)));
        assertEquals(before - 2 + (StateOps.privilegeActive(g, p, "launchFees") ? 1 : 0), p.aquas);
        assertTrue(p.contract.wasBoosted());
        CardInst inst = p.stacks.leo.cards.get(p.stacks.leo.cards.size() - 1);
        assertEquals(HARD, inst.id);
        assertEquals("f", inst.side);
        assertFalse(p.hand.contains(HARD));
        assertEquals(2, Cards.massOf(inst));
        assertEquals(6, Cards.stats(inst).radOr0());
    }

    @Test
    void contractsAreImmuneToBudgetCutsAndPadExplosions() {
        GameState g = game();
        win(g, HARD, "authority", 5);
        Player p = g.players.get(0);
        assertEquals(0, Contracts.patentHand(p));
        g.turn = com.hf4all.game.model.Turn.fresh();
        p.aquas = 10;
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)));
        assertTrue(Events.padCandidates(g, 0).stream().noneMatch(ref -> {
            String[] k = ref.split(":");
            return p.stacks.get(k[0]).cards.get(Integer.parseInt(k[1])).id.equals(HARD);
        }), "a contract in LEO is not a pad explosion candidate");
        p.hand.add(HARD); // as if it were back in the Hand
        g.pending = com.hf4all.game.model.Pending.budgetCuts(new ArrayList<>(List.of(0)));
        assertThrows(RuleError.class, () -> Events.resolveBudgetCut(g, p.hand.indexOf(HARD)));
        p.hand.remove(HARD);
    }

    @Test
    void anUnmannedContractIsDecommissionedToTheHandWithASecondChanceAMannedOneDefaults() {
        GameState g = game();
        win(g, HARD, "authority", 8);
        Player p = g.players.get(0);
        g.turn = com.hf4all.game.model.Turn.fresh();
        p.aquas = 10;
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)));
        int idx = p.stacks.leo.cards.size() - 1;
        Actions.decommission(g, 0, "leo", idx, Actions.Decom.of(true, false, "test"));
        assertTrue(p.hand.contains(HARD));
        assertFalse(p.contract.isDefault(), "a second chance to boost it");
        assertNull(g.contracts.defaultHolder);

        GameState m = game();
        win(m, FUGITIVE, "individuality", 8);
        Player q = m.players.get(0);
        m.turn = com.hf4all.game.model.Turn.fresh();
        q.aquas = 10;
        Operations.boost(m, List.of(new Operations.BoostItem(0, null)));
        CardInst c = q.stacks.leo.cards.get(q.stacks.leo.cards.size() - 1);
        assertTrue(Contracts.manned(c));
        assertTrue(Colonists.isHuman(m, c), "a manned contract is Human");
        assertTrue(StateOps.humansAt(m, GameData.get().map.leo).contains(0));
        assertThrows(RuleError.class, () -> Actions.voluntaryDecommission(m, "leo", q.stacks.leo.cards.size() - 1), "voluntary decommission of a manned contract is a Felony");
        Actions.decommission(m, 0, "leo", q.stacks.leo.cards.size() - 1, Actions.Decom.of(true, false, "test"));
        assertTrue(q.contract.isDefault(), "a manned contract that is decommissioned is a default contract");
        assertNull(m.contracts.defaultHolder, "the chit comes only when it is paid off");
        assertThrows(RuleError.class, () -> Operations.boost(m, List.of(new Operations.BoostItem(q.hand.indexOf(FUGITIVE), null))), "a default contract is never boosted again");
    }

    /* ---------------------------------------------------------------------------------------------- fulfillment */

    private static GameState boosted(String id, String law, int years) {
        GameState g = game();
        win(g, id, law, years);
        g.turn = com.hf4all.game.model.Turn.fresh();
        g.players.get(0).aquas = 20;
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)));
        g.turn = com.hf4all.game.model.Turn.fresh();
        return g;
    }

    private static int cardIdx(Player p, String key, String id) {
        for (int i = 0; i < p.stacks.get(key).cards.size(); i++) if (id.equals(p.stacks.get(key).cards.get(i).id)) return i;
        return -1;
    }

    @Test
    void fulfillmentNeedsTheDestinationAndMovesTheContractToTheEnterprises() {
        GameState g = boosted(HARD, "authority", 8);
        Player p = g.players.get(0);
        int i = cardIdx(p, "leo", HARD);
        assertThrows(RuleError.class, () -> Contracts.fulfill(g, "leo", i), "destination checking is Part 2: nothing counts as reached yet");
        assertFalse(ViewModel.of(g).contracts.fulfill().get(0).ok());
        g.forcedDestinations = Set.of(HARD);
        p.contract.paid = 0;
        Contracts.fulfill(g, "leo", i);
        assertNull(p.contract, "the timepiece is back");
        assertEquals(1, p.enterprises.size());
        assertEquals(HARD, p.enterprises.get(0).id);
        assertEquals(-1, cardIdx(p, "leo", HARD), "out of the stack");
        assertEquals(3, Events.score(g, 0).contracts);
    }

    @Test
    void aContractWithSeveralStepsAndAReturnIsAnnouncedStepByStepThenBroughtBack() {
        GameState g = boosted(MAGNETO, "honor", 9);
        Player p = g.players.get(0);
        g.forcedDestinations = Set.of(MAGNETO);
        assertEquals(2, Contracts.dest(MAGNETO, "f").steps());
        int i = cardIdx(p, "leo", MAGNETO);
        Contracts.fulfill(g, "leo", i);
        assertEquals(1, p.contract.stepsDone());
        assertNotNull(p.contract);
        Contracts.fulfill(g, "leo", cardIdx(p, "leo", MAGNETO));
        assertNull(p.contract, "no 'return' in this destination: the last step fulfills it");

        // a destination that says "& Return": reaching it is not enough, the card must be back at the Bank or LEO
        CardDb.ContractSide ret = null;
        String retId = null;
        for (CardDb.CardDef c : GameData.get().cards.deck("contract")) if (Contracts.dest(c.id, "f").ret() && Contracts.dest(c.id, "f").steps() == 1 && !c.f.human) { retId = c.id; ret = c.f; break; }
        assertNotNull(retId);
        GameState h = boosted(retId, auctionLawOf(retId), 9);
        Player q = h.players.get(0);
        h.forcedDestinations = Set.of(retId);
        // move the stack away from LEO: a Rocket at some other Space
        String away = GameData.get().map.idByName("Luna");
        com.hf4all.game.model.Stack out = com.hf4all.game.model.Stack.at(away != null ? away : "L1");
        CardInst card = q.stacks.leo.cards.remove(cardIdx(q, "leo", retId));
        out.cards.add(card);
        q.stacks.out1 = out;
        Contracts.fulfill(h, "out1", 0);
        assertTrue(q.contract.reached, "the destination is reached");
        assertThrows(RuleError.class, () -> Contracts.fulfill(h, "out1", 0), "it must return to the Bank or LEO");
        // back in LEO
        q.stacks.out1.cards.remove(0);
        q.stacks.out1 = null;
        q.stacks.leo.cards.add(card);
        Contracts.fulfill(h, "leo", cardIdx(q, "leo", retId));
        assertNull(q.contract);
    }

    private static String auctionLawOf(String id) {
        return Contracts.ideologies(Contracts.deckOf(id)).get(0);
    }

    @Test
    void aGlitchTriggerRunsBeforeTheFulfillment() {
        GameState g = boosted(HARD, "authority", 8);
        Player p = g.players.get(0);
        g.forcedDestinations = Set.of(HARD);
        p.stacks.leo.glitch = true;
        int rolls = g.rolls.size();
        Contracts.fulfill(g, "leo", cardIdx(p, "leo", HARD));
        assertTrue(g.rolls.size() > rolls, "a Glitch Roll was made");
        // the card has Rad-Hard 6: it survives or is decommissioned depending on the die; either way the game state is consistent
        assertTrue(p.contract == null || p.hand.contains(HARD) || cardIdx(p, "leo", HARD) >= 0);
    }

    /* ---------------------------------------------------------------------------------------------- late fees, default, repayment */

    @Test
    void theTimepieceFlipsWhenTheSunspotCubeLeavesItsYear() {
        GameState g = game();
        win(g, HARD, "authority", 1);       // year 2
        ContractRec r = g.players.get(0).contract;
        assertEquals(2, r.deadline);
        endYear(g);                         // the cube moves to year 2: it sits on the timepiece
        assertFalse(r.isLate());
        endYear(g);                         // now it is past
        assertTrue(r.isLate());
    }

    @Test
    void lateFeeIsPaidAtTheStartOfTheTurnAndPartialPaymentDefaults() {
        GameState g = game();
        win(g, HARD, "authority", 0);       // due this year: late next year
        Player p = g.players.get(0);
        p.aquas = 10;
        g.pending = null;
        // the contract (advance 9, boosted never): the debt is twice the advance
        assertEquals(18, Contracts.owed(p.contract));
        endYear(g);
        assertTrue(p.contract.isLate());
        assertEquals("contractLate", g.pending.type, "player 0 is the 1st Player: the late fee comes up at the start of the Turn");
        assertEquals(3, g.pending.amount);
        assertEquals(3, g.pending.max);
        assertThrows(RuleError.class, () -> Contracts.resolveLate(g, 4), "no overpayment");
        Contracts.resolveLate(g, 3);
        assertEquals(7, p.aquas);
        assertEquals(3, p.contract.paid);
        assertFalse(p.contract.isDefault());
        assertNull(g.contracts.defaultHolder);
        // next year the fee is not paid in full: default
        endYear(g);
        assertEquals(3, g.year);
        assertEquals("contractLate", g.pending.type);
        Contracts.resolveLate(g, 2);
        assertTrue(p.contract.isDefault());
        assertEquals(0, g.contracts.defaultHolder.intValue());
        assertEquals("f", g.contracts.defaultSide);
        assertEquals(5, p.contract.paid, "the Aquas stay on the default contract");
        assertTrue(p.hand.contains(HARD));
    }

    @Test
    void payingOffTheAdvanceDiscardsTheContractReturnsTheTimepieceAndClaimsTheChit() {
        GameState g = boosted(HARD, "authority", 0);   // advance 9, boosted: the debt is 9
        Player p = g.players.get(0);
        p.contract.late = true;
        p.aquas = 20;
        Contracts.evaluateLate(g, 0);
        assertEquals("contractLate", g.pending.type);
        Contracts.resolveLate(g, 3);
        assertEquals(3, p.contract.paid);
        Contracts.evaluateLate(g, 0);
        Contracts.resolveLate(g, 3);
        Contracts.evaluateLate(g, 0);
        assertEquals(3, g.pending.amount);
        Contracts.resolveLate(g, 3);                   // 9 of 9
        assertNull(p.contract, "timepiece back");
        assertEquals(0, g.contracts.defaultHolder.intValue());
        assertEquals(-1, cardIdx(p, "leo", HARD));
        assertEquals(HARD, g.contracts.decks.get("authority-equality").get(11), "discarded to the bottom of its deck");
        assertFalse(p.hand.contains(HARD));
    }

    @Test
    void aContractNeverBoostedCostsTwiceTheAdvanceToRepay() {
        GameState g = game();
        win(g, HARD, "authority", 0);
        Player p = g.players.get(0);
        p.contract.late = true;
        p.aquas = 30;
        p.contract.paid = 9;
        Contracts.evaluateLate(g, 0);
        Contracts.resolveLate(g, 3);
        assertNotNull(p.contract, "12 of 18: not paid off");
        p.contract.paid = 15;
        Contracts.evaluateLate(g, 0);
        assertEquals(3, g.pending.amount, "the last payment is the 3 that are left");
        Contracts.resolveLate(g, 3);
        assertNull(p.contract);
        assertEquals(0, g.contracts.defaultHolder.intValue());
    }

    @Test
    void aDefaultContractMayBeRepaidAtYourOwnPaceWithoutFurtherPenalty() {
        GameState g = game();
        win(g, HARD, "authority", 0);
        Player p = g.players.get(0);
        p.contract.late = true;
        p.contract.defaulted = true;
        p.aquas = 10;
        Contracts.evaluateLate(g, 0);
        assertEquals("contractLate", g.pending.type);
        Contracts.resolveLate(g, 0);
        assertNotNull(p.contract);
        assertEquals(10, p.aquas);
        assertNull(g.pending);
    }

    @Test
    void mishapInsurancePaysTheFirstLateFeeFromThePool() {
        GameState g = game();
        win(g, HARD, "authority", 0);
        Player p = g.players.get(0);
        p.aquas = 10;
        g.assembly.law = Politics.CENTRIST;
        endYear(g);
        assertTrue(p.contract.isLate());
        assertEquals(3, p.contract.paid, "the first late fee came from the Pool");
        assertNull(g.pending, "nothing to pay this Turn");
        assertEquals(10, p.aquas);
        assertNull(p.contract.insured);
    }

    @Test
    void mishapInsuranceMayBeLobbiedOutOfTurnWhenTheTimepieceFlips() {
        GameState g = game();
        win(g, HARD, "authority", 0);
        Player p = g.players.get(0);
        p.aquas = 10;
        Politics.addDelegate(g, 0, Politics.CENTRIST);
        g.assembly.law = "authority";
        int y = g.year;
        for (int guard = 0; guard < 12 && g.year == y; guard++) Events.endTurn(g);
        assertEquals("contractInsure", g.pending.type);
        assertEquals(0, g.pending.queue.get(0).intValue());
        Contracts.resolveInsurance(g, true);
        assertEquals(9, p.aquas, "1 Aqua to lobby");
        assertEquals(0, Politics.count(g, Politics.CENTRIST, 0));
        assertTrue(Boolean.TRUE.equals(p.contract.insured) || p.contract.paid == 3);
        Politics.promote(g);
        assertNull(g.pending, "the first late fee was paid from the Pool when the Turn started");
        assertEquals(3, p.contract.paid);
    }

    @Test
    void lateFulfillmentDiscardsTheLateFeeAquasAndFreesTheTimepiece() {
        GameState g = boosted(HARD, "authority", 0);
        Player p = g.players.get(0);
        p.contract.late = true;
        p.contract.paid = 6;
        g.forcedDestinations = Set.of(HARD);
        Contracts.fulfill(g, "leo", cardIdx(p, "leo", HARD));
        assertNull(p.contract);
        assertNull(g.contracts.defaultHolder, "late but fulfilled: no default chit");
        assertEquals(1, p.enterprises.size());
    }

    @Test
    void theDefaultChitMovesFromPlayerToPlayer() {
        GameState g = game();
        g.contracts.defaultHolder = 2;
        g.contracts.defaultSide = "r";
        win(g, HARD, "authority", 0);
        Player p = g.players.get(0);
        p.contract.late = true;
        p.contract.paid = 15;
        p.aquas = 5;
        Contracts.evaluateLate(g, 0);
        Contracts.resolveLate(g, 3);
        assertEquals(0, g.contracts.defaultHolder.intValue());
        assertEquals("f", g.contracts.defaultSide, "claimed on the colour of the contract");
    }

    /* ---------------------------------------------------------------------------------------------- negotiation and scoring */

    @Test
    void aContractChangesHandsWithItsTimepieceAndLateFeeAquas() {
        GameState g = game();
        win(g, HARD, "authority", 6);
        Player a = g.players.get(0), b = g.players.get(1);
        a.contract.paid = 4;
        g.turn = com.hf4all.game.model.Turn.fresh();
        Negotiation.giveHandCards(g, 0, 1, List.of(a.hand.indexOf(HARD)));
        assertNull(a.contract);
        assertEquals(HARD, b.contract.id);
        assertEquals(4, b.contract.paid);
        assertEquals(7, b.contract.deadline);
        assertTrue(b.hand.contains(HARD));
        // a receiver whose timepiece is out cannot take another contract
        ContractRec busy = new ContractRec();
        busy.id = LARGEST;
        busy.side = "f";
        busy.deadline = 9;
        a.contract = busy;
        a.hand.add(LARGEST);
        assertThrows(RuleError.class, () -> Negotiation.giveHandCards(g, 0, 1, List.of(a.hand.indexOf(LARGEST))));
    }

    @Test
    void endgameScoringCountsFulfilledContractsDebtAndTheDefaultChit() {
        GameState g = game();
        // P0: a fulfilled contract (3 VP). P1: an unfulfilled boosted blue contract, debt 9 - 0. P2: gold unfulfilled, debt 14 - 4.
        g.players.get(0).enterprises = new ArrayList<>(List.of(new com.hf4all.game.model.Enterprise(HARD, "f")));
        ContractRec r1 = new ContractRec();
        r1.id = MAGNETO; r1.side = "f"; r1.deadline = 5; r1.boosted = true;       // advance 14
        g.players.get(1).contract = r1;
        ContractRec r2 = new ContractRec();
        r2.id = LARGEST; r2.side = "f"; r2.deadline = 5; r2.boosted = true; r2.paid = 4; // advance 16
        g.players.get(2).contract = r2;
        Score s0 = Events.score(g, 0), s1 = Events.score(g, 1), s2 = Events.score(g, 2);
        assertEquals(3, s0.contracts);
        assertEquals(0, s0.unfulfilled);
        assertEquals(0, s0.defaultChit);
        assertEquals(-14, s1.unfulfilled);
        assertEquals(-12, s2.unfulfilled);
        // the most indebted discards last and keeps the chit: P1 (debt 14 > 12), blue-side
        assertEquals(-3, s1.defaultChit);
        assertEquals(0, s2.defaultChit);
        assertEquals(1, Contracts.endChit(g).holder().intValue());
        // a never-boosted contract owes twice its advance
        r2.boosted = null;
        assertEquals(-28, Events.score(g, 2).unfulfilled);
        assertEquals(2, Contracts.endChit(g).holder().intValue());
    }

    @Test
    void theViewModelAndTheSaveRoundTrip() {
        GameState g = game();
        win(g, LARGEST, "honor", 4);
        GameState back = Json.read(Json.write(g), GameState.class);
        assertEquals(LARGEST, back.players.get(0).contract.id);
        assertEquals(g.contracts.decks, back.contracts.decks);
        assertEquals(Json.write(g), Json.write(back));
        ViewModel.ContractsView v = ViewModel.of(back).contracts;
        assertEquals(5, v.players().get(0).contract().deadline());
        assertEquals(16, v.players().get(0).contract().owed() / 2, "never boosted: twice the advance");
    }
}
