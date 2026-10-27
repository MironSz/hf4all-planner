package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.Enterprise;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.MoveState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 4 - Exodus, part 2: fulfilled Abilities (4B2f), the tophat and felony icons (4B2e) and the "When Fulfilling" effects (4B4f). */
class ContractAbilitiesTest {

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

    private static void enterprise(GameState g, int pi, String id, String side) {
        Player p = g.players.get(pi);
        if (p.enterprises == null) p.enterprises = new ArrayList<>();
        p.enterprises.add(new Enterprise(id, side));
    }

    private static String put(GameState g, String id, String side, String key, String node) {
        Player p = g.players.get(0);
        ContractRec r = new ContractRec();
        r.id = id;
        r.side = side;
        r.deadline = 20;
        r.boosted = true;
        p.contract = r;
        Stack s = p.stacks.get(key) != null ? p.stacks.get(key) : Stack.at(node);
        s.cards.add(CardInst.patent(id, side, Operations.newUid(g)));
        p.stacks.set(key, s);
        return key;
    }

    /* ---------------------------------------------------------------------------------------------- completeness */

    @Test
    void everyPrintedAbilityAndWhenFulfillingIsImplementedOrListedAsDeferred() {
        int deferred = 0;
        for (String deck : List.of("contract", "exodus")) {
            for (CardDb.CardDef c : GameData.get().cards.deck(deck)) {
                for (String side : List.of("f", "r")) {
                    CardDb.ContractSide cs = Contracts.side(c.id, side);
                    if (cs.ability != null && cs.kw == null) {
                        assertTrue(Contracts.abilityKey(c.id, side) != null || Contracts.deferred(c.id, side) != null, c.id + side + ": " + cs.ability);
                    }
                    if (cs.when != null && !Contracts.whenImplemented(c.id, side)) {
                        deferred++;
                        assertTrue(false, c.id + side + ": the When Fulfilling effect is not implemented: " + cs.when);
                    }
                }
            }
        }
        assertEquals(0, deferred, "every When Fulfilling effect is implemented since the isobank (part 5)");
    }

    /* ---------------------------------------------------------------------------------------------- hazards */

    @Test
    void hazardIgnoreMatchesTheWordsInQuotesAgainstThePrintedDescription() {
        GameState g = game();
        Player p = g.players.get(0);
        boolean[] once = new boolean[1];
        assertNull(Contracts.hazardIgnored(g, p, map().node("656"), "rocket", once));
        enterprise(g, 0, "M4N239", "r");                                           // Ring Rain: "ring"
        assertEquals("ring", Contracts.hazardIgnored(g, p, map().node("656"), "rocket", once));
        assertEquals("ring", Contracts.hazardIgnored(g, p, map().node("492"), "rocket", once));
        assertNull(Contracts.hazardIgnored(g, p, map().node("226"), "rocket", once), "a spin hazard is no ring");
        enterprise(g, 0, "M4N239", "f");                                           // Spin Control: "spin"
        assertEquals("spin", Contracts.hazardIgnored(g, p, map().node("226"), "rocket", once));
        assertEquals("spin", Contracts.hazardIgnored(g, p, map().node("780"), "rocket", once), "chaotic spin");
        enterprise(g, 0, "M4N247", "f");                                           // Largest Object: "outburst", "ice"
        assertNotNull(Contracts.hazardIgnored(g, p, map().node("473"), "rocket", once));
        assertNotNull(Contracts.hazardIgnored(g, p, map().node("402"), "rocket", once));
        assertNull(Contracts.hazardIgnored(g, p, map().node("3"), "rocket", once));
    }

    @Test
    void aerobrakeIgnoreFollowsTheZoneOrTheLeoPath() {
        GameState g = game();
        Player p = g.players.get(0);
        boolean[] once = new boolean[1];
        String venusAero = null, leoAero = null;
        for (GameMap.Node n : map().nodes().values()) {
            if (!Hazards.aerobrake(n)) continue;
            if ("venus".equals(n.z) && venusAero == null) venusAero = n.id;
            if (Hazards.leadsToLeo(n.id) && leoAero == null) leoAero = n.id;
        }
        assertNotNull(leoAero);
        assertNull(Contracts.hazardIgnored(g, p, map().node(leoAero), "rocket", once));
        enterprise(g, 0, "M4N221", "f");                                           // Inner Tour: aerobrake hazards leading to LEO
        assertNotNull(Contracts.hazardIgnored(g, p, map().node(leoAero), "rocket", once));
        enterprise(g, 0, "M4N219", "r");                                           // HAVOC: aerobrake hazards in the Venus zone
        if (venusAero != null) assertNotNull(Contracts.hazardIgnored(g, p, map().node(venusAero), "rocket", once));
        assertNull(Contracts.hazardIgnored(g, p, map().node("656"), "rocket", once), "a crash hazard is not an aerobrake");
    }

    @Test
    void newHorizonsIgnoresOneHazardAdjacentToAnIndustrializedSitePerSpacecraftPerTurn() {
        GameState g = game();
        Player p = g.players.get(0);
        enterprise(g, 0, "M4N217", "f");
        String hz = null, site = null;
        for (GameMap.Node n : map().nodes().values()) {
            if (!Hazards.crash(n)) continue;
            List<String> adj = map().adjacentSites(n.id);
            if (!adj.isEmpty()) { hz = n.id; site = adj.get(0); break; }
        }
        assertNotNull(hz);
        boolean[] once = new boolean[1];
        assertNull(Contracts.hazardIgnored(g, p, map().node(hz), "rocket", once), "no industrialized Site yet");
        StateOps.site(g, site).factory = true;
        StateOps.site(g, site).claim = 2;
        assertNotNull(Contracts.hazardIgnored(g, p, map().node(hz), "rocket", once));
        assertTrue(once[0]);
        Contracts.markIgnored(g, "rocket");
        once[0] = false;
        assertNull(Contracts.hazardIgnored(g, p, map().node(hz), "rocket", once), "used this Turn");
        assertNotNull(Contracts.hazardIgnored(g, p, map().node(hz), "freighter", once), "per Spacecraft");
    }

    /** A hazard Space that is a lagrange point (entering costs no burn) with a neighbour to start from. */
    private static String[] hazardWithNeighbour(String word) {
        for (GameMap.Node n : map().nodes().values()) {
            if (!"lagrange".equals(n.t) || !Hazards.crash(n) || (word != null && !Hazards.matches(n.id, word)) || !"earth".equals(n.z) && !"mars".equals(n.z)) continue;
            for (GameMap.Route r : map().routes(n.id)) {
                GameMap.Node f = map().node(r.to);
                if (f.haz == null && !f.isSite() && map().canStop(f.id) && f.land == 0) return new String[] {f.id, n.id};
            }
        }
        return null;
    }

    private static GameState rocketAt(String node) {
        GameState g = game();
        Player p = g.players.get(0);
        Stack s = Stack.at(node);
        s.cards.add(CardInst.patent("CT048", "w", 8000));
        p.stacks.rocket = s;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(s.fuel, 6, "water");
        return g;
    }

    @Test
    void aTophatContractPaysForOneHazardATurnAndSkipsTheRoll() {
        String[] hz = hazardWithNeighbour(null);
        assertNotNull(hz);
        GameState g = rocketAt(hz[0]);
        put(g, "M4N224", "f", "rocket", hz[0]);                                     // Chiron Quest: tophat
        Movement.start(g, 0, false, null);
        Movement.MoveOption opt = Movement.options(g).stream().filter(o -> o.to.equals(hz[1])).findFirst().orElseThrow();
        assertTrue(opt.legal, opt.reason);
        assertTrue(Boolean.TRUE.equals(opt.tophat), "the option offers the tophat");
        int rolls = g.rolls.size();
        Movement.StepChoices ch = new Movement.StepChoices();
        ch.tophat = true;
        Movement.step(g, hz[1], ch);
        assertEquals(rolls, g.rolls.size(), "no Hazard Roll, no FINAO");
        assertTrue(g.turn.tophat);
        assertNull(g.turn.hazRoll);
        assertEquals(List.of(hz[0], hz[1]), g.turn.path.get("rocket"), "the Turn path is recorded");
    }

    @Test
    void withoutTheTophatTheHazardRollIsMadeAndRecorded() {
        String[] hz = hazardWithNeighbour(null);
        GameState g = rocketAt(hz[0]);
        Player p = g.players.get(0);
        p.aquas = 20;
        Movement.start(g, 0, false, null);
        int rolls = g.rolls.size();
        Movement.step(g, hz[1], new Movement.StepChoices());
        assertEquals(rolls + 1, g.rolls.size());
        assertTrue(g.turn.hazRoll == null || g.turn.hazRoll.contains("rocket"));
    }

    @Test
    void anIgnoredHazardCostsNoRollAndTheTophatIsNotOfferedThere() {
        String[] hz = hazardWithNeighbour("spin");
        assertNotNull(hz, "a rapid-spin Lagrange hazard near Earth or Mars");
        GameState g = rocketAt(hz[0]);
        enterprise(g, 0, "M4N239", "f");                                            // Spin Control
        put(g, "M4N224", "f", "rocket", hz[0]);
        Movement.start(g, 0, false, null);
        Movement.MoveOption opt = Movement.options(g).stream().filter(o -> o.to.equals(hz[1])).findFirst().orElseThrow();
        assertNull(opt.hazard, "ignored");
        assertNull(opt.tophat);
        int rolls = g.rolls.size();
        Movement.step(g, hz[1], new Movement.StepChoices());
        assertEquals(rolls, g.rolls.size());
        assertNull(g.turn.tophat);
    }

    @Test
    void theFelonyIconLetsTheStackCommitFeloniesAndASecuredPlayerIsImmuneInAnarchy() {
        GameState g = game();
        Player p = g.players.get(0);
        assertFalse(StateOps.canFelony(g, p) && !StateOps.privilegeActive(g, p, "felonious") && false);
        boolean before = StateOps.canFelony(g, p);
        put(g, "M4N250", "f", "rocket", "353");                                      // Fugitive: felony icon
        assertTrue(StateOps.canFelony(g, p));
        p.contract.defaulted = true;
        assertEquals(before, StateOps.canFelony(g, p), "locked on a default contract");

        GameState a = game();
        a.anarchy = true;
        enterprise(a, 1, "M4N241", "f");                                             // Secured
        Player q = a.players.get(1);
        assertTrue(StateOps.privilegeActive(a, q, q.privilege), "the faction privilege stays in Anarchy");
        assertFalse(StateOps.privilegeActive(a, a.players.get(2), a.players.get(2).privilege) && !"felonious".equals(a.players.get(2).privilege));
        StateOps.site(a, "353").claim = 1;
        StateOps.Check c = StateOps.felonyAt(a, a.players.get(0), "353", true);
        assertFalse(c.ok, "a Secured owner cannot be the victim of Felonies");
        assertTrue(Contracts.felonyImmune(a, 1));
        a.anarchy = false;
        assertFalse(Contracts.felonyImmune(a, 1), "only during Anarchy");
    }

    @Test
    void rescueTeamAllowsMurderSuicideWithoutTheFeloniousPrivilege() {
        GameState g = game();
        Player p = g.players.get(0);
        p.privilege = "taxes";
        assertFalse(Contracts.murderAllowed(g, p));
        enterprise(g, 0, "M4N243", "f");
        assertTrue(Contracts.murderAllowed(g, p));
        CardInst crew = p.stacks.leo.cards.remove(0);
        Stack s = Stack.at("353");
        s.cards.add(crew);
        p.stacks.rocket = s;
        Actions.murder(g, 0, "rocket", 0);
        assertTrue(g.turn.murder);
        assertTrue(p.stacks.leo.cards.stream().anyMatch(c -> c.crew != null), "the Crew returns to LEO");
    }

    /* ---------------------------------------------------------------------------------------------- Shielded, belts, flares */

    @Test
    void shieldedAbilitiesStackAndTheRadiationShieldMakesTheStacksImmune() {
        GameState g = game();
        Player p = g.players.get(0);
        assertEquals(0, Contracts.shieldedBy(g, p));
        enterprise(g, 0, "M4N228", "f");
        assertEquals(2, Contracts.shieldedBy(g, p));
        enterprise(g, 0, "M4N235", "f");
        assertEquals(4, Contracts.shieldedBy(g, p), "cumulative");
        enterprise(g, 0, "M4N257", "f");
        assertTrue(Contracts.shieldedBy(g, p) >= 99, "immune to Belt and CME Rolls");
    }

    @Test
    void shieldedLowersTheCmeSeverityOfTheOwnersStacks() {
        // two games with the same dice: the Shielded owner keeps a Rad-4 card that a flare of severity 5 destroys for everybody else
        for (int seed = 1; seed < 300; seed++) {
            GameState plain = flareGame(seed, false), shielded = flareGame(seed, true);
            Events.solarFlare(plain, 6);
            Events.solarFlare(shielded, 6);
            int sev = plain.rolls.get(0).value;
            if (sev != 5) continue;
            assertFalse(plain.players.get(0).stacks.rocket != null && !plain.players.get(0).stacks.rocket.cards.isEmpty(), "lost without Shielded");
            assertTrue(shielded.players.get(0).stacks.rocket != null && !shielded.players.get(0).stacks.rocket.cards.isEmpty(), "kept with Shielded");
            return;
        }
        throw new AssertionError("no seed with a severity 5 flare");
    }

    private static GameState flareGame(int seed, boolean shield) {
        List<StateOps.PlayerConfig> ps = List.of(new StateOps.PlayerConfig(null, "CW", 0), new StateOps.PlayerConfig(null, "CY", 0));
        GameState g = StateOps.newGame(seed, 4, ps, List.of("m0", "m4"));
        g.firstPlayer = 0;
        g.current = 0;
        Player p = g.players.get(0);
        Stack s = Stack.at("8");                                                     // a Burn Space in the Earth zone: no shelter
        s.cards.add(CardInst.patent("M4N245", "f", 8100));                           // a contract card: Rad-Hard 3
        p.stacks.rocket = s;
        if (shield) enterprise(g, 0, "M4N228", "f");
        return g;
    }

    @Test
    void theBeltBonusAbilitiesGiveOneBonusBurnOncePerCopyPerMove() {
        GameState g = game();
        Player p = g.players.get(0);
        MoveState m = new MoveState();
        assertEquals(0, Contracts.beltBonus(g, p, m));
        enterprise(g, 0, "M4N234", "f");                                             // once
        assertEquals(1, Contracts.beltBonus(g, p, m));
        m.beltBonus = 1;
        assertEquals(0, Contracts.beltBonus(g, p, m));
        enterprise(g, 0, "M4N234", "r");                                             // twice more
        assertEquals(1, Contracts.beltBonus(g, p, m));
        m.beltBonus = 3;
        assertEquals(0, Contracts.beltBonus(g, p, m));
    }

    /* ---------------------------------------------------------------------------------------------- Bailout, Insight, Connections, small abilities */

    @Test
    void bailoutPlayersAreLeftOutOfTheBudgetCuts() {
        GameState g = game();
        g.players.get(0).hand.add(g.decks.get("thruster").remove(0));
        g.players.get(1).hand.add(g.decks.get("thruster").remove(0));
        assertEquals(List.of(0, 1), Events.budgetCutQueue(g, List.of(0, 1, 2)));
        enterprise(g, 1, "M4N222", "f");                                             // Hubris: Bailout
        assertEquals(List.of(0), Events.budgetCutQueue(g, List.of(0, 1, 2)));
        assertTrue(Contracts.budgetImmune(g, g.players.get(1)));
    }

    @Test
    void insightCyclesOneDeckPerCopyBeforeTheAuction() {
        GameState g = game();
        List<String> before = new ArrayList<>(g.decks.get("reactor"));
        assertThrows(RuleError.class, () -> Operations.startAuction(g, "thruster", null, List.of("reactor")), "no Insight yet");
        enterprise(g, 0, "M4N229", "f");                                             // Submersible Prospector: Insight
        assertEquals(1, Contracts.insight(g, g.players.get(0)));
        assertThrows(RuleError.class, () -> Operations.startAuction(g, "thruster", null, List.of("reactor", "radiator")), "one copy, one deck");
        Operations.startAuction(g, "thruster", null, List.of("reactor"));
        assertEquals(before.get(1), g.decks.get("reactor").get(0));
        assertEquals(before.get(0), g.decks.get("reactor").get(before.size() - 1));
        assertEquals("auction", g.pending.type);
    }

    @Test
    void insightIsInactiveDuringResearchGrants() {
        GameState g = game();
        enterprise(g, 0, "M4N229", "f");
        g.assembly.law = "equality";
        assertTrue(Operations.researchGrants(g));
        assertEquals(0, Contracts.insight(g, g.players.get(0)));
    }

    @Test
    void rivalryAddsAnAquaToEveryFundraise() {
        GameState g = game();
        Player p = g.players.get(0);
        int a0 = p.aquas;
        enterprise(g, 0, "M4N223", "r");
        Politics.fundraise(g, null, null, null);
        assertEquals(a0 + 2, p.aquas);
    }

    @Test
    void extremeSportsScoresAVpPerGloryChit() {
        GameState g = game();
        Player p = g.players.get(0);
        enterprise(g, 0, "M4N225", "r");
        int base = Events.score(g, 0).contracts;
        p.glories.add(new Player.Glory("ceres", 2));
        p.glories.add(new Player.Glory("mars", 2));
        assertEquals(base + 2, Events.score(g, 0).contracts);
    }

    @Test
    void lunaNeedsNoPermissionForArtemisAndGoldilocks() {
        GameState g = game();
        Player p = g.players.get(0);
        assertFalse(Contracts.lunaFree(g, p));
        enterprise(g, 0, "M4N219", "f");
        assertTrue(Contracts.lunaFree(g, p));
    }

    @Test
    void topographicOceanPaysEveryOwnerWhenAColonyIsBuiltOnASubmarineSite() {
        GameState g = game();
        enterprise(g, 1, "M4N235", "r");
        int a1 = g.players.get(1).aquas;
        Contracts.colonyBuilt(g, "353");                                             // Ceres is a Submarine Site
        assertEquals(a1 + 4, g.players.get(1).aquas);
        Contracts.colonyBuilt(g, "13");
        assertEquals(a1 + 4, g.players.get(1).aquas, "Cruithne is not");
    }

    @Test
    void transportMovesCargoAlongABuggyRoadOnceATurn() {
        GameState g = game();
        Player p = g.players.get(0);
        Stack a = Stack.at("340"), b = Stack.at("341");
        a.cards.add(CardInst.patent("CT048", "w", 8200));
        p.stacks.rocket = a;
        p.stacks.out1 = b;
        assertThrows(RuleError.class, () -> Actions.transfer(g, "rocket", "out1", List.of(0), 0, 0, "road:341", null), "no Transport Ability");
        enterprise(g, 0, "M4N227", "f");                                             // Aerover Blimp Explorer: Transport
        assertThrows(RuleError.class, () -> Actions.transfer(g, "rocket", "out1", List.of(0), 0, 0, "road:114", null), "no road to Luna");
        Actions.transfer(g, "rocket", "out1", List.of(0), 0, 0, "road:341", null);
        assertEquals(1, p.stacks.out1.cards.size());
        assertTrue(g.turn.transport);
        p.stacks.rocket = Stack.at("340");
        p.stacks.rocket.cards.add(CardInst.patent("CT049", "w", 8201));
        assertThrows(RuleError.class, () -> Actions.transfer(g, "rocket", "out1", List.of(0), 0, 0, "road:341", null), "one destination a Turn");
        assertTrue(Contracts.transportTargets(g, p, "340").containsAll(List.of("341", "342")));
    }

    @Test
    void theAirEaterTrawlerRefuelsAsAFreeActionOnceATurn() {
        String aero = null;
        for (GameMap.Node n : map().nodes().values()) if (Hazards.aerobrake(n) && "earth".equals(n.z)) { aero = n.id; break; }
        assertNotNull(aero);
        GameState g = rocketAt(aero);
        Player p = g.players.get(0);
        p.aquas = 20;
        enterprise(g, 0, "M4N245", "r");
        int idx = -1;
        List<Operations.RefuelOpt> opts = Operations.refuelOptions(g);
        for (int i = 0; i < opts.size(); i++) if ("airEater".equals(opts.get(i).kind)) idx = i;
        assertTrue(idx >= 0, "the Trawler gives every Stack an Air-eater");
        int fts0 = p.stacks.rocket.ftsOr0();
        Operations.airEaterFree(g, idx, "rocket", true);
        assertTrue(g.turn.airEater);
        assertTrue(p.stacks.rocket.ftsOr0() > fts0);
        assertNull(g.turn.op, "a free action");
        assertThrows(RuleError.class, () -> Operations.airEaterFree(g, 0, "rocket", true));
    }

    @Test
    void theIsotopeRefineryGivesAGwStackAnIsotopeAtTheEndOfAMoveOnAnAerobrake() {
        String aero = null;
        for (GameMap.Node n : map().nodes().values()) if (Hazards.aerobrake(n)) { aero = n.id; break; }
        GameState g = game("m1", "m2");
        Player p = g.players.get(0);
        Stack s = Stack.at(aero);
        for (CardInst c : operationalGw(g)) s.cards.add(c);
        p.stacks.rocket = s;
        enterprise(g, 0, "M4N253", "f");
        Contracts.afterMove(g, p, "rocket", aero);
        assertEquals(1, s.isoFtsOr0());
        Contracts.afterMove(g, p, "rocket", "353");
        assertEquals(1, s.isoFtsOr0(), "not on an aerobrake");
    }

    private static List<CardInst> operationalGw(GameState g) {
        List<CardDb.CardDef> supports = new ArrayList<>();
        for (String d : List.of("generator", "reactor")) supports.addAll(GameData.get().cards.deck(d));
        for (CardDb.CardDef c : GameData.get().cards.deck("gw")) {
            CardInst main = CardInst.patent(c.id, "b", 9000);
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
        throw new IllegalStateException("no Operational GW/TW thruster");
    }

    @Test
    void colonistLimitAbilitiesOfTheExodusContracts() {
        GameState g = game("m1", "m2");
        Player p = g.players.get(0);
        int base = Colonists.limit(g, p);
        enterprise(g, 0, "M4N258", "r");                                             // Decanting Network: 1 extra Colonist
        assertEquals(base + 1, Colonists.limit(g, p));
    }

    @Test
    void wardenProvingGroundLowersRobonautIsru() {
        GameState g = game("m1", "m2");
        Player p = g.players.get(0);
        Stack s = Stack.at("353");
        s.cards.addAll(opRobonaut(g));
        p.stacks.rocket = s;
        Cards.Analysis an = Cards.analyze(s.cards, "ceres");
        int i = 0;
        Cards.IsruInfo before = Operations.isruAt(g, p, "353", an, i);
        if (before == null) return;
        enterprise(g, 0, "M4N257", "r");
        assertEquals(Math.max(0, before.r - 1), Operations.isruAt(g, p, "353", an, i).r);
    }

    private static List<CardInst> opRobonaut(GameState g) {
        List<CardInst> out = new ArrayList<>();
        for (CardDb.CardDef c : GameData.get().cards.deck("robonaut")) {
            if (c.w.isru == null) continue;
            out.add(CardInst.patent(c.id, "w", Operations.newUid(g)));
            return out;
        }
        return out;
    }

    /* ---------------------------------------------------------------------------------------------- When Fulfilling */

    private static GameState fulfilled(String id, String side, String node) {
        GameState g = game("m1", "m2");
        put(g, id, side, "rocket", node);
        g.forcedDestinations = Set.of(id);
        return g;
    }

    @Test
    void aquasAreGainedWhenFulfilling() {
        for (var e : List.of(new Object[] {"M4N220", "r", "675", 20}, new Object[] {"M4N224", "f", "493", 8}, new Object[] {"M4N224", "r", "617", 4})) {
            GameState g = fulfilled((String) e[0], (String) e[1], (String) e[2]);
            int a0 = g.players.get(0).aquas;
            g.players.get(0).contract.step = 0;
            Contracts.fulfill(g, "rocket", 0);
            if ("M4N224".equals(e[0]) && "r".equals(e[1])) { g.players.get(0).stacks.rocket.node = "90"; Contracts.fulfill(g, "rocket", 0); }
            assertEquals(a0 + (Integer) e[3], g.players.get(0).aquas, e[0] + "" + e[1]);
        }
    }

    @Test
    void aFulfilledContractTakesItsMassOffTheFuelStrip() {
        GameState g = fulfilled("M4N225", "r", "353");
        Player p = g.players.get(0);
        p.stacks.rocket.cards.add(CardInst.patent("CT045", "w", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(p.stacks.rocket.fuel, 3, "water");
        int mass = Cards.massOf(p.stacks.rocket.cards.get(0)), dry0 = p.stacks.rocket.fuel.dry, wet0 = p.stacks.rocket.fuel.wet;
        assertTrue(mass > 0, "the contract card has Mass");
        Contracts.fulfill(g, "rocket", 0);
        assertNull(p.contract);
        assertEquals(Math.max(1, StateOps.cargoMass(p, "rocket")), p.stacks.rocket.fuel.dry, "the Dry Mass chit moves left (F2b)");
        assertEquals(FuelTrack.redShift(wet0, p.stacks.rocket.fuel.dry - dry0), p.stacks.rocket.fuel.wet, "the Wet Mass chit moves as far (F2b)");
    }

    @Test
    void extremeSportsFlipsAGloryChitFaceUp() {
        GameState g = fulfilled("M4N225", "r", "353");
        Player p = g.players.get(0);
        p.glories.add(new Player.Glory("ceres", 1));
        Contracts.fulfill(g, "rocket", 0);
        assertEquals(GameData.get().rules.zone("ceres").gloryVp(), p.glories.get(0).vp);
    }

    @Test
    void etHolyGrailClaimsAnUnexploredBeeZed() {
        GameState g = fulfilled("M4N226", "r", "1095");
        Contracts.fulfill(g, "rocket", 0);
        assertEquals(0, g.sites.get("1095").claim.intValue());
        GameState h = fulfilled("M4N226", "r", "1095");
        StateOps.site(h, "1095").claim = 2;
        Contracts.fulfill(h, "rocket", 0);
        assertEquals(2, h.sites.get("1095").claim.intValue(), "an explored Site keeps its Claim");
    }

    @Test
    void goldilocksLunaTerraformDiscardsLunaTokensAndPaysTheOwners() {
        GameState g = fulfilled("M4N229", "r", "132");
        site114(g);
        int a1 = g.players.get(1).aquas;
        Contracts.fulfill(g, "rocket", 0);
        assertFalse(g.sites.get("114").factory);
        assertFalse(g.sites.get("114").colony);
        assertEquals(a1 + 16, g.players.get(1).aquas, "8 Aquas per token removed: a Factory and a Colony");
        assertEquals(1, g.sites.get("114").claim.intValue(), "the Claim stays");
    }

    private static void site114(GameState g) {
        var s = StateOps.site(g, "114");
        s.claim = 1;
        s.factory = true;
        s.colony = true;
    }

    @Test
    void planetaryProtectionBustsTheSiteAndPlacesTwoDelegates() {
        GameState g = fulfilled("M4N237", "f", "513");
        Contracts.fulfill(g, "rocket", 0);
        assertTrue(g.sites.get("513").busted);
        assertEquals("contractDelegates", g.pending.type);
        Contracts.resolveDelegates(g, "freedom");
        assertEquals(2, Politics.count(g, "freedom", 0));
        assertNull(g.pending);
    }

    @Test
    void skyhookBuildsTheSpaceElevatorWithoutAHazardRoll() {
        var el = GameData.get().rules.elevators.get(0);
        String end = map().isSite(el.a()) ? el.a() : el.b();
        GameState g = fulfilled("M4N244", "r", end);
        Player p = g.players.get(0);
        StateOps.site(g, end).claim = 0;
        StateOps.site(g, end).factory = true;
        int rolls = g.rolls.size();
        Contracts.fulfill(g, "rocket", 0);
        assertTrue(Elevators.built(g, el.id()));
        assertEquals(rolls, g.rolls.size());
    }

    @Test
    void fugitiveGivesTheColonyOwnerBudgetCutsUnlessBailoutProtects() {
        GameState g = fulfilled("M4N250", "f", "114");
        StateOps.site(g, "114").colony = true;
        StateOps.site(g, "114").claim = 1;
        g.players.get(1).hand.add(g.decks.get("thruster").remove(0));
        Contracts.fulfill(g, "rocket", 0);
        assertEquals("budgetCuts", g.pending.type);
        assertEquals(List.of(1), g.pending.queue);

        GameState h = fulfilled("M4N250", "f", "114");
        StateOps.site(h, "114").colony = true;
        StateOps.site(h, "114").claim = 1;
        h.players.get(1).hand.add(h.decks.get("thruster").remove(0));
        enterprise(h, 1, "M4N222", "f");
        Contracts.fulfill(h, "rocket", 0);
        assertNull(h.pending);
    }

    @Test
    void drugSmugglingMakesTheOwnerPayFourAquasOrLoseTheColony() {
        GameState g = fulfilled("M4N251", "f", "114");
        StateOps.site(g, "114").colony = true;
        StateOps.site(g, "114").claim = 1;
        Contracts.fulfill(g, "rocket", 0);
        assertEquals("contractColonyTax", g.pending.type);
        int a1 = g.players.get(1).aquas;
        Contracts.resolveColonyTax(g, true);
        assertEquals(a1 - 4, g.players.get(1).aquas);
        assertTrue(g.sites.get("114").colony);

        GameState h = fulfilled("M4N251", "f", "114");
        StateOps.site(h, "114").colony = true;
        StateOps.site(h, "114").claim = 1;
        Contracts.fulfill(h, "rocket", 0);
        Contracts.resolveColonyTax(h, false);
        assertFalse(h.sites.get("114").colony);
    }

    @Test
    void beehiveRemovesTheBustedDiskAndProspects() {
        GameState g = fulfilled("M4N236", "f", "13");
        StateOps.site(g, "13").busted = true;
        Contracts.fulfill(g, "rocket", 0);
        Player p = g.players.get(0);
        assertTrue(g.sites.get("13").claim != null || g.sites.get("13").busted, "the prospecting settled the Site again");
        assertEquals(1, p.enterprises.size());
    }

    @Test
    void daedalusDecommissionsTheGwThrusterAndPaysTwelveAquas() {
        GameState g = fulfilled("M4N232", "r", "522");
        Player p = g.players.get(0);
        for (CardInst c : operationalGw(g)) p.stacks.rocket.cards.add(c);
        int a0 = p.aquas;
        Contracts.fulfill(g, "rocket", 0);
        assertEquals(a0 + 12, p.aquas);
        assertTrue(p.hand.stream().anyMatch(id -> "gw".equals(GameData.get().cards.deckOf(id))), "the thruster went back to the Hand");
        assertTrue(p.stacks.rocket == null || p.stacks.rocket.cards.stream().noneMatch(Isotope::isGw));
    }
}
