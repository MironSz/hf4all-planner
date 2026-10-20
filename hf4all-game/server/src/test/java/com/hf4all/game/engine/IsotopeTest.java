package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.LogEntry;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Module 1 isotope fuel and GW/TW thrusters (1C, 1C1-1C3, F4): gold FTs, fuel grades and mixing, the
 * iso-standard, isotope factory refuel and the additive refuel count, the GW afterburn "+X", no
 * movement-modifying supports, TW Synodic Comets, Colliding FRC's two reactors.
 */
class IsotopeTest {

    private static final String GW_VISTA = "M1W159";       // H, GW: pulsed generator, 2 Therms; 9 -1/4, +3 afterburn
    private static final String GW_CROSSFIRE = "M1W160";   // D, GW: pulsed generator; TW Crossfire 3 - 0, +9 afterburn
    private static final String GW_DIPOLE = "M1W158";      // V, GW: 1 Therm; 2 - 0, +4 afterburn; TW Dusty Plasma 2 - 0, +9, 3 Therms
    private static final String GW_FRC = "M1W161";         // H, GW; TW Colliding FRC: generator + two reactors
    private static final String FREIGHTER = "M1F163";      // spec ANY
    private static final String ADDUCTOR = "CG111:b";      // pulsed + electric generator, no supports
    private static final String ZPINCH = "CG108:b";        // pulsed generator, +4 thrust support, 1 Therm
    private static final String FUSOR = "CX082:b";         // reactor: stationary + burst, no supports
    private static final String ULTRACOLD = "CX083:b";     // reactor: exotic + burst, no supports
    private static final String SANTA_CLAUS = "CF073:b";   // DIVINING NUBOTS: -1 ISRU
    private static final String SCAVENGER = "CF076:b";     // SCAVENGING
    private static final String BUBBLE = "CD092";          // radiator: 2 Therms heavy
    private static final String HEAT_PIPE = "CD093";       // radiator: 3 Therms heavy
    private static final String VASIMR = "CT047";          // water thruster, pulsed generator
    private static final String SOLAR_MOTH = "CT048";      // Solar-Powered, 3 - 4, afterburn 2 steps
    private static final String LEO = "90";

    private int uid = 7000;

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameMap map() { return GameData.get().map; }

    private static GameState game(List<String> modules) {
        return StateOps.newGame(11, 4, List.of(
                new StateOps.PlayerConfig("A", "CW", 1),
                new StateOps.PlayerConfig("B", "CY", 0),
                new StateOps.PlayerConfig("C", "CP", 0)), modules);
    }

    private static GameState m1() { return game(List.of("m1")); }

    private CardInst card(String spec) {
        String[] parts = spec.split(":");
        String id = parts[0];
        String side = parts.length > 1 ? parts[1] : (GameData.get().cards.def(id).w != null ? "w" : "b");
        CardInst c = CardInst.patent(id, side, uid++);
        if ("radiator".equals(GameData.get().cards.deckOf(id))) c.orient = "heavy";
        return c;
    }

    private Stack stack(GameState g, String key, String node, String... cards) {
        Player p = g.players.get(g.current);
        Stack s = Stack.at(node);
        for (String id : cards) s.cards.add(card(id));
        p.stacks.set(key, s);
        if (key.equals("rocket")) StateOps.syncRocketDry(p);
        return s;
    }

    private static String site(Predicate<GameMap.Node> f) {
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && f.test(n)) return n.id;
        throw new AssertionError("no such Site");
    }

    private static String siteOfSpec(String spec) { return site(n -> spec.equals(n.spec) && !n.z.equals("neptune")); }

    private static boolean logged(GameState g, String text) {
        for (LogEntry e : g.log) if (e.text.contains(text)) return true;
        return false;
    }

    /** The Fuel on the strip in masses (Wet Mass minus Dry Mass). */
    private static int fuelMass(Stack r) { return FuelTrack.stepToPos(r.fuel.wet).mass() - r.fuel.dry; }

    private static int indexOf(Stack s, String id) {
        for (int i = 0; i < s.cards.size(); i++) if (id.equals(s.cards.get(i).id)) return i;
        throw new AssertionError("no " + id);
    }

    private static Movement.Part part(Movement.Plan pl, String prefix) {
        return pl.parts.stream().filter(x -> x.label.startsWith(prefix)).findFirst().orElse(null);
    }

    /** The index of an option in the current list (the list is rebuilt on every call, so compare by content). */
    private static int refuelIdx(GameState g, Operations.RefuelOpt o) {
        List<Operations.RefuelOpt> all = Operations.refuelOptions(g);
        for (int i = 0; i < all.size(); i++) {
            Operations.RefuelOpt x = all.get(i);
            if (x.kind.equals(o.kind) && java.util.Objects.equals(x.grade, o.grade) && x.node.equals(o.node) && java.util.Objects.equals(x.key, o.key)) return i;
        }
        throw new AssertionError("option gone");
    }

    private static Operations.RefuelOpt refuelOpt(GameState g, String kind, String grade) {
        return Operations.refuelOptions(g).stream().filter(o -> o.kind.equals(kind) && java.util.Objects.equals(o.grade, grade)).findFirst().orElse(null);
    }

    /* ---------------------------------------------------------------- gold FTs: cargo, fuel, jettison */

    @Test
    void goldFtsAreCargoWithMassAndTravelBetweenStacks() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        String node = siteOfSpec("H");
        Stack r = stack(g, "rocket", node, GW_DIPOLE + ":b", BUBBLE);
        r.fts = 2;
        r.setIsoFts(3);
        stack(g, "out1", node, SCAVENGER);
        int cards = 4 + 1;
        assertEquals(cards + 5, StateOps.cargoMass(p, "rocket"), "each gold FT has Mass 1 (F2)");
        StateOps.syncRocketDry(p);
        assertEquals(cards + 5, r.fuel.dry);

        Actions.transfer(g, "rocket", "out1", List.of(), 1, 2);
        assertEquals(1, r.ftsOr0());
        assertEquals(1, r.isoFtsOr0());
        assertEquals(1, p.stacks.out1.ftsOr0());
        assertEquals(2, p.stacks.out1.isoFtsOr0());
        assertEquals(cards + 2, r.fuel.dry, "the Dry Mass chit follows the cargo");
        assertThrows(RuleError.class, () -> Actions.transfer(g, "rocket", "out1", List.of(), 0, 2), "only 1 gold FT left");
    }

    @Test
    void goldFtsCannotBeKeptInLeo() {
        GameState g = m1();
        Stack r = stack(g, "rocket", LEO, GW_DIPOLE + ":b");
        r.setIsoFts(2);
        RuleError e = assertThrows(RuleError.class, () -> Actions.transfer(g, "rocket", "leo", List.of(), 0, 1));
        assertTrue(e.getMessage().contains("LEO"), e.getMessage());
        assertEquals(2, r.isoFtsOr0());
    }

    @Test
    void goldFtsLoadAsIsotopeFuelAndMixDown() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        String node = siteOfSpec("H");
        Stack r = stack(g, "rocket", node, GW_DIPOLE + ":b", BUBBLE);
        Stack out = stack(g, "out1", node, SCAVENGER);
        out.fts = 4;
        out.setIsoFts(6);

        Actions.loadFuel(g, "out1", 2, "isotope");
        assertEquals("isotope", r.fuel.grade);
        assertEquals(2, fuelMass(r));
        assertEquals(4, out.isoFtsOr0());
        Actions.loadFuel(g, "out1", 1, "isotope");
        assertEquals("isotope", r.fuel.grade, "gold into gold stays gold");

        Actions.loadFuel(g, "out1", 1, "water");
        assertEquals("water", r.fuel.grade, "water into isotope Fuel: all Fuel becomes water (F4d)");
        assertTrue(logged(g, "Fuel mixing"));
        assertEquals(3, out.ftsOr0());
        assertEquals(3, out.isoFtsOr0());

        Actions.loadFuel(g, "out1", 1, "isotope");
        assertEquals("water", r.fuel.grade, "gold into water Fuel: also water");
        assertFalse(FuelTrack.gradeOk("isotope", r.fuel.grade), "an Isotope thruster cannot burn water (F4c)");

        // An empty tank takes the grade of what is loaded: no mixing.
        Actions.jettisonFuel(g, FuelTrack.fuelSteps(r.fuel));
        assertEquals(0, FuelTrack.fuelSteps(r.fuel));
        Actions.loadFuel(g, "out1", 1, "isotope");
        assertEquals("isotope", r.fuel.grade);
        assertThrows(RuleError.class, () -> Actions.loadFuel(g, "out1", 9, "isotope"));
        assertThrows(RuleError.class, () -> Actions.loadFuel(g, "out1", 1, "dirt"));
    }

    @Test
    void cargoGoldFtsBecomeFuelAndBack() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        Stack r = stack(g, "rocket", siteOfSpec("H"), GW_DIPOLE + ":b", BUBBLE);
        r.setIsoFts(3);
        r.fts = 1;
        StateOps.syncRocketDry(p);
        int dry = r.fuel.dry;

        Actions.ftToFuel(g, 2, "isotope");
        assertEquals("isotope", r.fuel.grade);
        assertEquals(1, r.isoFtsOr0());
        assertEquals(dry - 2, r.fuel.dry);
        assertEquals(2, fuelMass(r));

        Actions.fuelToFt(g, 1);
        assertEquals(2, r.isoFtsOr0(), "isotope Fuel gives gold FTs (G2b)");
        assertEquals(1, r.ftsOr0());

        Actions.ftToFuel(g, 1);
        assertEquals("water", r.fuel.grade, "a blue FT joins isotope Fuel: the Fuel becomes water (F4d)");

        Actions.jettisonFts(g, "rocket", 1, "isotope");
        assertEquals(1, r.isoFtsOr0());
        assertThrows(RuleError.class, () -> Actions.jettisonFts(g, "rocket", 2, "isotope"));
    }

    @Test
    void dirtFuelStillCannotBeChangedIntoFts() {
        GameState g = m1();
        Stack r = stack(g, "rocket", siteOfSpec("H"), GW_DIPOLE + ":b");
        FuelTrack.addFuel(r.fuel, 2, "dirt");
        assertThrows(RuleError.class, () -> Actions.fuelToFt(g, 1));
    }

    @Test
    void anEmptiedStackLosesItsGoldFtsToo() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        Stack s = stack(g, "out1", siteOfSpec("H"), SCAVENGER);
        s.setIsoFts(2);
        Actions.decommission(g, p.idx, "out1", 0, Actions.Decom.of(true, false, "test"));
        assertNull(s.isoFts);
        assertTrue(logged(g, "2 isotope FTs are lost with the stack"));
    }

    @Test
    void aStackHoldingOnlyGoldFtsStillExists() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        Stack s = stack(g, "out1", siteOfSpec("H"));
        s.setIsoFts(2);
        StateOps.cleanupStacks(g, p);
        assertNotNull(p.stacks.out1);
        s.setIsoFts(0);
        StateOps.cleanupStacks(g, p);
        assertNull(p.stacks.out1);
    }

    /* ---------------------------------------------------------------- the iso-standard */

    @Test
    void etProducingAGwThrusterSetsTheIsoStandardAndLosingItKeepsIt() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        String hNode = siteOfSpec("H"), dNode = siteOfSpec("D");
        for (String n : List.of(hNode, dNode)) {
            Site s = StateOps.site(g, n);
            s.claim = p.idx;
            s.factory = true;
        }
        assertNull(p.isoStd);
        p.hand.add(GW_VISTA);
        Operations.etProduce(g, hNode, p.hand.indexOf(GW_VISTA), "new", null, null);
        assertEquals("H", p.isoStd, "VISTA is an H card");
        assertTrue(logged(g, "iso-standard: H (Helium-3)"));

        // Gold FTs the player holds stay when the card is lost, and count as the new type later.
        Stack out = p.stacks.out1;
        out.setIsoFts(2);
        Actions.decommission(g, p.idx, "out1", indexOf(out, GW_VISTA), Actions.Decom.of(false, false, "test"));
        assertEquals("H", p.isoStd, "the standard survives the loss of the card");
        assertEquals(2, p.stacks.out1.isoFtsOr0());
        p.hand.remove(GW_VISTA); // sold on the Free Market

        g.turn.op = null;
        p.hand.add(GW_CROSSFIRE);
        Operations.etProduce(g, dNode, p.hand.indexOf(GW_CROSSFIRE), "new", null, null);
        assertEquals("D", p.isoStd, "a new GW thruster after losing the old one changes the standard");
        assertEquals(2, p.stacks.out1.isoFtsOr0(), "the gold FTs held count as the new type");
        assertTrue(logged(g, "changes their iso-standard"));
    }

    @Test
    void aFreighterIsProducedAtAnyFactoryAndSetsNoIsoStandard() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        String node = siteOfSpec("H");
        Site s = StateOps.site(g, node);
        s.claim = p.idx;
        s.factory = true;
        p.hand.add(FREIGHTER);
        assertTrue(Operations.etOptions(g).stream().anyMatch(o -> o.node.equals(node) && o.cards.stream().anyMatch(c -> c.cid.equals(FREIGHTER))), "Freighter spec ANY");
        Operations.etProduce(g, node, p.hand.indexOf(FREIGHTER), "new", null, null);
        assertEquals(FREIGHTER, p.stacks.out1.cards.get(0).id);
        assertEquals("b", p.stacks.out1.cards.get(0).side);
        assertNull(p.isoStd);
    }

    @Test
    void aGwThrusterReceivedInADealSetsTheIsoStandard() {
        GameState g = m1();
        Player a = g.players.get(g.current), b = g.players.get((g.current + 1) % 3);
        String node = siteOfSpec("S");
        Stack out = stack(g, "out1", node, GW_DIPOLE + ":b");
        out.setIsoFts(2);
        g.players.get(b.idx).stacks.out1 = Stack.at(node);
        Negotiation.giveStackItems(g, a.idx, "out1", List.of(0), 0, b.idx, "out1", 2);
        assertEquals("V", b.isoStd, "Dipole is a V card");
        assertEquals(2, b.stacks.out1.isoFtsOr0());
        assertNull(a.stacks.out1, "the emptied Outpost left the map");
    }

    /* ---------------------------------------------------------------- isotope factory refuel */

    @Test
    void isotopeFactoryRefuelNeedsTheIsoStandardSiteType() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        p.privilege = "none";
        String hNode = siteOfSpec("H"), cNode = siteOfSpec("C");
        for (String n : List.of(hNode, cNode)) {
            Site s = StateOps.site(g, n);
            s.claim = p.idx;
            s.factory = true;
        }
        Stack out = stack(g, "out1", hNode, SANTA_CLAUS);
        stack(g, "out2", cNode, SANTA_CLAUS);
        assertNull(refuelOpt(g, "factory", "isotope"), "no iso-standard: no isotope FTs (1C-b)");
        assertEquals(7, refuelOpt(g, "factory", null).fts);

        p.isoStd = "H";
        Operations.RefuelOpt o = refuelOpt(g, "factory", "isotope");
        assertNotNull(o);
        assertEquals(hNode, o.node, "only the H Factory gives H isotope");
        assertEquals(1, o.fts, "1 isotope FT per factory refuel (1C1a)");
        assertNull(o.refuels);
        assertTrue(o.label.contains("1 isotope FT"), o.label);
        assertEquals(2, Operations.refuelOptions(g).stream().filter(x -> "factory".equals(x.kind) && x.grade == null).count(), "water refuel stays at both Factories");
        assertEquals(1, Operations.refuelOptions(g).stream().filter(x -> "isotope".equals(x.grade)).count());

        Operations.refuel(g, refuelIdx(g, o), "out1", false, null);
        assertEquals(1, out.isoFtsOr0());
        assertEquals(0, out.ftsOr0());
        assertTrue(logged(g, "1 isotope FT into"));
    }

    @Test
    void isotopeRefuelAtAnOpponentsFactoryNeedsPermission() {
        GameState g = m1();
        Player p = g.players.get(g.current), owner = g.players.get((g.current + 1) % 3);
        p.isoStd = "H";
        p.privilege = "none";
        String node = siteOfSpec("H");
        Site s = StateOps.site(g, node);
        s.claim = owner.idx;
        s.factory = true;
        stack(g, "out1", node, SANTA_CLAUS);
        Operations.RefuelOpt o = refuelOpt(g, "factory", "isotope");
        assertEquals(Integer.valueOf(owner.idx), o.owner);
        int i = refuelIdx(g, o);
        assertThrows(RuleError.class, () -> Operations.refuel(g, i, "out1", false, null));
        Operations.refuel(g, i, "out1", false, "permission");
        assertEquals(1, p.stacks.out1.isoFtsOr0());
    }

    @Test
    void isotopeRefuelCanFeedANewOutpostAtAFactoryWithoutAStack() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        p.isoStd = "V";
        String node = siteOfSpec("V");
        Site s = StateOps.site(g, node);
        s.claim = p.idx;
        s.factory = true;
        Operations.RefuelOpt o = refuelOpt(g, "factory", "isotope");
        assertNotNull(o);
        assertNull(o.key);
        Operations.refuel(g, refuelIdx(g, o), "new", false, null);
        assertEquals(1, p.stacks.out1.isoFtsOr0());
    }

    @Test
    void scavengingIsOneMoreRefuelOfIsotopeToo() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        p.privilege = "none";
        p.isoStd = "H";
        String node = siteOfSpec("H");
        Site s = StateOps.site(g, node);
        s.claim = p.idx;
        s.factory = true;
        Stack out = stack(g, "out1", node, SCAVENGER);
        assertEquals(14, refuelOpt(g, "factory", null).fts);
        Operations.RefuelOpt o = refuelOpt(g, "factory", "isotope");
        assertEquals(2, o.fts, "two refuels of 1 isotope FT");
        assertEquals(Integer.valueOf(2), o.refuels);
        assertTrue(o.label.contains("2 refuels: Scavenging"), o.label);
        Operations.refuel(g, refuelIdx(g, o), "out1", false, null);
        assertEquals(2, out.isoFtsOr0());
    }

    @Test
    void refuelModifiersAreAdditive() {
        // User ruling 2026-10-20: every "doubles the refuel" effect is one more refuel, not a x2:
        // Dharma (ISRU x2) + Scavenging = 3 refuels, not 4.
        assertEquals(1, Operations.refuelCount(List.of()));
        assertEquals(3, Operations.refuelCount(List.of("Dharma", "Scavenging")));

        GameState g = game(null);
        Player p = g.players.get(g.current);
        p.privilege = "dharmaRefuel";
        String node = site(n -> n.water >= 3 && !Operations.isAerostat(n.id) && !n.z.equals("neptune") && !Operations.isLuna(n.id));
        CardInst crew = p.stacks.leo.cards.stream().filter(c -> c.crew != null).findFirst().orElseThrow();
        p.stacks.leo.cards.remove(crew);
        crew.glory = "mars";
        Stack out = Stack.at(node);
        out.cards.add(crew);
        out.cards.add(card(SANTA_CLAUS));
        p.stacks.out1 = out;

        Operations.RefuelOpt one = refuelOpt(g, "isru", null);
        assertNotNull(one, "the Crew refuels with ISRU 4 - 1 (Divining Nubots) at hydration " + map().node(node).water);
        int per = 1 + map().node(node).water - 3;
        assertEquals(2 * per, one.fts, "Dharma alone: 2 refuels");
        assertEquals(Integer.valueOf(2), one.refuels);

        out.cards.add(card(SCAVENGER));
        Operations.RefuelOpt three = refuelOpt(g, "isru", null);
        assertEquals(3 * per, three.fts, "Dharma + Scavenging: 3 refuels, not 4");
        assertEquals(Integer.valueOf(3), three.refuels);
        assertTrue(three.label.contains("3 refuels: Dharma, Scavenging"), three.label);
    }

    /* ---------------------------------------------------------------- the GW afterburn, no J5d, zero fuel */

    @Test
    void gwAfterburnGivesItsXInsteadOfPlusOne() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        Stack r = stack(g, "rocket", LEO, GW_DIPOLE + ":b", BUBBLE);
        FuelTrack.addFuel(r.fuel, 3, "isotope");
        Movement.Plan no = Movement.plan(g, 0, false, null), ab = Movement.plan(g, 0, true, null);
        assertTrue(no.ok, no.reason);
        assertTrue(ab.ok, ab.reason);
        assertTrue(no.canAfterburn);
        assertEquals(Integer.valueOf(4), no.afterburnGain, "the preview names the gain with or without the afterburn");
        assertEquals(Integer.valueOf(4), ab.afterburnGain);
        assertEquals(4, part(ab, "Afterburn").value);
        assertEquals(ab.parts.stream().mapToInt(x -> x.value).sum(), ab.net);
        assertEquals(4, ab.engine.afterburnThrustGain());
        assertEquals(1, ab.engine.afterburnFuelCost(), "one fuel step");

        int steps = FuelTrack.fuelSteps(r.fuel);
        Movement.start(g, 0, true, null);
        assertEquals(steps - 1, FuelTrack.fuelSteps(r.fuel), "the afterburn burnt one step");
        assertEquals(Integer.valueOf(4), g.move.afterburnGain);
        assertEquals(ab.net, g.move.net);
    }

    @Test
    void anMwAfterburnStaysPlusOneAndKeepsTheWireFormat() {
        GameState g = game(null);
        Stack r = stack(g, "rocket", LEO, SOLAR_MOTH);
        FuelTrack.addFuel(r.fuel, 4, "water");
        Movement.Plan ab = Movement.plan(g, 0, true, null);
        assertEquals(1, part(ab, "Afterburn").value);
        assertNull(ab.afterburnGain);
        assertNull(ab.twSynodic);
        Movement.start(g, 0, true, null);
        assertNull(g.move.afterburnGain, "an MW move keeps the wire format");
    }

    @Test
    void gwAfterburnAddsItsGainToTheSolarOberthBonus() {
        // The Solar Oberth bonus is the base thrust plus the afterburn's gain (H8e): 2 + 4 for the Dipole.
        int[] found = {0};
        for (GameMap.Node b : map().nodes().values()) {
            if (!b.oberth || found[0] == 2) continue;
            for (GameMap.Route out : map().routes(b.id)) {
                String x = out.to;
                if (map().node(x).isSite() || map().routes(x).stream().noneMatch(rt -> rt.to.equals(b.id))) continue;
                Movement.MoveOption with = oberthOption(x, b.id, true), without = oberthOption(x, b.id, false);
                if (with == null || without == null || !with.legal || !without.legal) continue;
                assertTrue(with.flags.contains("Solar Oberth: +6 Bonus Burns"), with.flags.toString());
                assertTrue(without.flags.contains("Solar Oberth: +2 Bonus Burns"), without.flags.toString());
                assertEquals(with.next.bonus - without.next.bonus, 4, "the gain is +4 on top of the base thrust");
                found[0] = 2;
                break;
            }
        }
        assertEquals(2, found[0], "a Solar Oberth Space reachable by a GW thruster");
    }

    private Movement.MoveOption oberthOption(String from, String to, boolean afterburn) {
        GameState g = m1();
        Stack r = stack(g, "rocket", from, GW_DIPOLE + ":b", BUBBLE);
        FuelTrack.addFuel(r.fuel, 2, "isotope");
        try {
            Movement.start(g, 0, afterburn, null);
        } catch (RuleError e) {
            return null;
        }
        for (Movement.MoveOption o : Movement.options(g)) if (o.to.equals(to)) return o;
        return null;
    }

    @Test
    void movementModifyingSupportsAreIgnoredByAGwThruster() {
        GameState g = m1();
        stack(g, "rocket", LEO, GW_CROSSFIRE + ":b", ZPINCH, BUBBLE);
        Movement.Plan gw = Movement.plan(g, 0, false, null);
        assertTrue(gw.ok, gw.reason);
        assertNull(part(gw, "Support:"), "J5d does not apply to a GW/TW thruster (1C-a)");
        assertEquals(1.0 / 10, gw.fuelCons, 1e-9);

        stack(g, "rocket", LEO, VASIMR, ZPINCH, BUBBLE);
        Movement.Plan mw = Movement.plan(g, 0, false, null);
        assertTrue(mw.ok, mw.reason);
        assertEquals(4, part(mw, "Support:").value, "the same support counts for an MW thruster");
    }

    @Test
    void aTwThrusterBurnsNoFuelButItsAfterburnStillCostsAStep() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        Stack r = stack(g, "rocket", LEO, GW_CROSSFIRE + ":p", ADDUCTOR, BUBBLE);
        assertEquals("p", r.cards.get(0).side);
        assertEquals(0, FuelTrack.fuelSteps(r.fuel), "no Fuel at all");
        Movement.Plan pl = Movement.plan(g, 0, false, null);
        assertTrue(pl.ok, pl.reason);
        assertEquals(0, pl.fuelCons, 1e-9);
        assertTrue(pl.gradeOk, "a fuel consumption of 0 burns on anything");
        assertEquals(Boolean.TRUE, pl.twSynodic);
        Movement.start(g, 0, false, null);
        Movement.MoveOption o = Movement.options(g).stream().filter(x -> x.legal && x.burns == 1 && x.hazard == null && x.endsMove == null).findFirst().orElseThrow();
        assertEquals(0, o.fuel, 1e-9);
        Movement.step(g, o.to, new Movement.StepChoices());
        Movement.end(g);
        assertEquals(0, FuelTrack.fuelSteps(r.fuel));

        // With an afterburn it spends exactly its one step of gold Fuel: +9 net thrust.
        GameState g2 = m1();
        Stack r2 = stack(g2, "rocket", LEO, GW_CROSSFIRE + ":p", ADDUCTOR, BUBBLE);
        FuelTrack.addFuel(r2.fuel, 2, "isotope");
        int steps = FuelTrack.fuelSteps(r2.fuel);
        Movement.Plan ab = Movement.plan(g2, 0, true, null);
        assertEquals(Integer.valueOf(9), ab.afterburnGain);
        Movement.start(g2, 0, true, null);
        assertEquals(steps - 1, FuelTrack.fuelSteps(r2.fuel));
        assertThrows(RuleError.class, () -> Movement.cancel(g2), "the afterburn Fuel is spent");
    }

    @Test
    void anIsotopeThrusterOnWaterFuelSaysItNeedsGoldFuel() {
        GameState g = m1();
        Stack r = stack(g, "rocket", LEO, GW_DIPOLE + ":b", BUBBLE);
        FuelTrack.addFuel(r.fuel, 3, "water");
        Movement.Plan ab = Movement.plan(g, 0, true, null);
        assertFalse(ab.ok);
        assertTrue(ab.reason.contains("Isotope thruster needs gold Fuel"), ab.reason);
        // The Dipole burns nothing, VISTA does: its burns are refused on water.
        GameState g2 = m1();
        Stack r2 = stack(g2, "rocket", LEO, GW_VISTA + ":b", ADDUCTOR, BUBBLE);
        FuelTrack.addFuel(r2.fuel, 3, "water");
        Movement.start(g2, 0, false, null);
        List<Movement.MoveOption> opts = Movement.options(g2);
        assertTrue(opts.stream().noneMatch(x -> x.legal && x.burns > 0), "no burn is paid with water");
        assertTrue(opts.stream().anyMatch(x -> !x.legal && "an Isotope thruster needs gold Fuel (F4c)".equals(x.reason)));
    }

    /* ---------------------------------------------------------------- TW: Synodic Comets, Colliding FRC */

    @Test
    void aTwThrusterEntersAndExitsSynodicCometsInAnySeason() {
        String gate = null, outside = null;
        search:
        for (GameMap.Node s : map().nodes().values()) {
            if (map().synodic(s.id) == null) continue;
            for (GameMap.Route rt : map().routes(s.id)) {
                if (map().synodic(rt.to) == null && map().routes(rt.to).stream().anyMatch(back -> back.to.equals(s.id))) { gate = s.id; outside = rt.to; break search; }
            }
        }
        assertNotNull(gate, "a Synodic Comet Space with a neighbour outside it");
        String season = map().synodic(gate);
        int pos = -1;
        for (int i = 0; i < 12 && pos < 0; i++) if (!GameData.get().rules.seasonAt(i).equals(season)) pos = i;

        // Entering from outside.
        Movement.MoveOption gwIn = synodicOption(GW_DIPOLE + ":b", BUBBLE, outside, gate, pos);
        Movement.MoveOption twIn = synodicOption(GW_DIPOLE + ":p", HEAT_PIPE, outside, gate, pos);
        assertFalse(gwIn.legal);
        assertTrue(gwIn.reason.contains("synodic comet"), gwIn.reason);
        assertTrue(twIn.reason == null || !twIn.reason.contains("synodic"), String.valueOf(twIn.reason));
        // Leaving it.
        Movement.MoveOption gwOut = synodicOption(GW_DIPOLE + ":b", BUBBLE, gate, outside, pos);
        Movement.MoveOption twOut = synodicOption(GW_DIPOLE + ":p", HEAT_PIPE, gate, outside, pos);
        assertFalse(gwOut.legal);
        assertTrue(gwOut.reason.contains("synodic comet"), gwOut.reason);
        assertTrue(twOut.reason == null || !twOut.reason.contains("synodic"), String.valueOf(twOut.reason));
    }

    private Movement.MoveOption synodicOption(String thruster, String radiator, String from, String to, int cyclePos) {
        GameState g = m1();
        g.cyclePos = cyclePos;
        Stack r = stack(g, "rocket", from, thruster, radiator);
        FuelTrack.addFuel(r.fuel, 2, "isotope");
        Movement.start(g, 0, false, null);
        for (Movement.MoveOption o : Movement.options(g)) if (o.to.equals(to)) return o;
        throw new AssertionError("no route " + from + " -> " + to);
    }

    @Test
    void collidingFrcNeedsAGeneratorAndTwoDistinctReactors() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        Stack r = stack(g, "rocket", LEO, GW_FRC + ":p", ADDUCTOR, FUSOR, BUBBLE);
        Cards.Analysis one = Cards.analyze(r.cards, "earth");
        assertFalse(one.supported[0], "one reactor is not enough");
        assertTrue(one.reasons.get(0).get(0).contains("2 stationary/burst/exotic reactors"), one.reasons.get(0).toString());
        assertTrue(Cards.statusText(one, 0).contains("2 stationary/burst/exotic reactors"));

        r.cards.add(card(ULTRACOLD));
        StateOps.syncRocketDry(p);
        Cards.Analysis an = Cards.analyze(r.cards, "earth");
        assertTrue(an.supported[0], an.reasons.get(0).toString());

        // The engine builder asks for each of the three supports; the two reactors are different cards.
        Cards.ChainResult chain = Cards.chainSlots(an, 0, null, null);
        assertEquals(3, chain.slots.size());
        Cards.Slot r1 = chain.slots.get(1), r2 = chain.slots.get(2);
        assertEquals("0:reactor", r1.key);
        assertEquals("0:reactor2", r2.key);
        assertEquals("reactor", r2.type);
        assertNotNull(chain.slots.stream().filter(s -> s.type.equals("gen")).findFirst().orElse(null));
        assertEquals(2, chain.chain.stream().filter(j -> an.st.get(j).prov != null && an.st.get(j).prov.reactor != null).count());
        assertTrue(r1.pick >= 0 && r2.pick >= 0 && r1.pick != r2.pick);
        assertFalse(r2.options.contains(r1.pick), "the second reactor is another card");

        Cards.ChainResult same = Cards.chainSlots(an, 0, null, Map.of("0:reactor", 2, "0:reactor2", 2));
        assertTrue(same.slots.get(2).invalid, "one reactor cannot fill both slots");

        RuleError partial = assertThrows(RuleError.class, () -> Movement.saveEngine(g, 0, Map.of("0:gen", 1, "0:reactor", 2)));
        assertTrue(partial.getMessage().contains("Choose"), partial.getMessage());
        String id = Movement.saveEngine(g, 0, Map.of("0:gen", 1, "0:reactor", 2, "0:reactor2", 4));
        Movement.EngineView ev = Movement.engines(g).stream().filter(e -> id.equals(e.id)).findFirst().orElseThrow();
        assertTrue(ev.plan.ok, ev.plan.reason);
        assertEquals(2, ev.plan.chainNames.stream().filter(n -> n.equals(Cards.stats(r.cards.get(2)).name) || n.equals(Cards.stats(r.cards.get(4)).name)).count());
        assertThrows(RuleError.class, () -> Movement.saveEngine(g, 0, Map.of("0:gen", 1, "0:reactor", 2, "0:reactor2", 4)), "already built");
    }

    /* ---------------------------------------------------------------- the core game is unchanged */

    @Test
    void aCoreGameHasNoIsotopeAnywhere() {
        GameState g = game(null);
        for (Player p : g.players) assertNull(p.isoStd);
        Player p = g.players.get(g.current);
        String node = site(n -> n.isSite() && n.water >= 1 && !n.z.equals("neptune"));
        Site s = StateOps.site(g, node);
        s.claim = p.idx;
        s.factory = true;
        stack(g, "out1", node, SANTA_CLAUS);
        assertEquals(1, Operations.refuelOptions(g).stream().filter(o -> "factory".equals(o.kind)).count());
        Operations.RefuelOpt o = refuelOpt(g, "factory", null);
        assertEquals(7, o.fts);
        assertNull(o.refuels);
        assertEquals("Factory refuel (7 water FTs)", o.label);
    }
}
