package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Module combinations: for each of core, Module 1, Module 2 and Modules 1+2 a game is created and driven through the real commands
 * ({@code Rpc.call}); every module-gated feature is offered where its module (or both) is in play and refused with a reason where it is not.
 */
class ModuleCombinationsTest {

    private record Combo(String name, List<String> modules, boolean m1, boolean m2) {}

    private static final List<Combo> COMBOS = List.of(
            new Combo("core", null, false, false),
            new Combo("m1", List.of("m1"), true, false),
            new Combo("m2", List.of("m2"), false, true),
            new Combo("m1+m2", List.of("m1", "m2"), true, true));

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(Combo c) {
        return StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), c.modules());
    }

    private static Object rpc(GameState g, String name, String json) { return Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    /** The command is refused with a reason (a rule error with a message), and the state is not harmed. */
    private static String refused(GameState g, String name, String json) {
        RuleError e = assertThrows(RuleError.class, () -> rpc(g, name, json), name);
        assertNotNull(e.getMessage(), name);
        assertFalse(e.getMessage().isBlank(), name);
        return e.getMessage();
    }

    @Test
    void decksQueuesAndPrivilegeLocksFollowTheModules() {
        for (Combo c : COMBOS) {
            GameState g = game(c);
            Player p = g.players.get(g.current);
            assertEquals(c.m1(), g.decks.containsKey("gw") && g.decks.containsKey("freighter"), c.name() + ": GW and Freighter decks only with Module 1");
            assertEquals(c.m2(), g.decks.containsKey("bernal"), c.name() + ": the Bernal deck only with Module 2");
            assertEquals(c.m2(), g.colonists != null, c.name() + ": the Colonist queue only with Module 2");
            assertEquals(c.m2() ? 6 : (p.privilege.equals("secretaryGeneral") ? 8 : 6), p.aquas, c.name());
            assertEquals(!c.m2(), StateOps.privilegeActive(g, p, p.privilege), c.name() + ": the faction privilege is locked only in a Module 2 game");
            assertEquals(c.m1() ? List.of("gw", "freighter") : List.of(), StateOps.patentDecks(g).stream().filter(d -> d.equals("gw") || d.equals("freighter")).toList(), c.name());
            assertEquals(c.m2(), StateOps.patentDecks(g).contains("bernal"), c.name());
        }
    }

    @Test
    void operationsAreOfferedOnlyWhereTheirModulesArePlayed() {
        for (Combo c : COMBOS) {
            GameState g = game(c);
            ViewModel v = ViewModel.of(g);
            assertEquals(c.m1(), v.ops.containsKey("epicHazard"), c.name() + ": Epic Hazard (1A6) needs Module 1");
            assertEquals(c.m1() || c.m2(), v.ops.containsKey("promote"), c.name() + ": Promotion is offered with Module 1 or Module 2");
            for (String op : List.of("anchor", "dirtsideAscent", "homestead")) assertEquals(c.m2(), v.ops.containsKey(op), c.name() + ": " + op + " needs Module 2");
            assertEquals(c.m1() && c.m2(), v.ops.containsKey("nanofacture"), c.name() + ": Nanofacture needs both modules");
            assertNotNull(v.ops.get("delivery"), c.name());
            if (c.m1()) assertEquals(Operations.DELIVERY_NOT_USED, v.ops.get("delivery").why(), c.name() + ": no Delivery with Module 1 (1A8)");
            assertEquals(c.m2(), v.anchorOptions != null, c.name());
            assertEquals(c.m1() && c.m2(), v.nanofactureOptions != null, c.name());
            assertEquals(c.m2(), v.colonistCount != null, c.name());
            assertEquals(c.m1(), v.elevators != null, c.name());
            for (String f : List.of("buildBernal")) assertEquals(c.m2(), v.free.containsKey(f), c.name() + ": " + f);
            assertEquals(c.m1(), v.free.containsKey("swapBigCube"), c.name());
        }
    }

    @Test
    void gatedCommandsAreRefusedWithAReasonWhereTheirModuleIsAbsent() {
        for (Combo c : COMBOS) {
            GameState g = game(c);
            if (!c.m1()) {
                assertTrue(refused(g, "ops.epicHazard", "[\"mars\", \"factory:341\", false]").contains("Module 1"), c.name());
                refused(g, "ops.startAuction", "[\"gw\"]");
                refused(g, "ops.startAuction", "[\"freighter\"]");
                refused(g, "actions.swapBigCube", "[\"mfc:341\"]");
            } else {
                assertEquals(Operations.DELIVERY_NOT_USED, refused(g, "ops.deliver", "[0]"), c.name());
            }
            if (!c.m1() && !c.m2()) assertTrue(refused(g, "ops.promote", "[0, null]").contains("Module"), c.name() + ": no Promotion in a core game");
            if (!c.m2()) {
                refused(g, "ops.anchor", "[\"kalpana\", {}]");
                refused(g, "ops.dirtsideAscent", "[\"out1\", \"kalpana\"]");
                assertTrue(refused(g, "ops.homestead", "[\"leo\", 0, \"333\", 1]").contains("Module 2"), c.name());
                assertTrue(refused(g, "actions.buildBernal", "[0, null]").contains("Module 2"), c.name());
                refused(g, "actions.unanchor", "[\"kalpana\", 0]");
                refused(g, "ops.startAuction", "[\"bernal\"]");
            }
            if (!(c.m1() && c.m2())) assertTrue(refused(g, "ops.nanofacture", "[\"kalpana\", \"kalpana\", 0, 1, false]").contains("Module"), c.name() + ": Nanofacture needs both modules");
        }
    }

    @Test
    void aShortScriptedTurnSequenceRunsInEveryCombination() {
        for (Combo c : COMBOS) {
            GameState g = game(c);
            int first = g.current;
            // The Operations every combination has: Income, then the Turn passes.
            int aquas = g.players.get(first).aquas;
            rpc(g, "ops.income", "[]");
            assertEquals(aquas + 1, g.players.get(first).aquas, c.name());
            assertEquals("income", g.turn.op);
            assertThrows(RuleError.class, () -> rpc(g, "ops.income", "[]"), c.name() + ": one Operation per Turn");
            rpc(g, "events.endTurn", "[]");
            assertNotEquals(first, g.current, c.name());
            // The second player researches in a module deck where there is one (a research auction is a pending decision).
            String deck = c.m2() ? "bernal" : c.m1() ? "gw" : "thruster";
            int handBefore = g.players.get(g.current).hand.size();
            rpc(g, "ops.startAuction", "[\"" + deck + "\"]");
            assertEquals("auction", g.pending.type, c.name());
            rpc(g, "ops.resolveAuction", "[{\"" + g.current + "\": 0}, null]");
            assertNull(g.pending, c.name());
            assertTrue(g.players.get(g.current).hand.size() >= handBefore + 1, c.name() + ": the card won (a core game may add a bonus support, I2g)");
            // With Module 2 the new Bernal can be boosted at once; a Module 1 GW thruster enters the map only by ET production.
            if (c.m2()) {
                Player p = g.players.get(g.current);
                p.aquas = 30;
                g.turn.op = null;
                int bi = -1;
                for (int i = 0; i < p.hand.size(); i++) if (com.hf4all.game.data.GameData.get().cards.deckOf(p.hand.get(i)).equals("bernal")) bi = i;
                rpc(g, "ops.boost", "[[{\"handIdx\": " + bi + ", \"orient\": null}], null]");
                assertTrue(p.stacks.kalpana != null || p.stacks.stanford != null, c.name() + ": a Bernal Stack");
            } else if (c.m1()) {
                Player p = g.players.get(g.current);
                p.aquas = 30;
                g.turn.op = null;
                int gi = -1;
                for (int i = 0; i < p.hand.size(); i++) if (Operations.entersViaEt(p.hand.get(i))) gi = i;
                assertTrue(refused(g, "ops.boost", "[[{\"handIdx\": " + gi + ", \"orient\": null}], null]").contains("ET production"), c.name());
            }
        }
    }
}
