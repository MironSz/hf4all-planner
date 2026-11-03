package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 2: Bernal promotion, the Lab, and the abilities of the 10 Bernals (2A3b, 2A3c, 2B3i, 2B4); also the Colonist supports and the air-eater (2C3, 2C4). */
class BernalAbilitiesTest {

    private static final String ANTIMATTER = "M2B170", CANCER = "M2B171", CLIMATE = "M2B172", COLLIMATOR = "M2B173", DIPLOMATIC = "M2B174",
            LOFSTROM = "M2B175", PHARMA = "M2B176", SOLARCELL = "M2B177", GEOELEV = "M2B178", TOURISM = "M2B179";
    private static final String GEN = "CG105", RAD = "CD092", MOTH = "CT048", MALCOLM = "M2C183", ROCKRATS = "M2C188", RENTAL = "M2C187";
    private static final String LEO = "90", CYCLER = "91", GEO = "96", L1 = "80", PHOBOS = "260", NEAR_PHOBOS = "152", VAN_ALLEN = "92";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(List<String> modules) {
        return StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), modules);
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** An Anchored Bernal of {@code p} (set up directly) with its card on {@code side}. */
    private static Stack anch(GameState g, Player p, String key, String id, String side, String node) {
        Stack s = Stack.at(node);
        s.cards.add(card(g, id, side));
        s.anchored = Operations.newUid(g);
        p.stacks.set(key, s);
        return s;
    }

    private static void factory(GameState g, String site, int owner) {
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = owner;
    }

    private static void sync(GameState g) { StateOps.cleanupStacks(g, g.players.get(0)); }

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

    /** A Space (no Site, lander burn or Hazard) with a Site matching {@code want} Adjacent to it; {site, space}. */
    private static String[] spaceNext(Predicate<GameMap.Node> want) {
        GameMap m = GameData.get().map;
        for (var n : m.nodes().values()) {
            if (n.isSite() || n.land > 0 || n.haz != null || "radhaz".equals(n.t) || "decorative".equals(n.t)) continue;
            for (String s : m.adjacentSites(n.id)) if (want.test(m.node(s))) return new String[] {s, n.id};
        }
        throw new IllegalStateException("no such Space");
    }

    private static Stack supports(GameState g, Player p, String key, String id, String node) {
        Stack s = Stack.at(node);
        s.cards.add(card(g, id, "w"));
        s.cards.add(card(g, GEN, "b"));
        s.cards.add(card(g, RAD, "w"));
        p.stacks.set(key, s);
        StateOps.syncFuelDry(p, key);
        return s;
    }

    /* ------------------------------------------------------------------ an Anchored Bernal has no Fuel Strip (2A5) */

    @Test
    void anAnchoredBernalHeavierThanTheFuelStripShowsItsThrustOptions() {
        GameState g = game(List.of("m0", "m1", "m2"));
        Player p = cur(g);
        Stack s = anch(g, p, BernalStack.KALPANA, ANTIMATTER, "w", CYCLER);
        s.cards.add(card(g, MOTH, "w"));
        while (StateOps.cargoMass(p, BernalStack.KALPANA) <= FuelTrack.MAX_MASS) s.cards.add(card(g, RAD, "w"));
        assertFalse(Movement.thrustOptions(g, null, BernalStack.KALPANA).isEmpty());
    }

    /* ------------------------------------------------------------------ promotion (2A3b) and the Lab (2A3c) */

    @Test
    void aBernalPromotesOnlyAnchoredNextToAColonyOfItsDome() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        String[] where = spaceNext(n -> n.sub);
        Stack s = anch(g, p, "kalpana", CANCER, "w", where[1]); // dome: submarine
        assertTrue(Promotion.options(g).isEmpty(), "no Colony yet");
        Site site = StateOps.site(g, where[0]);
        site.factory = true;
        site.claim = p.idx;
        assertTrue(Promotion.options(g).isEmpty(), "a Factory is no Colony");
        site.colony = true;
        var opts = Promotion.options(g);
        assertEquals(1, opts.size());
        assertEquals("kalpana", opts.get(0).key);
        assertTrue(opts.get(0).why.contains("Submarine"));
        s.anchored = null;
        assertTrue(Promotion.options(g).isEmpty(), "only while Anchored");
        s.anchored = Operations.newUid(g);
        Promotion.promote(g, 0, null);
        assertEquals("p", s.cards.get(0).side);
        assertEquals(2, Colonists.limit(g, p), "a promoted Bernal supports 2 Colonists");
        assertEquals(2, Colonists.count(p), "exomigration fills the new limit");
    }

    @Test
    void aWrongDomeOrAnOpponentsColonyNeedsNothingOrPermission() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        String[] where = spaceNext(n -> n.astro && !n.sub);
        anch(g, p, "kalpana", CANCER, "w", where[1]); // submarine dome, the Colony is astrobiological
        Site site = StateOps.site(g, where[0]);
        site.factory = true;
        site.colony = true;
        site.claim = 1 - g.current;
        assertTrue(Promotion.options(g).stream().noneMatch(o -> o.key.equals("kalpana")), "the dome does not match");
        GameState h = game(List.of("m2"));
        String[] w2 = spaceNext(n -> n.sub);
        anch(h, cur(h), "kalpana", CANCER, "w", w2[1]);
        Site s2 = StateOps.site(h, w2[0]);
        s2.factory = true;
        s2.colony = true;
        s2.claim = 1 - h.current;
        var o = Promotion.options(h).get(0);
        assertEquals(1 - h.current, o.owner, "an opponent's Colony needs their permission (N6)");
        assertThrows(RuleError.class, () -> Promotion.promote(h, 0, null));
        Promotion.promote(h, 0, "permission");
        assertEquals("p", cur(h).stacks.kalpana.cards.get(0).side);
    }

    @Test
    void aPromotedAnchoredBernalIsALabForColonistsAndInM1M2ForFreightersAndGwCards() {
        GameState g = game(List.of("m1", "m2"));
        Player p = cur(g);
        Stack s = anch(g, p, "kalpana", ANTIMATTER, "p", CYCLER);
        CardInst colonist = card(g, MALCOLM, "w");
        s.cards.add(colonist);
        CardInst freighter = card(g, "M1F167", "b");
        s.cards.add(freighter);
        var opts = Promotion.options(g);
        assertEquals(2, opts.size(), "both promote at the Lab regardless of their dome type");
        assertTrue(opts.stream().allMatch(o -> o.why.equals("Lab")));
        Promotion.promote(g, opts.stream().filter(x -> x.card.equals(MALCOLM)).findFirst().map(opts::indexOf).orElseThrow(), null);
        assertEquals("p", colonist.side);
        // An unpromoted (White-Side) Bernal is no Lab.
        GameState n = game(List.of("m2"));
        Stack u = anch(n, cur(n), "kalpana", ANTIMATTER, "w", CYCLER);
        u.cards.add(card(n, MALCOLM, "w"));
        assertTrue(Promotion.options(n).isEmpty());
        assertTrue(Promotion.labAt(cur(g), CYCLER));
    }

    @Test
    void aPromotedHomeBernalKeepsItsHomeAttributesButLosesTheHomeAbility() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack s = anch(g, p, "kalpana", ANTIMATTER, "w", CYCLER);
        assertTrue(BernalAbilities.has(g, p, "crewReactorX"));
        s.cards.get(0).side = "p";
        assertTrue(BernalStack.hasHome(p), "still the Home Bernal (the Bank)");
        assertTrue(StateOps.privilegeActive(g, p, p.privilege), "the privilege stays unlocked");
        assertFalse(BernalAbilities.has(g, p, "crewReactorX"), "the HOME ability is gone");
        assertTrue(BernalAbilities.has(g, p, "crewReactorAny"));
    }

    /* ------------------------------------------------------------------ the abilities */

    @Test
    void antimatterFactoryGivesTheCrewAnOnBoardReactor() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack s = anch(g, p, "kalpana", ANTIMATTER, "w", CYCLER);
        CardInst crew = p.stacks.leo.cards.get(0);
        s.cards.add(p.stacks.leo.cards.remove(0));
        sync(g);
        assertEquals(List.of("exotic"), Cards.stats(crew).prov.reactor, "Home: an On-Board Nuclear X reactor");
        assertTrue(Cards.provides(Cards.stats(crew), "reactor", List.of("exotic")), "it supports an exotic-reactor thruster");
        s.cards.get(0).side = "p";
        sync(g);
        assertTrue(Cards.stats(crew).prov.reactor.containsAll(List.of("stationary", "burst", "exotic")), "Purple: the \"ANY\" reactor");
        s.anchored = null;
        sync(g);
        assertNull(Cards.stats(crew).prov, "not Anchored: nothing");
        // A White-Side ability is HOME only: a plain Anchored Bernal gives nothing.
        factory(g, PHOBOS, 1);
        GameState h = game(List.of("m2"));
        factory(h, PHOBOS, 1);
        anch(h, cur(h), "kalpana", ANTIMATTER, "w", NEAR_PHOBOS);
        sync(h);
        assertNull(Cards.stats(cur(h).stacks.leo.cards.get(0)).prov);
    }

    @Test
    void cancerHospitalMakesYouImmuneToBudgetCutsAndTheLabAddsVpAndRadHardness() {
        GameState g = game(List.of("m2"));
        Player p = cur(g), q = g.players.get(1 - g.current);
        anch(g, p, "kalpana", CANCER, "w", CYCLER);
        p.hand.add(GEN);
        q.hand.add(GEN);
        int yellow = -1;
        for (int i = 0; i < 12; i++) if ("yellow".equals(GameData.get().rules.seasonAt(i))) { yellow = i; break; }
        g.cyclePos = yellow;
        rig(g, 5);
        Events.eventRoll(g);
        assertNotNull(g.pending);
        assertEquals(List.of(q.idx), g.pending.queue, "the Cancer Hospital's owner is immune");
        // Purple: +1 token VP per Colony dome, rad-hard 7 for the Crew and Human Colonists.
        GameState h = game(List.of("m2"));
        Player hp = cur(h);
        Stack s = anch(h, hp, "kalpana", CANCER, "p", CYCLER);
        CardInst crew = hp.stacks.leo.cards.get(0);
        s.cards.add(hp.stacks.leo.cards.remove(0));
        CardInst human = card(h, MALCOLM, "w");
        CardInst robot = card(h, "M2C194", "b");
        s.cards.add(human);
        s.cards.add(robot);
        factory(h, siteId("S"), hp.idx);
        StateOps.site(h, siteId("S")).colony = true;
        sync(h);
        assertTrue(Cards.stats(crew).radOr0() >= 7);
        assertEquals(7, Cards.stats(human).radOr0(), "a Human Colonist (rad 3) is raised to 7");
        assertEquals(Cards.sideStats("M2C194", "b").radOr0(), Cards.stats(robot).radOr0(), "a Robot is not");
        assertEquals(2, BernalAbilities.bonusVp(h, hp), "1 per Colony dome: the Site's and the Anchored Bernal's");
        assertEquals(2, Events.score(h, hp.idx).bernal);
    }

    private static String siteId(String spec) {
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && spec.equals(n.spec) && n.syn == null) return n.id;
        throw new IllegalStateException(spec);
    }

    @Test
    void climateControlMakesYouTheFirstPlayerAtL1AndTheLabScoresDirtsides() {
        GameState g = game(List.of("m2"));
        int base = g.firstPlayer;
        Player other = g.players.get(1 - base);
        Stack s = anch(g, other, "kalpana", CLIMATE, "w", CYCLER);
        sync(g);
        assertEquals(base, g.firstPlayer, "only at the L1 Home Orbit");
        s.node = L1;
        sync(g);
        assertEquals(other.idx, g.firstPlayer, "always the 1st Player, superseding the claimant");
        assertEquals(Integer.valueOf(base), g.firstBase);
        s.anchored = null;
        sync(g);
        assertEquals(base, g.firstPlayer, "restored");
        assertNull(g.firstBase);
        // Purple: +2 VP per Dirtside for this Bernal.
        GameState h = game(List.of("m2"));
        factory(h, PHOBOS, 1);
        Stack ps = anch(h, cur(h), "kalpana", CLIMATE, "p", NEAR_PHOBOS);
        assertEquals(2, BernalAbilities.bonusVp(h, cur(h)));
        assertEquals(2, Events.score(h, cur(h).idx).bernal);
        ps.cards.get(0).side = "w";
        assertEquals(0, BernalAbilities.bonusVp(h, cur(h)));
    }

    @Test
    void collimatorGivesThePowersatPrivilegeAndThePurpleOneAPushBonusPivot() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack r = Stack.at(LEO);
        r.cards.add(card(g, MOTH, "w"));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 4, "water");
        assertFalse(StateOps.hasPowersat(g, p));
        Stack s = anch(g, p, "kalpana", COLLIMATOR, "w", CYCLER);
        assertTrue(StateOps.privilegeActive(g, p, "powersat"));
        assertTrue(StateOps.hasPowersat(g, p));
        Movement.Plan white = Movement.plan(g, 0, false, null);
        assertTrue(white.pushed);
        assertEquals(0, white.pivots, "Home: the privilege only");
        s.cards.get(0).side = "p";
        Movement.Plan purple = Movement.plan(g, 0, false, null);
        assertEquals(1, purple.pivots, "Purple: a push also gives a Bonus Pivot");
        g.anarchy = true;
        assertFalse(StateOps.privilegeActive(g, p, "powersat"), "a privilege: lost in Anarchy");
    }

    @Test
    void pharmaceuticsGivesSkunkworksAndThePurpleSideImposesTheAcademiaLimit() {
        GameState g = game(List.of("m2"));
        Player p = cur(g), q = g.players.get(1 - g.current);
        Stack s = anch(g, p, "kalpana", PHARMA, "w", CYCLER);
        assertTrue(StateOps.privilegeActive(g, p, "skunkworks"));
        for (int i = 0; i < 4; i++) p.hand.add(GEN);
        assertTrue(Operations.canBid(g, p.idx), "Skunkworks: no academia limit");
        // The opponent has Skunkworks through their own Home Bernal; the Purple-Side takes it away.
        anch(g, q, "kalpana", PHARMA, "w", CYCLER);
        for (int i = 0; i < 4; i++) q.hand.add(GEN);
        assertTrue(Operations.canBid(g, q.idx));
        s.cards.get(0).side = "p";
        assertFalse(Operations.canBid(g, q.idx), "the Pharmaceutics Lab imposes the limit on all others");
        assertTrue(Operations.canBid(g, p.idx), "but not on its owner");
    }

    @Test
    void solarCellFactoryAddsNetThrustToSolarPoweredSpacecraft() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack r = Stack.at(LEO);
        r.cards.add(card(g, MOTH, "w"));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 4, "water");
        int base = Movement.plan(g, 0, false, null).net;
        Stack s = anch(g, p, "kalpana", SOLARCELL, "w", CYCLER);
        assertEquals(base + 1, Movement.plan(g, 0, false, null).net, "Home: +1");
        s.cards.get(0).side = "p";
        assertEquals(base + 2, Movement.plan(g, 0, false, null).net, "Purple: +2");
    }

    @Test
    void lofstromLoopBoostsToTheHomeBernalWithoutDoublingAndNeedsAnEpicHazardToAnchor() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        anch(g, p, "kalpana", LOFSTROM, "w", CYCLER);
        p.hand.add(GEN);
        p.aquas = 30;
        int mass = Operations.boostCost(g, List.of(new Operations.BoostItem(0, null)));
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)), null, true);
        assertEquals(30 - mass, p.aquas, "no doubling");
        // Anchoring in a Home Orbit: an Epic Hazard Roll. A 1 decommissions the generator and the anchoring fails (the Operation is spent).
        GameState f = game(List.of("m2"));
        Stack s = supports(f, cur(f), "kalpana", LOFSTROM, CYCLER);
        assertTrue(BernalStack.anchorOpt(f, cur(f), "kalpana", false).epicHazard);
        rig(f, 1);
        BernalStack.anchor(f, "kalpana", false);
        assertFalse(BernalStack.isAnchored(cur(f).stacks.kalpana), "the anchoring failed");
        assertEquals("anchor", f.turn.op);
        assertTrue(s.cards.stream().noneMatch(c -> GEN.equals(c.id)), "the generator was decommissioned");
        assertTrue(cur(f).hand.contains(GEN));
        // A roll above 1 anchors.
        GameState ok = game(List.of("m2"));
        supports(ok, cur(ok), "kalpana", LOFSTROM, CYCLER);
        rig(ok, 4);
        BernalStack.anchor(ok, "kalpana", false);
        assertTrue(BernalStack.isAnchored(cur(ok).stacks.kalpana));
        // FINAO buys safety.
        GameState fin = game(List.of("m2"));
        supports(fin, cur(fin), "kalpana", LOFSTROM, CYCLER);
        int a = cur(fin).aquas;
        BernalStack.anchor(fin, "kalpana", false, false, true);
        assertTrue(BernalStack.isAnchored(cur(fin).stacks.kalpana));
        assertEquals(a - Actions.finaoCost(fin, cur(fin)) + 2, cur(fin).aquas, "FINAO paid; the Secretary-General is paid 2 Aquas for the Home Bernal");
        // No Epic Hazard for another Bernal, and none outside a Home Orbit.
        GameState n = game(List.of("m2"));
        supports(n, cur(n), "kalpana", ANTIMATTER, CYCLER);
        assertFalse(BernalStack.anchorOpt(n, cur(n), "kalpana", false).epicHazard);
    }

    @Test
    void geoElevatorBoostsWithoutDoublingOnlyInGeoAndHooksTheElevator() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        anch(g, p, "kalpana", GEOELEV, "w", CYCLER);
        p.hand.add(GEN);
        p.aquas = 30;
        int mass = Operations.boostCost(g, List.of(new Operations.BoostItem(0, null)));
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)), null, true);
        assertEquals(30 - 2 * mass, p.aquas, "not in GEO: doubled as usual");
        GameState geo = game(List.of("m2"));
        anch(geo, cur(geo), "kalpana", GEOELEV, "w", GEO);
        cur(geo).hand.add(GEN);
        cur(geo).aquas = 30;
        Operations.boost(geo, List.of(new Operations.BoostItem(0, null)), null, true);
        assertEquals(30 - mass, cur(geo).aquas, "in GEO: no doubling");
        GameState h = game(List.of("m2"));
        supports(h, cur(h), "kalpana", GEOELEV, GEO);
        assertTrue(BernalAbilities.buildsGeoElevator(h, cur(h), "kalpana"), "hook for the GEO Space Elevator (shared M1+M2 part)");
        assertTrue(BernalStack.anchorOpt(h, cur(h), "kalpana", false).epicHazard);
    }

    @Test
    void theLofstromAndGeoLabsTreatLanderBurnsAsNormalBurnSpaces() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        String site = "35"; // Venus Aerostat: an Atmospheric Site under lander burns 1484, 1483, 1482 (the ascent ends at Low Venus Orbit 1481)
        factory(g, site, p.idx);
        Stack r = Stack.at(site);
        r.cards.add(card(g, MOTH, "w"));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 10, "water");
        // Without the ability factory-assist cannot enter a lander burn at all (H6c).
        assertFalse(BernalAbilities.has(g, p, "landerNormal"));
        Movement.start(g, 0, false, null);
        var plain = Movement.options(g).stream().filter(o -> o.to.equals("1484")).findFirst().orElseThrow();
        assertFalse(plain.legal);
        assertTrue(plain.reason.contains("rocketplane"), "an Atmospheric Site: only the acetylene rocketplane may enter one lander burn: " + plain.reason);
        Movement.cancel(g);
        // A promoted Lofstrom Loop (or GEO Elevator) Lab: the factory-assisted liftoff goes up through the lander burns as normal Burn Spaces.
        Stack lab = anch(g, p, "kalpana", LOFSTROM, "p", CYCLER);
        assertTrue(BernalAbilities.has(g, p, "landerNormal"));
        Movement.start(g, 0, false, null);
        int net = g.move.net;
        var first = Movement.options(g).stream().filter(o -> o.to.equals("1484")).findFirst().orElseThrow();
        assertTrue(first.legal, "the liftoff may enter the lander burn: " + first.reason);
        assertTrue(first.flags.stream().anyMatch(f -> f.contains("Factory-assisted liftoff")), first.flags.toString());
        assertTrue(first.flags.stream().noneMatch(f -> f.contains("Lander burn (no bonus burns")), "paid as a normal Burn Space: " + first.flags);
        assertTrue(Boolean.TRUE.equals(first.cantStop), "but it cannot be halted in");
        Movement.step(g, "1484", new Movement.StepChoices());
        assertTrue(Boolean.TRUE.equals(g.move.assisted));
        String at = "1484";
        for (String next : List.of("1483", "1482", "1481")) {
            var o = Movement.options(g).stream().filter(x -> x.to.equals(next)).findFirst();
            if (o.isEmpty() || !o.get().legal) break;
            Movement.step(g, next, new Movement.StepChoices());
            at = next;
        }
        assertTrue(at.equals("1482") || at.equals("1481"), "went on through the lander burns: " + at);
        assertEquals(Math.min(net, g.move.burnsUsed), g.move.burnsUsed, "each lander burn used one normal burn of the net thrust " + net);
        assertTrue(g.move.burnsUsed >= 3, "three burns up: " + g.move.burnsUsed);
        assertEquals("1481", at, "the ascent ends in Low Venus Orbit, the first Space that can be stopped in");
        assertTrue(Movement.canEnd(g).ok);
        Movement.end(g);
        assertEquals("1481", p.stacks.rocket.node);
    }
    @Test
    void aFactoryAssistedLandingMayFollowALanderBurnWithTheLofstromOrGeoLab() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        factory(g, "35", p.idx);
        Stack r = Stack.at("1481"); // Low Venus Orbit, above the lander burns
        r.cards.add(card(g, MOTH, "w"));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 10, "water");
        anch(g, p, "kalpana", GEOELEV, "p", CYCLER);
        assertTrue(BernalAbilities.has(g, p, "landerNormal"));
        Movement.start(g, 0, false, null);
        for (String next : List.of("1482", "1483", "1484")) Movement.step(g, next, new Movement.StepChoices());
        var land = Movement.options(g).stream().filter(o -> o.to.equals("35")).findFirst().orElseThrow();
        assertTrue(land.legal, "a landing at the Factory after the lander burns: " + land.reason);
        assertTrue(Boolean.TRUE.equals(land.factoryLanding), land.flags.toString());
        Movement.step(g, "35", new Movement.StepChoices());
        assertEquals("35", p.stacks.rocket == null ? "35" : p.stacks.rocket.node);
    }

    @Test
    void tourismCyclerLetsASpacecraftForgoBeltRollsInTheEarthZone() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack r = Stack.at(CYCLER);
        r.cards.add(card(g, MOTH, "w"));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 6, "water");
        Movement.PlanOpts skip = new Movement.PlanOpts();
        skip.beltSkip = true;
        assertThrows(RuleError.class, () -> Movement.start(g, 0, false, skip), "nobody has a Tourism Cycler");
        Movement.start(g, 0, false, null);
        var belt = Movement.options(g).stream().filter(o -> o.to.equals(VAN_ALLEN)).findFirst().orElseThrow();
        assertTrue(belt.flags.stream().anyMatch(f -> f.contains("Belt Roll")), belt.flags.toString());
        Movement.cancel(g);
        // The owner designates their own Spacecraft; another player's Tourism Cycler needs their permission, which the mover claims.
        Player q = g.players.get(1 - g.current);
        anch(g, q, "kalpana", TOURISM, "w", CYCLER);
        Movement.start(g, 0, false, skip);
        var free = Movement.options(g).stream().filter(o -> o.to.equals(VAN_ALLEN)).findFirst().orElseThrow();
        assertTrue(free.flags.stream().anyMatch(f -> f.contains("no Belt Roll")), free.flags.toString());
        assertTrue(free.flags.stream().noneMatch(f -> f.startsWith("Radiation Belt: Belt Roll")));
        assertTrue(g.move.beltSkip);
    }

    @Test
    void diplomaticIsAModule0AbilityAndEveryBernalShowsItsAbilityLine() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        anch(g, p, "kalpana", DIPLOMATIC, "w", CYCLER);
        Stack t = supports(g, p, "stanford", TOURISM, "20");
        var lines = BernalAbilities.lines(g, p);
        assertEquals(2, lines.size());
        var dip = lines.stream().filter(l -> l.card().equals(DIPLOMATIC)).findFirst().orElseThrow();
        assertFalse(dip.active());
        assertTrue(dip.why().contains("Module 0"));
        var tour = lines.stream().filter(l -> l.card().equals(TOURISM)).findFirst().orElseThrow();
        assertFalse(tour.active());
        assertTrue(tour.why().contains("not Anchored"));
        t.anchored = Operations.newUid(g);
        factory(g, PHOBOS, 1);
        t.node = NEAR_PHOBOS;
        var tour2 = BernalAbilities.lines(g, p).stream().filter(l -> l.card().equals(TOURISM)).findFirst().orElseThrow();
        assertTrue(tour2.why().contains("HOME"), "a White-Side ability needs the Home Bernal");
        ViewModel v = ViewModel.of(g);
        assertEquals(2, v.bernalAbilities.size());
        assertTrue(v.abilityKeys.get(p.idx).contains("module0") == false);
    }

    @Test
    void everyBernalCardHasItsAbilitiesListed() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        String[] ids = {ANTIMATTER, CANCER, CLIMATE, COLLIMATOR, DIPLOMATIC, LOFSTROM, PHARMA, SOLARCELL, GEOELEV, TOURISM};
        for (String id : ids) {
            for (String side : List.of("w", "p")) {
                p.stacks.kalpana = null;
                Stack s = anch(g, p, "kalpana", id, side, GEO);
                var line = BernalAbilities.lines(g, p).get(0);
                assertNotNull(line.text(), id + side);
                assertTrue(line.active() || line.why() != null, id + side);
            }
        }
    }

    /* ------------------------------------------------------------------ the gaps: 2C3, the air-eater */

    @Test
    void aColonistsOnBoardReactorSupportsAnIndustrializationAndIsDecommissionedWithoutAFelony() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        String site = siteId("S");
        StateOps.site(g, site).claim = p.idx;
        Stack out = Stack.at(site);
        out.cards.add(card(g, "CB060", "w"));  // Kuck Mosquito: needs a burst reactor
        out.cards.add(card(g, "CF068", "w"));  // Atomic Layer Deposition: needs an electric generator
        out.cards.add(card(g, GEN, "b"));
        CardInst miners = card(g, ROCKRATS, "w"); // Rock Rats Miners' Union: an on-board burst reactor
        out.cards.add(miners);
        p.stacks.out1 = out;
        var opts = Operations.industrializeOptions(g);
        assertEquals(1, opts.size(), "the Colonist's reactor makes the robonaut Operational");
        g.colonists = new ArrayList<>(List.of("M2C181"));
        Operations.industrialize(g, 0, 0, 1);
        assertTrue(StateOps.site(g, site).factory);
        assertFalse(g.turn.felony, "not a Felony");
        assertTrue(g.colonists.contains(ROCKRATS), "the Human Colonist went to the bottom of the queue");
    }

    @Test
    void anAirEaterColonistScoopsFuelAtAnAerobrakeLikeTheCoreCards() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack r = Stack.at("98"); // an aerobrake Hazard
        r.cards.add(card(g, RENTAL, "p")); // Rental Body Guild: air-eater, a thrust triangle
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        assertTrue(Operations.refuelOptions(g).stream().anyMatch(o -> "airEater".equals(o.kind)), "the generic air-eater scoop works for a Colonist card");
        r.cards.clear();
        r.cards.add(card(g, "M2C183", "w"));
        assertTrue(Operations.refuelOptions(g).stream().noneMatch(o -> "airEater".equals(o.kind)));
    }
}
