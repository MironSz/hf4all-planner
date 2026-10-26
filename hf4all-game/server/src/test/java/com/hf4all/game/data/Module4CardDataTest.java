package com.hf4all.game.data;

import com.hf4all.game.Main;
import com.hf4all.game.TestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Module 4 (Exodus) card data of data/cards.js: it parses, is complete, and does not touch the patent decks of other games. */
class Module4CardDataTest {

    private static CardDb db;

    @BeforeAll
    static void data() { db = TestSupport.data().cards; }

    @Test
    void countsAndNumbers() {
        assertEquals(36, db.deck("contract").size());
        assertEquals(6, db.deck("exodus").size());
        assertEquals(10, db.deck("spaceborn").size());
        assertEquals(6, db.deck("m4robot").size());
        assertEquals(6, db.augments().size());
        Set<Integer> nums = new HashSet<>();
        for (var c : db.deck("contract")) nums.add(c.num);
        for (var c : db.deck("exodus")) nums.add(c.num);
        for (int n = 217; n <= 258; n++) assertTrue(nums.contains(n), "contract number " + n);
    }

    @Test
    void contractsAreComplete() {
        int[] pairs = new int[3];
        for (String d : List.of("contract", "exodus")) {
            for (var c : db.deck(d)) {
                assertEquals("m4", c.module);
                for (var s : List.of(c.f, c.r)) {
                    assertNotNull(s, c.id);
                    assertNotNull(s.name, c.id);
                    assertNotNull(s.dest, c.id);
                    assertTrue(s.mass >= 0 && s.rad >= 0 && s.vp > 0 && s.late > 0 && s.adv > 0, c.id + " " + s.name);
                    assertTrue(s.when != null || s.ability != null, c.id + " " + s.name);
                }
                if ("contract".equals(d)) {
                    assertNotNull(c.pair, c.id);
                    pairs[List.of("authority-equality", "honor-unity", "individuality-freedom").indexOf(c.pair)]++;
                } else {
                    assertTrue(c.f.icons.isEmpty() && c.r.icons.isEmpty(), "Exodus contracts have no cybernetics: " + c.id);
                }
            }
        }
        assertEquals(12, pairs[0]);
        assertEquals(12, pairs[1]);
        assertEquals(12, pairs[2]);
    }

    @Test
    void colonistsHaveBothSides() {
        for (var c : db.deck("spaceborn")) {
            assertTrue(c.w != null && c.p != null && c.w.spaceborn && Boolean.TRUE.equals(c.w.human) && c.w.ideology != null, c.id);
            assertNotNull(c.p.future, c.id);
        }
        for (var c : db.deck("m4robot")) {
            assertTrue(c.b != null && c.p != null && Boolean.TRUE.equals(c.b.robot) && c.hex != null, c.id);
            assertNotNull(c.p.future, c.id);
        }
    }

    @Test
    void augmentsCoverEveryShape() {
        Set<String> shapes = new HashSet<>();
        for (var a : db.augments()) {
            shapes.add(a.id);
            assertEquals(3, a.f.rule + a.b.rule, a.id);   // one side is the rule's icon 1, the other icon 2
            assertNotNull(a.f.text);
            assertNotNull(a.b.text);
        }
        assertEquals(Set.of("engine", "lifesupport", "jars", "wardens", "goo", "batteries"), shapes);
    }

    @Test
    void m4DecksAreNotPatentDecks() {
        assertEquals(CardDb.DECKS, CardDb.decksFor(null));
        assertEquals(List.of("gw", "freighter", "bernal"), CardDb.decksFor(List.of("m1", "m2")).subList(6, 9));
        assertEquals(9, CardDb.decksFor(List.of("m1", "m2")).size());
        assertTrue(CardDb.m4DecksFor(List.of("m1", "m2")).isEmpty());
        assertEquals(CardDb.M4_DECKS, CardDb.m4DecksFor(List.of("m0", "m4")));
        assertFalse(CardDb.decksFor(List.of("m4")).contains("contract"));
    }

    /** Every M4 card has both image files, when the (gitignored) artwork has been extracted. */
    @Test
    void everyCardHasBothImages() {
        Path dir = Main.gameRoot().resolve("assets").resolve("cards");
        if (!Files.isRegularFile(dir.resolve("M4N217-f.jpg"))) return;   // artwork not extracted here (tools/extract_tts_m4.py)
        for (String d : CardDb.M4_DECKS) {
            for (var c : db.deck(d)) {
                for (String k : switch (d) { case "contract", "exodus" -> List.of("f", "r"); case "spaceborn" -> List.of("w", "p"); default -> List.of("b", "p"); }) {
                    assertTrue(Files.isRegularFile(dir.resolve(c.id + "-" + k + ".jpg")), c.id + "-" + k);
                }
            }
        }
        Path gfx = Main.gameRoot().resolve("assets").resolve("gfx");
        for (var a : db.augments()) {
            assertTrue(Files.isRegularFile(gfx.resolve("m4-" + a.tile + ".png")), a.tile);
            assertTrue(Files.isRegularFile(gfx.resolve("m4-" + a.tile + "-b.png")), a.tile + "-b");
        }
    }
}
