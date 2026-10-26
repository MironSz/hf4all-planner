package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 4 - Exodus, part 2: the destination of every contract side (4B4, 4A7d, 4A7f). */
class ContractDestinationsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameMap map() { return GameData.get().map; }

    private static GameState game(String... extra) {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY", "CP"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        List<String> mods = new ArrayList<>(List.of("m0", "m4"));
        mods.addAll(List.of(extra));
        GameState g = StateOps.newGame(11, 4, ps, mods);
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.firstPlayer = 0;
        g.current = 0;
        return g;
    }

    /** Player 0 holds {@code id}/{@code side} in the stack {@code key} (a fresh stack) at {@code node}; returns the stack key. */
    private static String put(GameState g, String id, String side, String key, String node) {
        Player p = g.players.get(0);
        ContractRec r = new ContractRec();
        r.id = id;
        r.side = side;
        r.deadline = 20;
        r.boosted = true;
        p.contract = r;
        Stack s = Stack.at(node);
        s.cards.add(CardInst.patent(id, side, Operations.newUid(g)));
        p.stacks.set(key, s);
        return key;
    }

    private static Contracts.Met met(GameState g, String key) {
        Player p = g.players.get(0);
        return Contracts.destinationMet(g, p, p.contract, key, p.contract.stepsDone());
    }

    private static void claim(GameState g, String node, int pi) { StateOps.site(g, node).claim = pi; }

    private static void at(GameState g, String key, String node) { g.players.get(0).stacks.get(key).node = node; }

    /** The Turn path of a Stack, its starting Space first. */
    private static void path(GameState g, String key, String... nodes) {
        g.turn.path = new java.util.LinkedHashMap<>();
        g.turn.path.put(key, new ArrayList<>(List.of(nodes)));
    }

    /** Card ids (with their side) that together make a card of {@code deck} Operational: itself, or with one generator or reactor or both. */
    private static List<CardInst> operational(GameState g, String deck, String side) {
        List<CardDb.CardDef> supports = new ArrayList<>();
        for (String d : List.of("generator", "reactor")) supports.addAll(GameData.get().cards.deck(d));
        for (CardDb.CardDef c : GameData.get().cards.deck(deck)) {
            CardInst main = CardInst.patent(c.id, side, 9000);
            List<List<CardInst>> tries = new ArrayList<>();
            tries.add(List.of(main));
            for (CardDb.CardDef a : supports) tries.add(List.of(main, CardInst.patent(a.id, "w", 9001)));
            for (CardDb.CardDef a : supports) for (CardDb.CardDef b : supports) if (a != b) tries.add(List.of(main, CardInst.patent(a.id, "w", 9001), CardInst.patent(b.id, "w", 9002)));
            for (List<CardInst> t : tries) {
                Cards.Analysis an = Cards.analyze(t, "earth");
                if (an.supported[0] && Cards.operational(an, 0)) {
                    List<CardInst> out = new ArrayList<>();
                    for (CardInst x : t) out.add(CardInst.patent(x.id, x.side, Operations.newUid(g)));
                    return out;
                }
            }
        }
        throw new IllegalStateException("no Operational card in deck " + deck);
    }

    /* ---------------------------------------------------------------------------------------------- completeness */

    @Test
    void everyContractSideHasADestinationThatMatchesItsPrintedReturn() {
        int sides = 0;
        for (String deck : List.of("contract", "exodus")) {
            for (CardDb.CardDef c : GameData.get().cards.deck(deck)) {
                for (String side : List.of("f", "r")) {
                    Destinations.Def d = Destinations.of(c.id, side);
                    assertNotNull(d, c.id + side);
                    assertFalse(d.steps().isEmpty(), c.id + side);
                    String text = Contracts.side(c.id, side).dest;
                    assertEquals(text.toLowerCase().contains("& return") || text.toLowerCase().contains("&return"), d.ret(), c.id + side + ": " + text);
                    // a printed "then" is one more step
                    int then = text.split(", then", -1).length - 1;
                    if (then > 0) assertEquals(then + 1, d.steps().size(), c.id + side + ": " + text);
                    sides++;
                }
            }
        }
        assertEquals(84, sides);
    }

    @Test
    void everyHazardLabelIsOnAHazardSpaceAndEveryOtherHazardIsAnAerobrake() {
        int crash = 0, aero = 0;
        for (GameMap.Node n : map().nodes().values()) {
            if (n.haz == null) continue;
            if (Hazards.label(n.id) != null) crash++; else aero++;
        }
        assertEquals(Hazards.label("656") != null ? true : false, true);
        for (String id : List.of("3", "656", "1486", "1482")) assertNotNull(map().node(id).haz, "hazard " + id);
        assertTrue(crash > 80 && aero > 15, crash + " crash, " + aero + " aerobrake");
        assertTrue(Hazards.matches("656", "ring") && Hazards.matches("492", "ring") && Hazards.matches("652", "ring") && !Hazards.matches("226", "ring"));
        assertTrue(Hazards.matches("226", "spin") && Hazards.matches("780", "spin") && Hazards.matches("473", "outburst") && Hazards.matches("402", "ice"));
        assertTrue(Hazards.aerobrake(map().node("97")) && Hazards.leadsToLeo("97"), "the Earth aerobrake path leads to LEO");
        assertFalse(Hazards.aerobrake(map().node("656")));
    }

    /* ---------------------------------------------------------------------------------------------- named Spaces */

    private static final Map<String, String> NAMED = Map.ofEntries(
            Map.entry("M4N219r", "35"), Map.entry("M4N220r", "675"), Map.entry("M4N224f", "493"), Map.entry("M4N224r", "617"), Map.entry("M4N226f", "340"),
            Map.entry("M4N226r", "1095"), Map.entry("M4N228f", "132"), Map.entry("M4N228r", "619"), Map.entry("M4N229r", "132"), Map.entry("M4N231r", "1116"),
            Map.entry("M4N234f", "1147"), Map.entry("M4N234r", "1188"), Map.entry("M4N238f", "1049"), Map.entry("M4N239r", "653"), Map.entry("M4N241f", "410"),
            Map.entry("M4N241r", "717"), Map.entry("M4N242f", "13"), Map.entry("M4N242r", "620"), Map.entry("M4N246f", "217"), Map.entry("M4N247f", "403"),
            Map.entry("M4N253f", "685"), Map.entry("M4N254f", "1188"), Map.entry("M4N255r", "763"), Map.entry("M4N257r", "828"), Map.entry("M4N258f", "1343"),
            Map.entry("M4N258r", "874"));

    @Test
    void aNamedSiteIsMetOnlyAtThatSite() {
        for (var e : NAMED.entrySet()) {
            String id = e.getKey().substring(0, 6), side = e.getKey().substring(6);
            GameState g = game();
            String key = put(g, id, side, "rocket", e.getValue());
            assertTrue(met(g, key).met(), e.getKey() + " at " + map().name(e.getValue()));
            at(g, key, "90");
            assertFalse(met(g, key).met(), e.getKey() + " in LEO");
            assertTrue(map().isSite(e.getValue()), e.getKey());
        }
    }

    @Test
    void agamemnonOrAeneasAndTheMercuryAndMarsSites() {
        for (String n : List.of("588", "513")) { GameState g = game(); assertTrue(met(g, put(g, "M4N246", "r", "rocket", n)).met(), n); }
        for (String n : List.of("345", "346")) { GameState g = game(); assertTrue(met(g, put(g, "M4N235", "f", "rocket", n)).met(), n); }
        GameState g = game();
        assertFalse(met(g, put(g, "M4N235", "f", "rocket", "340")).met());
        for (String n : List.of("340", "341", "342")) { GameState h = game(); assertTrue(met(h, put(h, "M4N252", "f", "rocket", n)).met(), n); }
    }

    /* ---------------------------------------------------------------------------------------------- Site descriptions (4A7d) */

    @Test
    void unexploredMeansNoClaimAndNoBustedDisk() {
        GameState g = game();
        String key = put(g, "M4N230", "f", "rocket", "353");          // Hexapod Explorer: unexplored Size 2+ Site; Ceres is Size 6
        assertTrue(met(g, key).met());
        claim(g, "353", 1);
        assertFalse(met(g, key).met(), "a Claim disk explores it");
        g.sites.get("353").claim = null;
        g.sites.get("353").busted = true;
        assertFalse(met(g, key).met(), "a Busted disk too");
        g.sites.get("353").busted = false;
        at(g, key, "13");                                              // Cruithne is Size 1
        assertFalse(met(g, key).met());
    }

    @Test
    void sizeSpectralTypeHydrationAndZoneWords() {
        GameState g = game();
        // Mosquito: unexplored Size 2+ S Site - Gefion is Size 2, S, hydration 0; Ceres is Size 6 but C
        String key = put(g, "M4N231", "f", "rocket", "352");
        assertTrue(met(g, key).met());
        at(g, key, "353");
        assertFalse(met(g, key).met());
        // Amalthea Halbonaut: unexplored Size 7+ Site not in the Earth zone: Pluto (7, neptune) yes, Luna (9, earth) no
        GameState h = game();
        String k2 = put(h, "M4N230", "r", "rocket", "801");
        assertTrue(met(h, k2).met());
        at(h, k2, "114");
        assertFalse(met(h, k2).met());
        // SWIV Miner: unexplored Size 2+ zero Hydration & Return: Gefion (2, water 0)
        GameState w = game();
        String k3 = put(w, "M4N245", "f", "rocket", "352");
        assertTrue(met(w, k3).met());
        at(w, k3, "351"); // Miahelena: water 1
        assertFalse(met(w, k3).met());
    }

    @Test
    void synodicSubmarineAtmosphericAndAstrobiologySites() {
        GameState g = game();
        String k = put(g, "M4N218", "f", "rocket", "422");             // Comet Adventure: unexplored Synodic Site (Comet Encke)
        assertTrue(met(g, k).met());
        at(g, k, "410");
        assertFalse(met(g, k).met(), "Davida is not synodic");
        GameState s = game();
        String k2 = put(s, "M4N218", "r", "rocket", "538");            // Pleasure Garden: Submarine Site beyond Ceres: Callisto Valhalla
        assertTrue(met(s, k2).met());
        at(s, k2, "353");                                              // Ceres is submarine but not beyond Ceres
        assertFalse(met(s, k2).met());
        GameState a = game();
        String k3 = put(a, "M4N227", "f", "rocket", "340");            // atmospheric: Mars north pole
        assertTrue(met(a, k3).met());
        at(a, k3, "353");
        assertFalse(met(a, k3).met());
        GameState b = game();
        String k4 = put(b, "M4N240", "f", "rocket", "4");              // astrobiology: Eureka
        assertTrue(met(b, k4).met());
        at(b, k4, "13");
        assertFalse(met(b, k4).met());
    }

    @Test
    void twoDifferentSitesAreAnnouncedOneAfterTheOther() {
        GameState g = game();
        String key = put(g, "M4N227", "r", "rocket", "340");           // Nuclear-Electric Airship
        Player p = g.players.get(0);
        g.forcedDestinations = null;
        // first step at Mars north pole; the second must be a different unexplored Atmospheric Site
        assertTrue(met(g, key).met());
        p.contract.step = 1;
        p.contract.at = new ArrayList<>(List.of("340"));
        assertFalse(met(g, key).met(), "the same Site again is no different Site");
        at(g, key, "341");
        assertTrue(met(g, key).met());
        claim(g, "341", 1);
        assertFalse(met(g, key).met(), "explored");
    }

    @Test
    void junketNeedsTwoDifferentColonies() {
        GameState g = game();
        String key = put(g, "M4N249", "f", "rocket", "340");
        StateOps.site(g, "340").colony = true;
        StateOps.site(g, "341").colony = true;
        assertTrue(met(g, key).met());
        g.players.get(0).contract.step = 1;
        g.players.get(0).contract.at = new ArrayList<>(List.of("340"));
        assertFalse(met(g, key).met());
        at(g, key, "341");
        assertTrue(met(g, key).met());
        StateOps.site(g, "341").colony = false;
        assertFalse(met(g, key).met(), "no Colony there");
    }

    @Test
    void aColonyOfAnyPlayerOnAnAtmosphericSiteOutsideTheMarsZone() {
        GameState g = game();
        String key = put(g, "M4N240", "r", "rocket", "1188");          // Saturn aerostat (atmospheric)
        StateOps.site(g, "1188").colony = true;
        StateOps.site(g, "1188").claim = 2;                            // anyone's
        assertTrue(met(g, key).met());
        at(g, key, "340");                                             // Mars is atmospheric but in the Mars zone
        StateOps.site(g, "340").colony = true;
        assertFalse(met(g, key).met());
    }

    @Test
    void zonesGloryAndHazardAdjacency() {
        GameState g = game();
        // Hubris: a Site in a zone with an unclaimed glory chit
        String key = put(g, "M4N222", "f", "rocket", "353");
        assertTrue(met(g, key).met());
        g.glory.put("ceres", false);
        assertFalse(met(g, key).met());
        // Rivalry: a Site in the farthest zone with a claimed glory chit & Return
        GameState h = game();
        String k2 = put(h, "M4N223", "r", "rocket", "353");
        assertFalse(met(h, k2).met(), "no chit claimed yet");
        h.glory.put("ceres", false);
        h.glory.put("mars", false);
        assertTrue(met(h, k2).met(), "Ceres is the farthest of Ceres and Mars");
        at(h, k2, "340");
        assertFalse(met(h, k2).met());
        // Fool's Gold: a Site adjacent to a Hazard Space
        GameState f = game();
        String site = null;
        for (GameMap.Node n : map().nodes().values()) {
            if (!n.isSite()) continue;
            boolean adj = false;
            for (GameMap.Route r : map().routes(n.id)) if (map().node(r.to).haz != null) adj = true;
            if (adj) { site = n.id; break; }
        }
        assertNotNull(site);
        assertTrue(met(f, put(f, "M4N223", "f", "rocket", site)).met());
        GameState e = game();
        String lone = null;
        for (GameMap.Node n : map().nodes().values()) {
            if (!n.isSite()) continue;
            boolean adj = false;
            for (GameMap.Route r : map().routes(n.id)) if (map().node(r.to).haz != null) adj = true;
            if (!adj) { lone = n.id; break; }
        }
        assertFalse(met(e, put(e, "M4N223", "f", "rocket", lone)).met());
    }

    @Test
    void hazardAdjacentToPhaethonAndAnAerobrakeBeyondJupiter() {
        GameState g = game();
        String hz = null;
        for (GameMap.Route r : map().routes("217")) if (map().node(r.to).haz != null) hz = r.to;
        assertNotNull(hz, "a Hazard Space is Adjacent to Comet Phaethon");
        assertTrue(met(g, put(g, "M4N239", "f", "rocket", hz)).met());
        at(g, "rocket", "217");
        assertFalse(met(g, "rocket").met());
        GameState a = game();
        String aero = null, near = null;
        for (GameMap.Node n : map().nodes().values()) {
            if (!Hazards.aerobrake(n)) continue;
            if (GameData.get().rules.zoneIndex(n.z) > GameData.get().rules.zoneIndex("jupiter") && aero == null) aero = n.id;
            if (GameData.get().rules.zoneIndex(n.z) <= GameData.get().rules.zoneIndex("jupiter") && near == null) near = n.id;
        }
        assertTrue(met(a, put(a, "M4N245", "r", "rocket", aero)).met());
        at(a, "rocket", near);
        assertFalse(met(a, "rocket").met());
    }

    @Test
    void theSignpostedSitesAndTheElevatorSites() {
        GameState g = game();
        String key = put(g, "M4N237", "f", "rocket", "513");           // Aeneas: the LEO - Aeneas signpost
        assertTrue(met(g, key).met());
        at(g, key, "13");
        assertFalse(met(g, key).met());
        GameState e = game();
        var el = GameData.get().rules.elevators.get(0);
        String end = map().isSite(el.a()) ? el.a() : el.b();
        String k2 = put(e, "M4N244", "f", "rocket", end);              // Tsiolkovsky Elevator Lab: step 1 unexplored Size 2+ elevator Site
        GameMap.Node n = map().node(end);
        assertEquals(n.size >= 2, met(e, k2).met(), n.name);
        assertFalse(Destinations.elevatorSite("13"));
    }

    @Test
    void skyhookNeedsYourFactoryAtAnElevatorEnd() {
        GameState g = game();
        var el = GameData.get().rules.elevators.get(0);
        String end = map().isSite(el.a()) ? el.a() : el.b();
        String key = put(g, "M4N244", "r", "rocket", end);
        assertFalse(met(g, key).met());
        Site s = StateOps.site(g, end);
        s.claim = 0;
        s.factory = true;
        assertTrue(met(g, key).met());
        s.claim = 1;
        assertFalse(met(g, key).met(), "an opponent's Factory is not yours (4A7f)");
    }

    /* ---------------------------------------------------------------------------------------------- "enter" and the Turn path */

    @Test
    void enterNeedsTheSpaceToHaveBeenEnteredThisTurn() {
        GameState g = game();
        String key = put(g, "M4N225", "f", "rocket", "90");            // Vanity Project: enter the Solar Oberth & Return
        assertFalse(met(g, key).met(), "no movement this Turn");
        path(g, key, "90", "1486");
        assertTrue(met(g, key).met());
        path(g, key, "1486", "90");                                   // it started there: that is no entering
        assertFalse(met(g, key).met());
    }

    @Test
    void innerTourNeedsFourDifferentFlybySpacesInOneTurn() {
        GameState g = game();
        String key = put(g, "M4N221", "f", "rocket", "90");
        List<String> flybys = new ArrayList<>();
        for (GameMap.Node n : map().nodes().values()) if ("flyby".equals(n.t) && n.fly > 0) flybys.add(n.id);
        path(g, key, "90", flybys.get(0), flybys.get(1), flybys.get(2));
        assertFalse(met(g, key).met());
        path(g, key, "90", flybys.get(0), flybys.get(1), flybys.get(2), flybys.get(2));
        assertFalse(met(g, key).met(), "the same Space twice counts once");
        path(g, key, "90", flybys.get(0), flybys.get(1), flybys.get(2), flybys.get(3));
        assertTrue(met(g, key).met());
        // the Venus flyby counts only in season blue
        GameState v = game();
        String kv = put(v, "M4N221", "f", "rocket", "90");
        path(v, kv, "90", flybys.get(0), flybys.get(1), flybys.get(2), "33");
        v.cyclePos = 6; // a season that is not blue
        boolean blue = "blue".equals(StateOps.season(v));
        assertEquals(blue, met(v, kv).met());
        v.cyclePos = 0;
        assertTrue("blue".equals(StateOps.season(v)));
        assertTrue(met(v, kv).met());
    }

    @Test
    void grandTourCountsOnlyFlybysBeyondCeres() {
        GameState g = game();
        String key = put(g, "M4N221", "r", "rocket", "90");
        List<String> far = new ArrayList<>(), near = new ArrayList<>();
        for (GameMap.Node n : map().nodes().values()) if ("flyby".equals(n.t) && n.fly > 0) (GameData.get().rules.zoneIndex(n.z) > GameData.get().rules.zoneIndex("ceres") ? far : near).add(n.id);
        path(g, key, "90", near.get(0), far.get(0));
        assertFalse(met(g, key).met());
        path(g, key, "90", near.get(0), far.get(0), far.get(1));
        assertTrue(met(g, key).met());
    }

    @Test
    void sunFiredLaserGoesFromMercuryL1ToL3InOneTurn() {
        GameState g = game();
        String key = put(g, "M4N232", "f", "rocket", "191");
        assertFalse(met(g, key).met(), "no movement");
        path(g, key, "209", "1486", "191");
        assertTrue(met(g, key).met());
        path(g, key, "191", "209");
        at(g, key, "209");
        assertFalse(met(g, key).met(), "the wrong way round");
    }

    @Test
    void radiationShieldPrototypeAndTwStressTestMixStepsAndEntering() {
        GameState g = game();
        String key = put(g, "M4N257", "f", "rocket", "345");
        assertEquals(2, Contracts.dest("M4N257", "f").steps());
        assertTrue(met(g, key).met(), "step 1: a Mercury Site");
        g.players.get(0).contract.step = 1;
        List<String> belts = new ArrayList<>();
        for (GameMap.Node n : map().nodes().values()) if ("radhaz".equals(n.t) && GameData.get().rules.zoneIndex(n.z) >= GameData.get().rules.zoneIndex("saturn")) belts.add(n.id);
        path(g, key, "345", belts.get(0));
        assertFalse(met(g, key).met());
        path(g, key, "345", belts.get(0), belts.get(1));
        assertTrue(met(g, key).met());
        // TW Stress Test: enter the Solar Oberth, then a Synodic Site in the Uranus zone
        GameState t = game();
        String k2 = put(t, "M4N255", "f", "rocket", "90");
        path(t, k2, "90", "1486");
        assertTrue(met(t, k2).met());
        t.players.get(0).contract.step = 1;
        at(t, k2, "720");                                              // Comet Halley, Uranus zone, synodic
        assertTrue(met(t, k2).met());
        at(t, k2, "410");
        assertFalse(met(t, k2).met());
    }

    @Test
    void liftoffFromTheFirstSiteNeedsThePathToStartThere() {
        GameState g = game();
        String key = put(g, "M4N233", "f", "rocket", "353");           // Equatorial Launch Railway: unexplored Size 6+ Site, then liftoff from it
        assertTrue(met(g, key).met());
        g.players.get(0).contract.step = 1;
        g.players.get(0).contract.at = new ArrayList<>(List.of("353"));
        assertFalse(met(g, key).met(), "still on the Site");
        at(g, key, "354");
        path(g, key, "353", "354");
        assertTrue(met(g, key).met());
        path(g, key, "355", "354");
        assertFalse(met(g, key).met());
    }

    @Test
    void ringIndustrializationNeedsTheFreighterThatEnteredTheSaturnFlybyAndStopsOnACrashHazard() {
        GameState g = game("m1", "m2");
        String key = put(g, "M4N236", "r", "freighter", "656");        // a ring crossing: a Crash Hazard
        path(g, key, "1140", "655", "656");
        assertTrue(met(g, key).met());
        path(g, key, "1140", "656");
        assertFalse(met(g, key).met(), "never entered the Saturn flyby");
        path(g, key, "1140", "655", "656");
        at(g, key, "97");                                              // an aerobrake, not a crash hazard
        assertFalse(met(g, key).met());
        GameState r = game("m1", "m2");
        String k2 = put(r, "M4N236", "r", "rocket", "656");
        path(r, k2, "1140", "655", "656");
        assertFalse(met(r, k2).met(), "it must be the Freighter");
    }

    /* ---------------------------------------------------------------------------------------------- conditions on the Stack */

    @Test
    void humansAndExtremeSports() {
        GameState g = game();
        String key = put(g, "M4N243", "f", "rocket", "353");           // Rescue Team: Human Crew/Colonist at a Site beyond Mars or Size 9+
        assertFalse(met(g, key).met(), "no Human");
        Player p = g.players.get(0);
        p.stacks.get(key).cards.add(CardInst.crew(p.crew, p.face, Operations.newUid(g)));
        assertTrue(met(g, key).met());
        at(g, key, "13");                                              // Cruithne: Size 1, Earth zone
        assertFalse(met(g, key).met());
        at(g, key, "340");                                             // Mars north pole: Size 10
        assertTrue(met(g, key).met());
        // Extreme Sports: with a Human, enter a Hazard, make a Hazard Roll and land at your Factory in the same Turn
        GameState e = game();
        Player q = e.players.get(0);
        String k2 = put(e, "M4N225", "r", "rocket", "353");
        q.stacks.get(k2).cards.add(CardInst.crew(q.crew, q.face, Operations.newUid(e)));
        StateOps.site(e, "353").claim = 0;
        StateOps.site(e, "353").factory = true;
        path(e, k2, "354", "656", "353");
        assertFalse(met(e, k2).met(), "no Hazard Roll");
        e.turn.hazRoll = new ArrayList<>(List.of(k2));
        assertTrue(met(e, k2).met());
        StateOps.site(e, "353").claim = 1;
        assertFalse(met(e, k2).met(), "not your Factory");
    }

    @Test
    void daedalusNeedsAnOperationalGwThrusterAtNeujmin() {
        GameState g = game("m1", "m2");
        String key = put(g, "M4N232", "r", "rocket", "522");
        assertFalse(met(g, key).met());
        g.players.get(0).stacks.get(key).cards.addAll(operational(g, "gw", "b"));
        assertTrue(met(g, key).met());
        at(g, key, "403");
        assertFalse(met(g, key).met());
    }

    @Test
    void beehiveNeedsOperationalRobonautAndRefineryAtABustedSizeOneSite() {
        GameState g = game();
        String key = put(g, "M4N236", "f", "rocket", "13");            // Cruithne, Size 1
        assertFalse(met(g, key).met(), "not Busted");
        StateOps.site(g, "13").busted = true;
        assertFalse(met(g, key).met(), "no robonaut");
        Stack s = g.players.get(0).stacks.get(key);
        s.cards.addAll(operational(g, "robonaut", "w"));
        assertFalse(met(g, key).met(), "no refinery");
        s.cards.addAll(operational(g, "refinery", "w"));
        assertTrue(met(g, key).met());
        at(g, key, "353");
        assertFalse(met(g, key).met(), "Ceres is Size 6");
    }

    @Test
    void homeOnLagrangeNeedsAnAnchoredBernalOutsideVenusEarthAndMars() {
        GameState g = game("m1", "m2");
        String key = put(g, "M4N217", "r", BernalStack.KALPANA, "96");
        Stack b = g.players.get(0).stacks.get(key);
        assertFalse(met(g, key).met(), "an unanchored Bernal");
        b.anchored = 5;
        assertFalse(met(g, key).met(), "GEO is in the Earth zone");
        at(g, key, "354");
        assertTrue(met(g, key).met());
    }

    /* ---------------------------------------------------------------------------------------------- buggy roads and Colonies */

    @Test
    void planetaryRailNetworkNeedsYourColonyJoinedToAnotherByBuggyRoad() {
        GameState g = game();
        String key = put(g, "M4N237", "r", "rocket", "340");
        StateOps.site(g, "340").colony = true;
        StateOps.site(g, "340").claim = 0;
        assertFalse(met(g, key).met(), "no second Colony");
        StateOps.site(g, "342").colony = true;
        StateOps.site(g, "342").claim = 1;
        assertTrue(met(g, key).met(), "any Colony may be the other end");
        StateOps.site(g, "342").colony = false;
        StateOps.site(g, "114").colony = true;
        assertFalse(met(g, key).met(), "Luna has no road to Mars");
        StateOps.site(g, "340").claim = 1;
        StateOps.site(g, "342").colony = true;
        assertFalse(met(g, key).met(), "your Colony, not an opponent's (4A7f)");
        assertTrue(Destinations.road("340", "341") && Destinations.road("1148", "1149") && !Destinations.road("1148", "1150"));
    }

    @Test
    void fugitiveGoesToAnyPlayersBeoColony() {
        GameState g = game();
        String key = put(g, "M4N250", "f", "rocket", "114");
        assertFalse(met(g, key).met());
        StateOps.site(g, "114").colony = true;
        StateOps.site(g, "114").claim = 2;
        assertTrue(met(g, key).met());
    }

    @Test
    void theIsobankAndAugmentationDestinationsWaitForTheirParts() {
        GameState g = game();
        String key = put(g, "M4N250", "r", "rocket", "90");
        assertFalse(met(g, key).met(), "the isobank comes with Project Exodus");
        GameState h = game();
        assertFalse(met(h, put(h, "M4N248", "r", "rocket", "353")).met(), "no augmented Colonist exists yet");
        assertFalse(met(h, put(h, "M4N243", "r", "rocket", "345")).met());
    }

    @Test
    void lifeSupportTestNeedsAPromotedBernalAtQuaoarAndTheFactoryOnesYourFactory() {
        GameState g = game("m1", "m2");
        String key = put(g, "M4N256", "r", "rocket", "820");
        assertFalse(met(g, key).met());
        g.players.get(0).stacks.get(key).cards.add(CardInst.patent("M2B170", "p", Operations.newUid(g)));
        assertTrue(met(g, key).met());
        GameState f = game();
        f.players.get(0).isoStd = "D";
        String k2 = put(f, "M4N253", "r", "rocket", "763");            // Larissa, Neptune zone, spectral D
        assertFalse(met(f, k2).met(), "no Factory");
        StateOps.site(f, "763").factory = true;
        StateOps.site(f, "763").claim = 0;
        assertTrue(met(f, k2).met());
        f.players.get(0).isoStd = "H";
        assertFalse(met(f, k2).met(), "not your isostandard");
        // Rival Isobank: a Factory on Pluto or Charon, used with permission
        GameState r = game();
        String k3 = put(r, "M4N254", "r", "rocket", "801");
        StateOps.site(r, "801").factory = true;
        StateOps.site(r, "801").claim = 1;
        assertFalse(met(r, k3).met(), "an opponent's Factory needs permission");
        StateOps.site(r, "801").claim = 0;
        assertTrue(met(r, k3).met());
    }

    /* ---------------------------------------------------------------------------------------------- the fulfillment flow with real destinations */

    @Test
    void aRealDestinationFulfillsAndAReturnComesBackToLeo() {
        GameState g = game();
        String key = put(g, "M4N242", "f", "rocket", "13");            // Hardened Base: Cruithne, no return
        Contracts.fulfill(g, key, 0);
        assertEquals(1, g.players.get(0).enterprises.size());
        assertEquals("M4N242", g.players.get(0).enterprises.get(0).id);

        GameState h = game();
        String k2 = put(h, "M4N238", "f", "rocket", "1049");           // Search for Life Center: Echeclus & Return
        Contracts.fulfill(h, k2, 0);
        assertTrue(Boolean.TRUE.equals(h.players.get(0).contract.reached));
        at(h, k2, "90");
        Contracts.fulfill(h, k2, 0);
        assertEquals(null, h.players.get(0).contract);
    }

    @Test
    void theFulfillOptionListsTheStepTexts() {
        GameState g = game();
        put(g, "M4N252", "f", "rocket", "340");
        var opt = Contracts.fulfillOptions(g, g.players.get(0)).get(0);
        assertEquals(2, opt.steps());
        assertEquals(List.of("a Mars Site", "Sol-Mars L1"), opt.texts());
        assertTrue(opt.ok());
        assertThrows(com.hf4all.game.engine.RuleError.class, () -> { at(g, "rocket", "90"); Contracts.fulfill(g, "rocket", 0); });
    }
}
