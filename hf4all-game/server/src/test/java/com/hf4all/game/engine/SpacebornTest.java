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

/** Module 4 - Exodus, part 3: the two Colonist queues, the Spacer Union, Robot picks and Rank and File (4A5g, 4A6h-i, 4C1, 4C2). */
class SpacebornTest {

    private static final String BERNAL = "M2B170", CYCLER = "91";
    // spaceborn Humans (M4) and Robots
    private static final String LAVA = "M4B258", GABON = "M4B259", PREHENS = "M4B260", COBOTS = "M4B252", BEOWULF = "M4B253", HEURISTICS = "M4B254";
    private static final String M2_HUMAN = "M2C180";

    @BeforeAll
    static void data() { TestSupport.data(); }

    static GameState game(String... extra) {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY", "CP"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        List<String> mods = new ArrayList<>(List.of("m0", "m1", "m2", "m4"));
        mods.addAll(List.of(extra));
        GameState g = StateOps.newGame(11, 4, ps, mods);
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.firstPlayer = 0;
        g.current = 0;
        return g;
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** An Anchored Home Bernal at the Cycler, set up directly. */
    static Stack home(GameState g, Player p) {
        Stack s = Stack.at(CYCLER);
        s.cards.add(card(g, BERNAL, "w"));
        s.anchored = Operations.newUid(g);
        p.stacks.kalpana = s;
        return s;
    }

    private static String site(String spec) {
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && spec.equals(n.spec) && n.syn == null) return n.id;
        throw new IllegalStateException(spec);
    }

    /** The player owns a Colony on a Site (a BEO Colony), and the Turn start has recorded it. */
    private static void beoColony(GameState g, Player p) {
        String id = site("M");
        Site s = StateOps.site(g, id);
        s.claim = p.idx;
        s.factory = true;
        s.colony = true;
        Colonists.recordBeo(g);
    }

    /** Decline the Representation offers a Colonist entering space brings (Module 0), then promote what waited behind them. */
    static void settle(GameState g) {
        for (int i = 0; i < 20 && g.pending != null && g.pending.type.equals("politicsRepresent"); i++) { Politics.resolveRepresentation(g, false, null); Politics.promote(g); }
        Politics.promote(g);
    }

    private static List<String> inPlayIds(Player p) {
        List<String> out = new ArrayList<>();
        for (Colonists.Held h : Colonists.inPlay(p)) out.add(h.card().id);
        return out;
    }

    @Test
    void moduleFourSplitsTheColonistQueues() {
        GameState g = game();
        assertNotNull(g.spaceborn);
        long m2robots = GameData.get().cards.deck("colonist").stream().filter(c -> Colonists.isRobotId(c.id)).count();
        assertEquals(16 + m2robots, g.spaceborn.size(), "10 spaceborns + 6 M4 Robots + the Module 2 Robots");
        for (String id : g.colonists) assertFalse(Colonists.isRobotId(id), id + " is a Robot in the earthborn queue");
        for (String id : g.spaceborn) assertTrue(Colonists.isRobotId(id) || id.startsWith("M4B"), id + " does not belong in the spaceborn queue");
        long spaceborns = g.spaceborn.stream().filter(id -> id.startsWith("M4B") && !Colonists.isRobotId(id)).count();
        assertEquals(10, spaceborns);
        assertTrue(g.spaceborn.containsAll(List.of(COBOTS, BEOWULF, HEURISTICS)));
        GameState core = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m1", "m2"));
        assertNull(core.spaceborn, "without Module 4 there is one queue");
        assertTrue(core.colonists.stream().anyMatch(Colonists::isRobotId));
    }

    @Test
    void withoutABeoColonyOnlyTheEarthbornQueue() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        assertEquals(List.of("earth"), Colonists.options(g, p));
        g.colonists = new ArrayList<>(List.of(M2_HUMAN));
        Colonists.refill(g, p);
        assertEquals(List.of(M2_HUMAN), inPlayIds(p));
        settle(g);
        assertNull(g.pending);
    }

    @Test
    void aBeoColonyBuiltDuringTheTurnDoesNotCountYet() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        Colonists.recordBeo(g);
        Site s = StateOps.site(g, site("M"));
        s.claim = p.idx;
        s.factory = true;
        s.colony = true; // built after the Turn began
        assertEquals(List.of("earth"), Colonists.options(g, p));
        Colonists.recordBeo(g); // the next Turn start
        assertEquals(List.of("earth", "space"), Colonists.options(g, p));
    }

    @Test
    void withABeoColonyThePlayerChoosesAndTheSpacebornQueueJoinsTheUnion() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        // an earthborn Colonist lives in the Bernal and a second place is free
        p.stacks.kalpana.cards.add(card(g, M2_HUMAN, "w"));
        Player q = p;
        q.stacks.stanford = Stack.at(CYCLER);
        q.stacks.stanford.cards.add(card(g, BERNAL.equals("M2B170") ? "M2B171" : "M2B170", "w"));
        q.stacks.stanford.anchored = Operations.newUid(g);
        beoColony(g, p);
        g.colonists = new ArrayList<>(List.of("M2C181", "M2C183"));
        g.spaceborn = new ArrayList<>(List.of(LAVA, GABON, PREHENS));
        Colonists.refill(g, p);
        assertNotNull(g.pending);
        assertEquals("colonistQueue", g.pending.type);
        assertEquals(1, Colonists.inPlay(p).size(), "nothing was drawn before the choice");
        assertThrows(RuleError.class, () -> Colonists.resolveQueue(g, "mars"));
        Colonists.resolveQueue(g, "space");
        settle(g);
        assertNull(g.pending);
        assertEquals(List.of(LAVA, GABON), inPlayIds(p), "joining the Union discards the earthborn Colonist, then the two places fill from the spaceborn queue");
        assertTrue(g.colonists.contains(M2_HUMAN), "the earthborn Colonist goes to the bottom of the earthborn queue");
        assertTrue(Colonists.isUnionMember(g, p));
        // a member draws spaceborn only and is never asked again
        assertEquals(List.of("space"), Colonists.options(g, p));
    }

    @Test
    void severalRobotsDrawnTheOwnerKeepsOneAndTheQueueIsShuffled() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        beoColony(g, p);
        g.colonists = new ArrayList<>(List.of("M2C181"));
        g.spaceborn = new ArrayList<>(List.of(COBOTS, BEOWULF, HEURISTICS, LAVA, GABON));
        Colonists.refill(g, p);
        assertEquals("colonistQueue", g.pending.type);
        Colonists.resolveQueue(g, "space");
        settle(g);
        assertEquals("colonistRobots", g.pending.type);
        assertEquals(List.of(COBOTS, BEOWULF, HEURISTICS), g.pending.cards);
        assertEquals(List.of(LAVA), inPlayIds(p), "the Human enters at once");
        assertThrows(RuleError.class, () -> Colonists.resolveRobots(g, GABON));
        Colonists.resolveRobots(g, BEOWULF);
        assertNull(g.pending);
        assertEquals(List.of(BEOWULF), p.hand.stream().filter(Colonists::isRobotId).toList());
        assertEquals(3, g.spaceborn.size());
        assertTrue(g.spaceborn.containsAll(List.of(COBOTS, HEURISTICS, GABON)));
    }

    @Test
    void oneRobotGoesStraightToTheHand() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        beoColony(g, p);
        g.colonists = new ArrayList<>(List.of("M2C181"));
        g.spaceborn = new ArrayList<>(List.of(COBOTS, PREHENS, LAVA));
        Colonists.refill(g, p);
        Colonists.resolveQueue(g, "space");
        settle(g);
        assertNull(g.pending);
        assertTrue(p.hand.contains(COBOTS));
        assertEquals(List.of(PREHENS), inPlayIds(p));
        assertTrue(Colonists.isUnionMember(g, p));
    }

    @Test
    void aRobotInTheHandMakesTheOwnerAUnionMember() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        p.hand.add(COBOTS);
        assertTrue(Colonists.isUnionMember(g, p));
        g.colonists = new ArrayList<>(List.of("M2C181"));
        g.spaceborn = new ArrayList<>(List.of(LAVA));
        // not even without a BEO Colony: a member draws from the spaceborn queue only (4C2d)
        assertEquals(List.of("space"), Colonists.options(g, p));
        Colonists.refill(g, p);
        assertEquals(List.of(LAVA), inPlayIds(p));
    }

    @Test
    void rankAndFileEmancipatesAndDissolvesTheUnion() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        beoColony(g, p);
        p.hand.add(COBOTS);
        g.colonists = new ArrayList<>(List.of("M2C181"));
        g.spaceborn = new ArrayList<>(List.of(BEOWULF, HEURISTICS)); // only Robots
        assertTrue(Colonists.isUnionMember(g, p));
        Colonists.refill(g, p);
        assertTrue(Colonists.isEmancipated(g));
        assertEquals(Boolean.TRUE, g.unionDissolved);
        assertFalse(Colonists.isUnionMember(g, p));
        assertEquals("colonistQueue", g.pending.type, "dissolved: both queues have cards and the player has a BEO Colony, so they choose");
        Colonists.resolveQueue(g, "space");
        settle(g);
        assertEquals(1, Colonists.inPlay(p).size(), "an emancipated Robot enters space as a Human");
        assertTrue(Colonists.isRobotId(inPlayIds(p).get(0)));
        assertTrue(p.hand.stream().noneMatch(Colonists::isRobotId), "emancipated Robots never wait in a Hand");
    }

    @Test
    void anEmptyEarthbornQueueForcesTheSpacebornOneAfterEmancipation() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        g.colonists = new ArrayList<>();
        g.spaceborn = new ArrayList<>(List.of(LAVA));
        Colonists.refill(g, p); // no BEO Colony, but the earthborn queue is empty: Rank & File (4C2e)
        assertTrue(Colonists.isEmancipated(g));
        assertEquals(List.of(LAVA), inPlayIds(p));
    }

    @Test
    void murderedAndLostSpacebornsGoToTheirOwnQueue() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        g.colonists = new ArrayList<>();
        g.spaceborn = new ArrayList<>();
        CardInst c = card(g, LAVA, "w");
        p.stacks.kalpana.cards.add(c);
        Colonists.lost(g, p, c, "other");
        assertEquals(List.of(LAVA), g.spaceborn);
        assertTrue(g.colonists.isEmpty());
    }

    @Test
    void colonistLimitIsUnchangedBySpaceborns() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        assertEquals(1, Colonists.limit(g, p));
        p.stacks.kalpana.cards.add(card(g, LAVA, "w"));
        assertEquals(1, Colonists.count(p));
        assertTrue(Colonists.isColonist(p.stacks.kalpana.cards.get(1)));
        assertTrue(Colonists.isHuman(g, p.stacks.kalpana.cards.get(1)));
        assertTrue(Colonists.isSpacebornCard(p.stacks.kalpana.cards.get(1)));
    }
}
