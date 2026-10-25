package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.Rules;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Site;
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

/** Module 0 - Politics, part 1: assembly setup, adjacency, faction / Colonist ideologies, cubes in use and the vote tally. */
class PoliticsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** A Module 0 game of the given Crew cards (face 0), named P0, P1... */
    private static GameState game(String... crews) {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (int i = 0; i < crews.length; i++) ps.add(new StateOps.PlayerConfig("P" + i, crews[i], 0));
        return StateOps.newGame(5, 4, ps, List.of("m0"));
    }

    private static void rpc(GameState g, String name, String json) { Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    private static void add(GameState g, int pi, String ideology, int n) { for (int i = 0; i < n; i++) Politics.addDelegate(g, pi, ideology); }

    private static void clear(GameState g) { for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0); }

    @Test
    void setupPutsTheStarInCentristAndOneDelegateInEachFactionIdeology() {
        GameState g = game("CW", "CY", "CP");
        assertEquals("centrist", g.assembly.law);
        assertEquals(List.of("freedom", "honor", "unity", "authority", "equality", "individuality", "centrist"), List.copyOf(g.assembly.delegates.keySet()));
        for (int i = 0; i < 3; i++) {
            String own = Politics.factionIdeology(g.players.get(i));
            assertNotNull(own, g.players.get(i).color);
            assertEquals(1, Politics.delegates(g, i));
            assertEquals(1, Politics.count(g, own, i));
        }
        assertEquals(0, Politics.count(g, "centrist"));
        assertEquals(0, g.assembly.legacy.values().stream().mapToInt(Integer::intValue).sum());
        assertNull(g.pending, "no tally at setup");
    }

    @Test
    void everyPlayerColourAndColonistCubeMapsToItsIdeology() {
        assertEquals("freedom", Politics.ideologyOfColor("red"));
        assertEquals("honor", Politics.ideologyOfColor("white"));
        assertEquals("unity", Politics.ideologyOfColor("yellow"));
        assertEquals("authority", Politics.ideologyOfColor("purple"));
        assertEquals("equality", Politics.ideologyOfColor("green"));
        assertEquals("individuality", Politics.ideologyOfColor("gray"));
        assertNull(Politics.ideologyOfColor("blue"));
        assertEquals("freedom", Politics.colonistIdeology("magenta cube"));
        assertEquals("honor", Politics.colonistIdeology("black cube"));
        assertEquals("unity", Politics.colonistIdeology("yellow cube"));
        assertEquals("authority", Politics.colonistIdeology("lilac cube"));
        assertEquals("equality", Politics.colonistIdeology("pale-green cube"));
        assertEquals("individuality", Politics.colonistIdeology("grey cube"));
        assertNull(Politics.colonistIdeology(null));
        // every Colonist card of the data resolves, and each Crew colour of the game is an Ideology
        CardDb db = GameData.get().cards;
        int seen = 0;
        for (CardDb.CardDef c : db.deck(CardDb.COLONIST_DECK)) {
            for (CardDb.CardSide side : new CardDb.CardSide[] {c.w, c.b}) {
                if (side == null) continue;
                if (Boolean.TRUE.equals(side.robot)) { assertNull(side.ideology, c.id + ": a Robot has no ideology"); continue; }
                assertNotNull(Politics.colonistIdeology(side.ideology), c.id + " " + side.ideology);
                seen++;
            }
        }
        assertTrue(seen > 0);
        for (CardDb.Crew crew : db.crews()) assertNotNull(Politics.ideologyOfColor(crew.color), crew.color);
    }

    @Test
    void ideologyDataHasSixDistinctDiceAndTheRingAdjacency() {
        Rules r = GameData.get().rules;
        assertEquals(7, r.ideologies.size());
        assertEquals(List.of(1, 2, 3, 4, 5, 6), r.ideologies.stream().filter(i -> i.die() != null).map(Rules.Ideology::die).sorted().toList());
        assertNull(r.ideology("centrist").die());
        List<String> ring = List.of("freedom", "honor", "unity", "authority", "equality", "individuality");
        for (int i = 0; i < 6; i++) {
            String a = ring.get(i), b = ring.get((i + 1) % 6), far = ring.get((i + 3) % 6);
            assertTrue(Politics.adjacent(a, b) && Politics.adjacent(b, a), a + "-" + b);
            assertTrue(Politics.adjacent(a, "centrist") && Politics.adjacent("centrist", a), a);
            assertFalse(Politics.adjacent(a, far), a + " is not next to " + far);
            assertFalse(Politics.adjacent(a, a));
            assertEquals(3, r.ideology(a).adj().size());
        }
        assertEquals(6, r.ideology("centrist").adj().size());
        assertEquals("Mishap Insurance", r.ideology("centrist").lawName());
        assertEquals("Free Trade Act", r.ideology("freedom").lawName());
    }

    @Test
    void movingADelegateNeedsAnAdjacentIdeology() {
        GameState g = game("CW", "CY");
        Politics.moveDelegate(g, 0, "honor", "centrist");
        assertEquals(1, Politics.count(g, "centrist", 0));
        assertThrows(RuleError.class, () -> Politics.moveDelegate(g, 0, "centrist", "centrist"));
        Politics.moveDelegate(g, 0, "centrist", "freedom");
        assertThrows(RuleError.class, () -> Politics.moveDelegate(g, 0, "freedom", "unity"), "freedom and unity are not neighbours");
        assertThrows(RuleError.class, () -> Politics.moveDelegate(g, 0, "unity", "honor"), "no delegate there");
    }

    @Test
    void cubesInUseCountFactoriesDelegatesAndTheSunspotCube() {
        GameState g = game("CW", "CY");
        int first = g.firstPlayer, other = 1 - first;
        assertEquals(2, Politics.cubesInUse(g, first), "1 delegate + the Sunspot Cube");
        assertEquals(1, Politics.cubesInUse(g, other));
        add(g, first, "unity", 3);
        assertEquals(5, Politics.cubesInUse(g, first));
        assertEquals(2, Politics.cubesFree(g, first));
        Site s = StateOps.site(g, "333");
        s.claim = other;
        s.factory = true;
        assertEquals(2, Politics.cubesInUse(g, other));
        assertEquals(StateOps.smallCubesInUse(g, other) + Politics.delegates(g, other), Politics.cubesInUse(g, other));
        g.firstPlayer = other;
        assertEquals(3, Politics.cubesInUse(g, other), "the Sunspot Cube moves with the 1st Player");
        assertEquals(3, ViewModel.of(g).politics.cubesInUse().get(other));
        assertEquals(7, ViewModel.of(g).politics.limit());
    }

    @Test
    void aSingleLeaderTakesTheStarAtOnce() {
        GameState g = game("CW", "CY");
        // setup: 1 delegate each in honor / unity, the star in centrist: a tally now ties honor and unity
        Politics.tally(g);
        assertEquals(List.of("honor", "unity"), g.pending.stacks, "tied for the most: the active player chooses");
        g.pending = null;
        add(g, 0, "unity", 1);   // unity 2 > honor 1
        Politics.tally(g);
        assertNull(g.pending);
        assertEquals("unity", g.assembly.law);
        assertTrue(Politics.lawActive(g, "unity"));
        assertFalse(Politics.lawActive(g, "honor"));
        assertEquals(List.of("unity"), Politics.activeLaws(g));
        g.anarchy = true;
        assertFalse(Politics.lawActive(g, "unity"), "no Laws in force during Anarchy");
        assertEquals(List.of(), Politics.activeLaws(g));
    }

    @Test
    void theStarStaysWhileItIsAlone() {
        GameState g = game("CW", "CY");
        clear(g);
        g.assembly.law = "honor";
        add(g, 0, "honor", 2);
        add(g, 1, "unity", 1);
        Politics.tally(g);
        assertEquals("honor", g.assembly.law);
        assertNull(g.pending);
        // no delegates at all: nothing to tally
        clear(g);
        Politics.tally(g);
        assertEquals("honor", g.assembly.law);
        assertNull(g.pending);
    }

    @Test
    void aTieWithTheCurrentIdeologyLetsTheStarStayOrMove() {
        GameState g = game("CW", "CY");
        clear(g);
        g.assembly.law = "honor";
        add(g, 0, "honor", 2);
        add(g, 1, "unity", 2);
        Politics.tally(g);
        assertEquals("politicsTally", g.pending.type);
        assertEquals(List.of(g.current), g.pending.queue);
        assertEquals(List.of("honor", "unity"), g.pending.stacks);
        assertEquals("honor", g.assembly.law, "unchanged until the choice");
        assertTrue(ViewModel.of(g).ops.get("auction").why().contains("pending"), "play is blocked");
        assertThrows(RuleError.class, () -> rpc(g, "politics.resolveTally", "[\"freedom\"]"), "only a tied Ideology");
        rpc(g, "politics.resolveTally", "[\"honor\"]");
        assertNull(g.pending);
        assertEquals("honor", g.assembly.law);
        // the same tie, now moving
        Politics.tally(g);
        rpc(g, "politics.resolveTally", "[\"unity\"]");
        assertEquals("unity", g.assembly.law);
        assertThrows(RuleError.class, () -> rpc(g, "politics.resolveTally", "[\"unity\"]"), "nothing pending any more");
    }

    @Test
    void severalLeadersOtherThanTheCurrentOneForceAMove() {
        GameState g = game("CW", "CY", "CP");
        clear(g);
        g.assembly.law = "centrist";
        add(g, 0, "freedom", 2);
        add(g, 1, "equality", 2);
        add(g, 2, "centrist", 1);
        Politics.tally(g);
        assertEquals(List.of("freedom", "equality"), g.pending.stacks, "the star may not stay in centrist");
        assertThrows(RuleError.class, () -> Politics.resolveTally(g, "centrist"));
        Politics.resolveTally(g, "equality");
        assertEquals("equality", g.assembly.law);
        assertTrue(g.log.get(g.log.size() - 1).text.contains("Research Grants"));
    }

    @Test
    void theTallyCountsLegacyDisksOnlyInTheFinalVote() {
        GameState g = game("CW", "CY");
        clear(g);
        g.assembly.law = "honor";
        add(g, 0, "honor", 1);
        g.assembly.legacy.put("freedom", 2);
        Politics.tally(g);
        assertEquals("honor", g.assembly.law, "legacy disks are no votes in an ordinary tally");
        Politics.tally(g, 1, true);
        assertEquals("freedom", g.assembly.law, "the final vote counts them");
    }

    @Test
    void theInternalPrimitivesWorkThroughRpc() {
        GameState g = game("CW", "CY");
        rpc(g, "politics.addDelegate", "[0, \"authority\"]");
        assertEquals(1, Politics.count(g, "authority", 0));
        rpc(g, "politics.moveDelegate", "[0, \"authority\", \"unity\"]");
        assertEquals(1, Politics.count(g, "unity", 0));
        rpc(g, "politics.removeDelegate", "[0, \"unity\"]");
        assertEquals(0, Politics.count(g, "unity", 0));
        assertThrows(RuleError.class, () -> rpc(g, "politics.removeDelegate", "[0, \"unity\"]"));
    }

    @Test
    void aGameWithoutModule0RefusesPoliticsAndKeepsNoState() {
        GameState g = StateOps.newGame(5, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m1"));
        assertNull(g.assembly);
        Politics.tally(g);
        assertNull(g.pending);
        assertNull(Politics.law(g));
        assertFalse(Politics.lawActive(g, "centrist"));
        assertEquals(0, Politics.delegates(g, 0));
        assertThrows(RuleError.class, () -> Politics.addDelegate(g, 0, "unity"));
    }
}
