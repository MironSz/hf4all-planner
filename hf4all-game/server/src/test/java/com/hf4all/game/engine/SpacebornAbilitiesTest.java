package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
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

/** Module 4 - Exodus, part 3: the printed abilities of the promoted spaceborn and Robot Colonists, Deep Freeze, and the 4A7 clarifications. */
class SpacebornAbilitiesTest {

    private static final String CYCLER = "91", PHOBOS = "260", ARSIA = "341";
    private static final String SUNBURN = "M4B258", BUBBLE = "M4B259", TRANSPLANETEERS = "M4B260", JOCKEYS = "M4B261", ZOMBIES = "M4B263", SHIPBRAIN = "M4B264",
            PRESENCE = "M4B265", JARHEAD = "M4B266", SINGULARITY = "M4B252", GRENDEL = "M4B253", APEX = "M4B254", REPLICATORS = "M4B257";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game() {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY", "CP"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g = StateOps.newGame(11, 4, ps, List.of("m0", "m1", "m2", "m4"));
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.firstPlayer = 0;
        g.current = 0;
        return g;
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** An Anchored Home Bernal at the Cycler. */
    private static Stack home(GameState g, Player p) {
        Stack s = Stack.at(CYCLER);
        s.cards.add(card(g, "M2B170", "w"));
        s.anchored = Operations.newUid(g);
        p.stacks.kalpana = s;
        return s;
    }

    /** The contract is the player's won contract (blue side). */
    private static void own(Player p, String id) {
        com.hf4all.game.model.ContractRec r = new com.hf4all.game.model.ContractRec();
        r.id = id;
        r.side = "f";
        r.deadline = 30;
        p.contract = r;
    }

    private static CardInst promoted(GameState g, Player p, String id) {
        CardInst c = card(g, id, "p");
        p.stacks.leo.cards.add(c);
        return c;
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

    private static String site(String spec) {
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && spec.equals(n.spec) && n.syn == null && n.size >= 2 && !Operations.isLuna(n.id)) return n.id;
        throw new IllegalStateException(spec);
    }

    @Test
    void everyPromotedAbilityOfTheSixteenColonistsIsRegistered() {
        GameState g = game();
        Player p = cur(g);
        for (var c : GameData.get().cards.deck("spaceborn")) assertNotNull(c.p, c.id);
        for (String id : List.of(SUNBURN, BUBBLE, TRANSPLANETEERS, JOCKEYS, ZOMBIES, SHIPBRAIN, PRESENCE, JARHEAD, SINGULARITY, GRENDEL, APEX, REPLICATORS)) {
            CardInst c = card(g, id, "p");
            assertTrue(Colonists.isPromoted(c), id);
            assertTrue(Colonists.isColonist(c), id);
        }
        // unpromoted: no ability
        p.stacks.leo.cards.add(card(g, GRENDEL, "b"));
        assertFalse(Colonists.has(g, p, "marketAqua"));
        promoted(g, p, GRENDEL);
        assertTrue(Colonists.has(g, p, "marketAqua"));
    }

    @Test
    void grendelPaysAnAquaAfterAFreeMarketOperation() {
        GameState g = game();
        Player p = cur(g);
        promoted(g, p, GRENDEL);
        p.hand.add(g.decks.get(StateOps.patentDecks(g).get(0)).remove(0));
        int a = p.aquas;
        Operations.sellHand(g, p.hand.size() - 1);
        assertEquals(a + 3 + 1, p.aquas);
    }

    @Test
    void apexAlgorithmsHasInsightAndHalvesTheEpicFinao() {
        GameState g = game();
        Player p = cur(g);
        int base = Contracts.insight(g, p);
        assertEquals(4, Actions.epicFinaoCost(g, p));
        promoted(g, p, APEX);
        assertEquals(base + 1, Contracts.insight(g, p));
        assertEquals(2, Actions.epicFinaoCost(g, p), "halved, dropping fractions");
        assertEquals(4, Actions.finaoCost(g, p), "an ordinary Hazard Roll's FINAO is not halved");
    }

    @Test
    void singularityBringsTheFreedomToRoamTreatyWhereItStands() {
        GameState g = game();
        Player p = cur(g);
        assertFalse(Politics.treatyAt(g, 0, PHOBOS));
        Stack out = Stack.at(PHOBOS);
        out.cards.add(card(g, SINGULARITY, "p"));
        p.stacks.out1 = out;
        assertTrue(Politics.treatyAt(g, 0, PHOBOS));
        assertFalse(Politics.treatyAt(g, 0, ARSIA), "only at the Space it is Colocated with");
        assertFalse(Politics.treatyAt(g, 1, PHOBOS), "only for its owner");
    }

    @Test
    void jarheadInsurgentsAllowFeloniesAgainstPlayersWithoutSpaceborns() {
        GameState g = game();
        Player p = cur(g);
        String s = site("M");
        StateOps.site(g, s).claim = 1;
        // the Crew stands at the Site
        Stack out = Stack.at(s);
        out.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out1 = out;
        assertFalse(StateOps.felonyAt(g, p, s, false).ok, "no Felonious privilege");
        out.cards.add(card(g, JARHEAD, "p"));
        assertTrue(StateOps.felonyAt(g, p, s, false).ok);
        // the victim has a spaceborn: no Felony
        g.players.get(1).stacks.leo.cards.add(card(g, "M4B258", "w"));
        assertFalse(StateOps.felonyAt(g, p, s, false).ok);
    }

    @Test
    void zombieWanderersRevivealBustedMineByBeingDecommissioned() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        String s = site("S");
        StateOps.site(g, s).busted = true;
        Stack out = Stack.at(s);
        CardInst z = card(g, ZOMBIES, "p");
        out.cards.add(z);
        p.stacks.out1 = out;
        var opts = Operations.mineRevivalOptions(g);
        assertEquals(1, opts.size());
        assertEquals(z.uid, opts.get(0).zombie);
        g.spaceborn = new ArrayList<>();
        Operations.mineRevival(g, 0, null);
        assertEquals(p.idx, StateOps.site(g, s).claim);
        assertFalse(StateOps.site(g, s).busted);
        assertTrue(g.spaceborn.contains(ZOMBIES) || Colonists.inPlay(p).stream().noneMatch(h -> h.card().uid.equals(z.uid)), "the Zombie Wanderers are gone");
        assertEquals("mineRevival", g.turn.op);
    }

    @Test
    void shipbrainTransfersCargoBetweenTheHomeBernalAndLeo() {
        GameState g = game();
        Player p = cur(g);
        Stack bernal = home(g, p);
        bernal.cards.add(card(g, SHIPBRAIN, "p"));
        p.stacks.leo.cards.add(card(g, "CG105", "w"));
        int idx = p.stacks.leo.cards.size() - 1;
        assertThrows(RuleError.class, () -> Actions.transfer(g, "leo", "kalpana", List.of(idx), 0, 0), "not Colocated without Shipbrain");
        Actions.transfer(g, "leo", "kalpana", List.of(idx), 0, 0, "home", null);
        assertEquals("CG105", bernal.cards.get(bernal.cards.size() - 1).id);
        // and back
        int bi = bernal.cards.size() - 1;
        Actions.transfer(g, "kalpana", "leo", List.of(bi), 0, 0, "home", null);
        assertEquals("CG105", p.stacks.leo.cards.get(p.stacks.leo.cards.size() - 1).id);
        // an ordinary player may not
        GameState h = game();
        home(h, cur(h));
        cur(h).stacks.leo.cards.add(card(h, "CG105", "w"));
        int hi = cur(h).stacks.leo.cards.size() - 1;
        assertThrows(RuleError.class, () -> Actions.transfer(h, "leo", "kalpana", List.of(hi), 0, 0, "home", null));
    }

    @Test
    void transplaneteersBoostContractsToTheHomeBernalWithoutDoubling() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        String ct = g.contracts.decks.get("honor-unity").remove(0);
        p.hand.add(ct);
        own(p, ct);
        p.aquas = 40;
        int mass = Operations.boostCost(g, List.of(new Operations.BoostItem(0, "heavy")));
        GameState h = game();
        home(h, cur(h));
        h.players.get(0).hand.add(ct);
        own(h.players.get(0), ct);
        h.players.get(0).aquas = 40;
        Operations.boost(h, List.of(new Operations.BoostItem(0, "heavy")), null, true, null);
        int spentDoubled = 40 - h.players.get(0).aquas; // (Launch Fees may give a player an Aqua back, the same in both games)
        promoted(g, p, TRANSPLANETEERS);
        Operations.boost(g, List.of(new Operations.BoostItem(0, "heavy")), null, true, null);
        assertEquals(spentDoubled - mass, 40 - p.aquas, "a contract is not doubled with Transplaneteers: it costs one Mass less per Mass");
    }

    @Test
    void offworldReplicatorsBoostPatentsToABeoBernalForTwoAquasPerMass() {
        GameState g = game();
        Player p = cur(g);
        String away = null;
        for (var n : GameData.get().map.nodes().values()) if (!n.isSite() && !BernalStack.isHomeOrbit(n.id) && n.t.equals("lagrange")) { away = n.id; break; }
        Stack bernal = Stack.at(away);
        bernal.cards.add(card(g, "M2B170", "w"));
        bernal.anchored = Operations.newUid(g);
        p.stacks.stanford = bernal;
        promoted(g, p, REPLICATORS);
        String id = g.decks.get("generator").remove(0);
        p.hand.add(id);
        p.aquas = 30;
        int mass = Operations.boostCost(g, List.of(new Operations.BoostItem(0, "heavy")));
        Operations.boost(g, List.of(new Operations.BoostItem(0, "heavy")), null, false, "beo:stanford");
        assertEquals(30 - 2 * mass, p.aquas);
        assertEquals(id, bernal.cards.get(bernal.cards.size() - 1).id);
        // an ordinary Bernal in a Home Orbit is no BEO Bernal
        GameState h = game();
        Player q = cur(h);
        home(h, q);
        promoted(h, q, REPLICATORS);
        String id2 = h.decks.get("generator").remove(0);
        q.hand.add(id2);
        assertThrows(RuleError.class, () -> Operations.boost(h, List.of(new Operations.BoostItem(0, "heavy")), null, false, "beo:kalpana"));
    }

    @Test
    void spaceJockeysBuildSpaceElevatorsAsAFreeAction() {
        GameState g = game();
        Player p = cur(g);
        Site far = StateOps.site(g, PHOBOS);
        far.factory = true;
        far.claim = 1;
        Site mine = StateOps.site(g, ARSIA);
        mine.factory = true;
        mine.claim = p.idx;
        Stack out = Stack.at(ARSIA);
        out.cards.add(card(g, JOCKEYS, "p"));
        p.stacks.out1 = out;
        rig(g, 6);
        Elevators.epicHazard(g, "mars", "factory:" + ARSIA, false);
        assertNull(g.turn.op, "a free action: the Operation is not used");
        assertTrue(Elevators.built(g, "mars"));
    }

    @Test
    void deepFreezeLetsTheOwnerDiscardTheTopCardOfTheQueueBeforeExomigrating() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        p.enterprises = new ArrayList<>(List.of(new com.hf4all.game.model.Enterprise("M4N258", "f")));
        g.colonists = new ArrayList<>(List.of("M2C181", "M2C183"));
        Colonists.refill(g, p);
        assertEquals("colonistFreeze", g.pending.type);
        assertEquals(List.of("M2C181"), g.pending.cards);
        assertEquals(0, Colonists.count(p), "nothing is drawn before the choice");
        Colonists.resolveFreeze(g, true);
        for (int i = 0; i < 5 && g.pending != null && g.pending.type.equals("politicsRepresent"); i++) Politics.resolveRepresentation(g, false, null);
        assertEquals(1, Colonists.count(p));
        assertEquals("M2C183", Colonists.inPlay(p).get(0).card().id, "the discarded card went to the bottom");
        assertEquals(List.of("M2C181"), g.colonists);
    }

    @Test
    void theBankIsTheHomeBernalAndOtherwiseLeo() {
        GameState g = game();
        Player p = cur(g);
        assertEquals(GameData.get().map.leo, StateOps.bankNode(p));
        home(g, p);
        assertEquals(CYCLER, StateOps.bankNode(p), "4A7a: the Home Bernal is farther from Earth than LEO");
    }

    @Test
    void theIndustrialistFreeActionCoversAnchoringNanofactureAndIndustrialize() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        // a spaceborn Industrialist (Lava Lamp Evangelists) in the Home Bernal stack
        p.stacks.kalpana.cards.add(card(g, "M4B258", "w"));
        assertNotNull(Colonists.freeUnused(g, p, CYCLER, "industrialist"));
        Colonists.useFree(g, p, CYCLER, "industrialist", "an implant");
        assertNull(Colonists.freeUnused(g, p, CYCLER, "industrialist"), "once per Turn per industrialist");
    }
}
