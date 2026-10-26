package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A scripted Module 2 game through the real commands ({@code Rpc.call}, as the traces and the browser do): research a Bernal in an auction, boost
 * it with its supports, load it with dirt Fuel and fly it to the Cycler, anchor it there as the Home Bernal (privilege unlocked, the Bank, the
 * profit, exomigration), homestead with the Colonist, build a second Bernal at the Home Bernal for 10 Aquas, fly it and anchor it next to a
 * Factory with an Industrialist's free action (a Dirtside), promote it at a Colony (a Lab) and score. One Turn (= one year, a single active
 * player) per Operation. The Factories, the Colony, the Black-Side card in the Bank and the last leg of the second voyage (the Spaces next to
 * a Factory are far from Earth) are set up directly in the state.
 */
class Module2IntegrationTest {

    private static final String BERNAL = "M2B170";    // L4 Antimatter Factory (dome: spectral M)
    private static final String BERNAL2 = "M2B171";   // L5s Cancer Hospital (dome: submarine)
    private static final String GEN = "CG105", RAD = "CD093"; // Solar Stirling (1 Therm needed) and SS / NaK Pumped Loop (3 Therms): the Bernal needs 2 + 1
    private static final String MALCOLM = "M2C183", VATICAN = "M2C186", SIREN = "M2C181";
    private static final String CYCLER = "91", NEREUS = "333";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static Object rpc(GameState g, String name, String json) { return Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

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

    /** End the Turns until the next year begins for the first player (the Sunspot event, if any, is a harmless Inspiration). */
    private static void nextYear(GameState g) {
        int year = g.year;
        while (g.year == year) {
            rig(g, 1);
            rpc(g, "events.endTurn", "[]");
        }
        assertEquals(year + 1, g.year);
        assertEquals(0, g.current);
        assertNull(g.pending);
        assertNull(g.turn.op, "a fresh Turn");
    }

    private static void onTop(GameState g, String deck, String id) {
        g.decks.get(deck).remove(id);
        g.decks.get(deck).add(0, id);
    }

    private static int at(List<CardInst> cards, String id) {
        for (int i = 0; i < cards.size(); i++) if (id.equals(cards.get(i).id)) return i;
        throw new AssertionError(id + " not in the stack");
    }

    /** A Space with a Site Adjacent to it that matches {@code want}: {site, space}. */
    private static String[] spaceNext(java.util.function.Predicate<GameMap.Node> want) {
        GameMap m = GameData.get().map;
        for (var n : m.nodes().values()) {
            if (n.isSite() || n.land > 0 || n.haz != null || "radhaz".equals(n.t) || "decorative".equals(n.t)) continue;
            for (String s : m.adjacentSites(n.id)) if (want.test(m.node(s)) && !Operations.isLuna(s)) return new String[] {s, n.id};
        }
        throw new IllegalStateException("no such Space");
    }

    /** Fly {@code key} one real step to the first legal Space that is neither a Site, a Hazard nor a lander burn. */
    private static String flyOneStep(GameState g, String key, String engineId) {
        rpc(g, "movement.startEngine", "[\"" + engineId + "\", false, {}, \"" + key + "\"]");
        assertNotNull(g.move);
        assertEquals(key, g.move.craft);
        @SuppressWarnings("unchecked")
        List<Movement.MoveOption> opts = (List<Movement.MoveOption>) rpc(g, "movement.options", "[]");
        Movement.MoveOption o = opts.stream().filter(x -> x.legal && !Boolean.TRUE.equals(x.cantStop) && x.hazard == null && !GameData.get().map.isSite(x.to)
                && !"radhaz".equals(GameData.get().map.node(x.to).t)).findFirst().orElseThrow();
        rpc(g, "movement.step", "[\"" + o.to + "\", {}]");
        rpc(g, "movement.end", "[]");
        assertNull(g.move);
        return o.to;
    }

    @Test
    void aScriptedModule2GameThroughTheRealCommands() {
        GameState g = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m2"));
        g.firstPlayer = 0;
        g.current = 0;
        Player p = g.players.get(0);
        assertEquals(List.of("m2"), g.config.modules);
        assertTrue(g.decks.containsKey("bernal") && g.colonists != null);
        assertFalse(StateOps.privilegeActive(g, p, p.privilege), "the faction privilege is locked until a Home Bernal");
        assertEquals(7, p.aquas); // C5: one Aqua per patent deck (6 core + Bernal)
        g.colonists = new ArrayList<>(List.of(MALCOLM, VATICAN, SIREN));

        /* ---- year 1: the research auction for a Bernal (I2) */
        onTop(g, "bernal", BERNAL);
        rpc(g, "ops.startAuction", "[\"bernal\"]");
        assertEquals("auction", g.pending.type);
        rpc(g, "ops.resolveAuction", "[{\"0\": 0}, null]");
        assertNull(g.pending);
        assertTrue(p.hand.contains(BERNAL));
        nextYear(g);

        /* ---- year 2: boost the Bernal with a generator and a radiator (2B1), load dirt Fuel, build its engine, fly it to the Cycler (2B2) */
        p.hand.add(GEN);
        p.hand.add(RAD);   // researched elsewhere in this scripted game: put into the Hand directly
        p.aquas = 60;
        rpc(g, "ops.boost", "[[{\"handIdx\": " + p.hand.indexOf(BERNAL) + ", \"orient\": null}, {\"handIdx\": " + p.hand.indexOf(GEN) + ", \"orient\": null}, {\"handIdx\": " + p.hand.indexOf(RAD) + ", \"orient\": \"heavy\"}], \"kalpana\"]");
        Stack k = p.stacks.kalpana;
        assertNotNull(k, "a Bernal Stack in LEO");
        assertEquals(3, k.cards.size());
        assertEquals("90", k.node);
        rpc(g, "actions.loadFuel", "[\"leo\", 4, \"water\", \"kalpana\"]");
        assertEquals("dirt", k.fuel.grade, "a Bernal is a dirt rocket (2B2c)");
        String engine = (String) rpc(g, "movement.saveEngine", "[" + at(k.cards, BERNAL) + ", {\"" + at(k.cards, BERNAL) + ":gen\": " + at(k.cards, GEN) + "}, \"kalpana\"]");
        assertNotNull(engine);
        flyOneStep(g, "kalpana", engine);
        assertEquals("kalpana", g.turn.bernal);
        String landed = k.node;
        assertFalse(landed.equals("90"));
        // The scripted game anchors at the Cycler: put the Bernal there (the first step of the real flight may be another Space).
        k.node = CYCLER;
        nextYear(g);

        /* ---- year 3: Anchoring in a Home Orbit (2A5): the Home Bernal, the Bank, the privilege, exomigration (2A6) */
        g.colonists = new ArrayList<>(List.of(MALCOLM, VATICAN, SIREN)); // an Inspiration event may have rotated the queue
        int aquas = p.aquas;
        rpc(g, "ops.anchor", "[\"kalpana\", {}]");
        assertTrue(BernalStack.hasHome(p));
        assertTrue(StateOps.privilegeActive(g, p, p.privilege), "the privilege is unlocked");
        assertEquals(1, Colonists.count(p));
        assertTrue(k.cards.stream().anyMatch(c -> MALCOLM.equals(c.id)), "Malcolm, an Industrialist, joined the Home Bernal");
        assertTrue(k.cards.stream().anyMatch(c -> c.crew != null), "the Crew moved to the Bank");
        assertTrue(p.hand.containsAll(List.of(GEN, RAD)), "the supports were decommissioned to the Hand");
        assertNull(k.fuel);
        assertEquals(aquas, p.aquas);
        nextYear(g);

        /* ---- year 4: the Home Bernal pays +1 Aqua (2B3d); Homesteading (2A4): a Black-Side card from the Bank, a dome, a Colonist back to the queue */
        assertEquals(aquas + 1, p.aquas, "+1 Aqua at the start of this Turn (profits, 2B3d)");
        p.stacks.leo.cards.add(CardInst.patent(GEN, "b", Operations.newUid(g)));
        Site nereus = StateOps.site(g, NEREUS);
        nereus.claim = 0;
        nereus.factory = true;
        g.colonists = new ArrayList<>(List.of(VATICAN, SIREN));
        int malcolm = k.cards.get(at(k.cards, MALCOLM)).uid;
        rpc(g, "ops.homestead", "[\"leo\", " + (p.stacks.leo.cards.size() - 1) + ", \"" + NEREUS + "\", " + malcolm + "]");
        assertTrue(nereus.colony);
        assertEquals(1, Colonists.count(p));
        assertTrue(k.cards.stream().anyMatch(c -> VATICAN.equals(c.id)), "exomigration brought the next Human");
        assertEquals(MALCOLM, g.colonists.get(g.colonists.size() - 1), "Malcolm is at the bottom of the queue");
        nextYear(g);

        /* ---- year 5: a second Bernal is built at the Home Bernal for 10 Aquas (2A7c); its supports are boosted to the Home Bernal (2B3e) */
        p.hand.add(BERNAL2);
        p.aquas = 60;
        int before = p.aquas;
        int mass = Operations.boostCost(g, List.of(new Operations.BoostItem(p.hand.indexOf(GEN), null), new Operations.BoostItem(p.hand.indexOf(RAD), "heavy")));
        rpc(g, "ops.boost", "[[{\"handIdx\": " + p.hand.indexOf(GEN) + ", \"orient\": null}, {\"handIdx\": " + p.hand.indexOf(RAD) + ", \"orient\": \"heavy\"}], null, true]");
        assertEquals(before - 2 * mass + 1, p.aquas, "double cost to the Home Bernal, +1 Aqua of Launch Fees (the unlocked faction privilege of NASA Astronauts)");
        rpc(g, "actions.buildBernal", "[" + p.hand.indexOf(BERNAL2) + ", \"stanford\"]");
        Stack s2 = p.stacks.stanford;
        assertNotNull(s2);
        assertEquals(CYCLER, s2.node);
        assertEquals(before - 2 * mass + 1 - 10, p.aquas);
        int gi = at(k.cards, GEN), ri = at(k.cards, RAD), vi = at(k.cards, VATICAN);
        rpc(g, "actions.transfer", "[\"kalpana\", \"stanford\", [" + gi + ", " + ri + ", " + vi + "], 0, 0]");
        assertEquals(4, s2.cards.size());
        rpc(g, "actions.loadFuel", "[\"leo\", 4, \"water\", \"stanford\"]");
        String eng2 = (String) rpc(g, "movement.saveEngine", "[" + at(s2.cards, BERNAL2) + ", {\"" + at(s2.cards, BERNAL2) + ":gen\": " + at(s2.cards, GEN) + "}, \"stanford\"]");
        flyOneStep(g, "stanford", eng2);
        // The Spaces next to Factories are far from Earth: the rest of the voyage is set up directly, next to a Submarine Site with our own Colony.
        String[] where = spaceNext(n -> n.sub);
        s2.node = where[1];
        Site colony = StateOps.site(g, where[0]);
        colony.claim = 0;
        colony.factory = true;
        colony.colony = true;
        // An Industrialist (Vatican Observers) rides in the Bernal Stack: it anchors as its free action (2C1c); the Operation stays unused.
        assertEquals("boost", g.turn.op, "the boost used the Operation");
        rpc(g, "ops.anchor", "[\"stanford\", {}, true]");
        assertTrue(BernalStack.isAnchored(p.stacks.stanford));
        assertEquals("boost", g.turn.op, "the anchoring did not use the Operation");
        assertEquals(1, g.turn.colonistFree.size());
        assertEquals(List.of(where[0]), BernalStack.dirtsidesOf(g, 0, "stanford").stream().map(BernalStack.Dirtside::site).toList(), "the Factory next to it is a Dirtside");
        assertEquals(2, Colonists.limit(g, p));
        assertEquals(2, Colonists.count(p), "exomigration filled the second Colonist");
        nextYear(g);

        /* ---- year 6: promote the second Bernal at the Colony next to it (2A3b): it becomes a Lab and supports 2 Colonists */
        @SuppressWarnings("unchecked")
        List<Promotion.Opt> promos = (List<Promotion.Opt>) rpc(g, "ops.promoteOptions", "[]");
        assertTrue(promos.stream().anyMatch(o -> o.key.equals("stanford") && o.card.equals(BERNAL2)), "the Bernal promotes at the Submarine Colony");
        int pi = 0;
        for (int i = 0; i < promos.size(); i++) if (promos.get(i).key.equals("stanford")) pi = i;
        rpc(g, "ops.promote", "[" + pi + ", null]");
        assertEquals("p", p.stacks.stanford.cards.get(at(p.stacks.stanford.cards, BERNAL2)).side);
        assertTrue(Promotion.labAt(p, where[1]));
        assertEquals(3, Colonists.limit(g, p), "1 (Home) + 2 (promoted)");
        assertEquals(3, Colonists.count(p));

        /* ---- scoring (M2, 2D2): token VP with the Bernal Figures and domes, stock VP, dirtside hydration, Bernal VP */
        Score sc = Events.score(g, 0);
        assertEquals(Integer.valueOf(2 * 1 + 2 * 2), sc.bernalTokens, "2 Bernal Figures (1 each) + 2 Colony domes on Bernals (2 each)");
        int water = GameData.get().map.node(where[0]).water;
        assertEquals(Integer.valueOf(6 + water), sc.hydration, "the Home Bernal 6 + the hydration of the Dirtside's Site");
        assertEquals(sc.tokens + sc.stock + sc.colonyBonus + sc.glory + sc.heroism + (sc.bernal == null ? 0 : sc.bernal) + sc.hydration, sc.total);
        assertEquals(2, BernalStack.dirtsidesOf(g, 0, "stanford").size() + 1, "one Dirtside");
    }
}
