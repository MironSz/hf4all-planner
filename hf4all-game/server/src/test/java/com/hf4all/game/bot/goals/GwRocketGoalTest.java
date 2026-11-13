package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.FreeActions;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Change 105: the GW rocket made at our Factory of its type, fuelled with isotopes there, never mixed down to water. */
class GwRocketGoalTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String GW = "M1W156"; // Salt-water Zubrin: Black-Side S, thrust 14 at 1/2 isotope per Burn

    /** Two seats, Modules 0-2, the Rocket with the Crew standing on our S Factory (no Synodic comet). */
    private static GameState atSFactory() {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        Player p = g.players.get(0);
        String site = null;
        for (GameMap.Node n : GameData.get().map.sites()) if ("S".equals(n.spec) && n.syn == null && n.size < 6) { site = n.id; break; }
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = 0;
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        StateOps.syncFuelDry(p, loc.key());
        p.stacks.rocket = Stack.at(site);
        p.stacks.rocket.cards.add(crew);
        StateOps.syncRocketDry(p);
        for (List<String> d : g.decks.values()) d.remove(GW);
        return g;
    }

    private static GoalContext ctx(GwRocketGoal goal) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal));
        return planner.context();
    }

    /** Change 116: a GW on top that no Factory of ours makes, one further down that our S Factory makes: the goal is active and cycles the deck. */
    @Test
    void aGwFurtherDownTheDeckIsCycledTo() {
        GameState g = atSFactory();
        List<String> deck = g.decks.get(com.hf4all.game.engine.Isotope.DECK);
        String other = deck.stream().filter(id -> !"S".equals(GameData.get().cards.def(id).b.spec)).findFirst().orElseThrow();
        deck.remove(other);
        deck.add(0, other);
        assertTrue(deck.stream().anyMatch(id -> "S".equals(GameData.get().cards.def(id).b.spec)), "an S GW below: " + deck);
        assertFalse(GoodRocketGoal.gwUsable(g, 0), "the top is not made here");
        GwRocketGoal goal = new GwRocketGoal(PARAMS);
        GoalContext c = ctx(goal);
        assertTrue(goal.active(g, 0));
        List<Boost> bs = goal.boosts(g, 0, c);
        assertTrue(bs.stream().anyMatch(b -> com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.NAME.equals(b.to()) && "yes".equals(b.params().get("cycle"))), "the cycle: " + bs);
        // No GW our Factories make left in the deck: change 160 - the goal stays active and asks the network for a Factory of a type still in the deck.
        deck.removeIf(id -> "S".equals(GameData.get().cards.def(id).b.spec));
        GwRocketGoal after = new GwRocketGoal(PARAMS);
        assertTrue(after.active(g, 0));
        String type = GwRocketGoal.factoryType(g, 0, PARAMS);
        assertTrue(type != null && !"S".equals(type), "another GW type: " + type);
        assertTrue(after.boosts(g, 0, ctx(after)).stream().anyMatch(b -> FactoryNetworkGoal.ID.equals(b.to()) && type.equals(b.params().get("type")) && "yes".equals(b.params().get(FactoryNetworkGoal.GW_ASK))));
    }

    /**
     * Change 146: a Claim of ours on an S Site without its Factory yet (the Factory on the way): the goal wakes and researches the S GW on
     * top for it; a GW of that type in the Hand is kept at any year; with no Claim and no Factory the goal sleeps.
     */
    @Test
    void aGwIsResearchedForTheFactoryOnTheWay() {
        GameState g = atSFactory();
        Site s = null;
        for (String id : StateOps.siteIds(g)) { Site x = g.sites.get(id); if (x != null && x.factory) s = x; }
        s.factory = false; // our Claim, the Factory still to come
        List<String> deck = g.decks.get(com.hf4all.game.engine.Isotope.DECK);
        String sGw = deck.stream().filter(id -> "S".equals(GameData.get().cards.def(id).b.spec)).findFirst().orElseThrow();
        deck.remove(sGw);
        deck.add(0, sGw);
        assertFalse(GoodRocketGoal.gwUsable(g, 0), "no Factory of ours makes it yet");
        GwRocketGoal goal = new GwRocketGoal(PARAMS);
        GoalContext c = ctx(goal);
        assertTrue(goal.active(g, 0), "the Factory on the way wakes the goal");
        List<Boost> bs = goal.boosts(g, 0, c);
        assertTrue(bs.stream().anyMatch(b -> com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.NAME.equals(b.to())
                && (sGw.equals(b.params().get("card")) || "yes".equals(b.params().get("cycle")))), "the research for it: " + bs);
        g.players.get(0).hand.add(deck.remove(0));
        g.year = g.config.cycles * 12 - 2;
        GwRocketGoal late = new GwRocketGoal(PARAMS);
        ctx(late);
        assertTrue(late.active(g, 0), "a GW for the Factory on the way keeps the goal awake");
        assertTrue(late.cardValue(g, 0, sGw) > 0, "and is kept, late as it is");
        s.claim = null;
        GwRocketGoal none = new GwRocketGoal(PARAMS);
        ctx(none);
        assertFalse(none.active(g, 0), "no Claim, no Factory: asleep");
    }

    /**
     * Change 146, the user's rule: the Rocket with the kit on the way to (here: on) a Site counts for the GW only when its prospect is sure
     * (a Claim at 100%); an uncertain Site counts for nothing.
     */
    @Test
    void onlyASureProspectCountsAsTheFactoryOnTheWay() {
        GameState g = RaygunClusterTest.scenario(RaygunClusterTest.KIT, 10);
        int me = g.current;
        Player p = g.players.get(me);
        FactoryKitGoal.Kit kit = FactoryKitGoal.kitIn(g, me, p.stacks.rocket, "earth");
        String sure = null, unsure = null;
        for (GameMap.Node n : GameData.get().map.sites()) {
            if (n.spec == null || g.sites.get(n.id) != null && (g.sites.get(n.id).claim != null || g.sites.get(n.id).factory)) continue;
            p.stacks.rocket.node = n.id;
            ProspectOdds.Reading r = ProspectOdds.now(g, me, p.stacks.rocket, kit).read(n.id, t -> true);
            if (r.targets().size() != 1 || !r.targets().contains(n.id)) continue;
            if (r.pAny() >= 1 - 1e-9 && sure == null) sure = n.id;
            if (r.pAny() < 0.9 && unsure == null) unsure = n.id;
        }
        assertTrue(sure != null && unsure != null, "a sure and an unsure Site: " + sure + " " + unsure);
        p.stacks.rocket.node = sure;
        assertEquals(java.util.Set.of(GameData.get().map.node(sure).spec), new GwRocketGoal(PARAMS).plannedTypes(g, me), "on a sure Site");
        p.stacks.rocket.node = unsure;
        assertTrue(new GwRocketGoal(PARAMS).plannedTypes(g, me).isEmpty(), "on an unsure Site");
    }

    /**
     * Sim-vs-real 01 (seed 7 P0 Y41-Y44): reading the prospect of a Site the Rocket is flying to (the GW goal's sure target) leaves the Rocket
     * where it stands - the read once moved the live stack onto the Site, the planner's position had the Rocket there a leg early and the real
     * Turn sent a prospect the engine refused ("That prospect is not possible") three times.
     */
    @Test
    void readingAProspectAheadLeavesTheRocketWhereItStands() {
        GameState g = RaygunClusterTest.scenario(RaygunClusterTest.KIT, 10);
        int me = g.current;
        Player p = g.players.get(me);
        FactoryKitGoal.Kit kit = FactoryKitGoal.kitIn(g, me, p.stacks.rocket, "earth");
        String at = p.stacks.rocket.node;
        String json = com.hf4all.game.util.Json.write(g);
        int read = 0;
        for (GameMap.Node n : GameData.get().map.sites()) {
            if (n.id.equals(at)) continue;
            ProspectOdds.now(g, me, p.stacks.rocket, kit).read(n.id, t -> true);
            read++;
        }
        assertTrue(read > 0);
        assertEquals(at, p.stacks.rocket.node, "the Rocket stays put");
        assertEquals(json, com.hf4all.game.util.Json.write(g), "the position is not changed by the read");
    }

    /** Change 123: a GW card in the Hand no Factory of ours makes yet is kept while 20 years or more are left, spare after. */
    @Test
    void aGwWithoutItsFactoryIsKeptWhileTimeIsLeft() {
        GameState g = atSFactory();
        Site s = null;
        for (String id : StateOps.siteIds(g)) { Site x = g.sites.get(id); if (x != null && x.factory) s = x; }
        s.factory = false; // no Factory of ours
        s.claim = null;
        g.players.get(0).hand.add(GW);
        // Change 319: with the type plan on, a GW its type does not make is the card to sell (change 317) - change 160's hold is read with it off
        BotParams noPlan = BotParams.defaults();
        noPlan.factoryNetwork.typePlan = false;
        GwRocketGoal goal = new GwRocketGoal(noPlan);
        GoalContext c = ctx(goal);
        // Change 160: no Factory makes it - the goal is active and asks the network for a Factory of the GW's Black-Side type.
        assertTrue(goal.active(g, 0), "no Factory makes it: the goal asks for one");
        String spec = GameData.get().cards.def(GW).b.spec;
        assertTrue(goal.boosts(g, 0, c).stream().anyMatch(b -> FactoryNetworkGoal.ID.equals(b.to()) && spec.equals(b.params().get("type"))), "the Factory of type " + spec);
        g.year = g.config.cycles * 12 - PARAMS.gwRocket.holdYears;
        assertTrue(c.cardValue(g, 0, GW) > 0, "kept with " + PARAMS.gwRocket.holdYears + " years left");
        assertFalse(com.hf4all.game.bot.goals.leaf.AquasLeaf.spareCards(g, 0, c).contains(g.players.get(0).hand.indexOf(GW)), "not spare");
        g.year++;
        GoalContext c2 = ctx(new GwRocketGoal(noPlan));
        assertEquals(0, c2.cardValue(g, 0, GW), 1e-9);
    }

    @Test
    void theGwInTheHandIsMadeIntoTheRocketAtItsFactory() {
        GameState g = atSFactory();
        Player p = g.players.get(0);
        p.hand.add(GW);
        GwRocketGoal goal = new GwRocketGoal(PARAMS);
        GoalContext c = ctx(goal);
        assertTrue(goal.active(g, 0));
        List<Boost> bs = goal.boosts(g, 0, c);
        assertTrue(bs.stream().anyMatch(b -> EtProduceLeaf.NAME.equals(b.to()) && GW.equals(b.params().get("card")) && "rocket".equals(b.params().get("into"))), "made here: " + bs);
        double before = goal.distance(g, 0);
        // Made: the GW in the Rocket, the S iso-standard set; then the isotope refuel here.
        p.hand.remove(GW);
        p.stacks.rocket.cards.add(CardInst.patent(GW, "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        p.isoStd = "S";
        GwRocketGoal g2 = new GwRocketGoal(PARAMS);
        GoalContext c2 = ctx(g2);
        assertEquals(List.of("operational", "isotopes"), g2.stagesLeft(g, 0)); // change 111: Zubrin needs 5 Therms, none aboard
        assertTrue(g2.distance(g, 0) < before, before + " -> " + g2.distance(g, 0));
        assertTrue(g2.boosts(g, 0, c2).stream().anyMatch(b -> RefuelLeaf.NAME.equals(b.to())), "the isotope refuel at the S Factory");
    }

    /**
     * Change 168 (seed 95254 loop g22 P0 Y51-Y80): a GW not yet Operational has no use for isotopes - its iso Factory does not hold the
     * Rocket. The Dense Plasma GW made on our D Factory Titan: Ontario Lacus, its supports at Mars: every flight away scored gw-rocket
     * -0.06..-0.08 (the trip back for the isotopes stage), the Crew's Rocket stood there 30 years.
     */
    @Test
    void aGwWithoutItsSupportsIsNotHeldByItsIsoFactory() {
        GameState g = atSFactory();
        Player p = g.players.get(0);
        p.stacks.rocket.cards.add(CardInst.patent(GW, "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        p.isoStd = "S";
        GwRocketGoal goal = new GwRocketGoal(PARAMS);
        ctx(goal);
        assertEquals(List.of("operational", "isotopes"), goal.stagesLeft(g, 0));
        double atFactory = goal.distance(g, 0);
        p.stacks.rocket.node = StateOps.bankNode(p); // flown home, far from the S Factory
        GwRocketGoal away = new GwRocketGoal(PARAMS);
        ctx(away);
        assertEquals(atFactory, away.distance(g, 0), 1e-9, "the iso Factory pulls only once the GW is Operational");
    }

    /**
     * Change 193 (seed 92919 loop g24 P0 Y63): a promoted card (its Purple-Side TW) is never remade - "remake Mini-Mag Orion Z-pinch Fission in
     * the Rocket" decommissioned the Operational Solem Medusa Tugged Orion two years after its promotion; the TW came back only in Y71.
     */
    @Test
    void aPromotedTwIsNeverRemade() {
        GameState g = atSFactory();
        Player p = g.players.get(0);
        CardInst gw = CardInst.patent(GW, "w", Operations.newUid(g));
        p.stacks.rocket.cards.add(gw);
        StateOps.syncRocketDry(p);
        EtProduceLeaf leaf = new EtProduceLeaf(Map.of("site", p.stacks.rocket.node, "uid", String.valueOf(gw.uid)), PARAMS);
        assertEquals(0, leaf.distance(g, 0), 1e-9, "a White-Side GW aboard on its Factory is remade on its Black-Side");
        gw.side = "p";
        assertTrue(leaf.distance(g, 0) > 0, "its TW is not");
        assertTrue(leaf.propose(g, 0, null).isEmpty(), "and nothing decommissions it");
    }

    /**
     * Change 194 (seed 87247 loop g26 P0 Y66-Y79): the Crew with a glory chit founds no Colony before the parade (WNIOSKI 6), so no flight
     * takes it to our bare Factory for one - those flights undid crew-home's way home every other year.
     */
    @Test
    void theCrewWithAGloryChitIsNotFlownToAColony() {
        GameState g = atSFactory();
        Player p = g.players.get(0);
        String site = p.stacks.rocket.node;
        p.stacks.rocket.node = StateOps.bankNode(p);
        g.year = g.config.cycles * 12 - PARAMS.colonies.years; // change 172: the Crew is sent for a Colony only in the last years
        ColoniesGoal colonies = new ColoniesGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), colonies));
        java.util.function.Predicate<com.hf4all.game.bot.Boost> toColony = b -> b.note() != null && b.note().contains("for a Colony");
        assertTrue(colonies.boosts(g, 0, planner.context()).stream().anyMatch(toColony), "the Crew is flown to " + site + " for a Colony");
        RocketKit.crewCard(p).glory = "saturn";
        assertTrue(com.hf4all.game.bot.goals.leaf.ColonyLeaf.crewMayFound(g, 0) == false);
        assertTrue(colonies.boosts(g, 0, planner.context()).stream().noneMatch(toColony), "not with a glory chit: the parade first");
    }

    /**
     * Change 197 (seed 95254 loop g25 P0 Y66-Y84, B037): the planner's engine model reads a GW/TW thruster's afterburn as its printed "+X"
     * (1C2a), not the MW +1 - the Crossfire H-B Focus Fusion (thrust 3, +9) on Titan: Ontario Lacus (Size 9) was read as unable to lift off.
     */
    @Test
    void aGwAfterburnGainsItsPrintedThrust() {
        GameState g = atSFactory();
        Player p = g.players.get(0);
        p.stacks.rocket.node = "96";
        CardInst gw = CardInst.patent("M1W160", "b", Operations.newUid(g));
        p.stacks.rocket.cards.add(gw);
        for (String id : List.of("CD101", "CG108", "CX091", "CD097")) p.stacks.rocket.cards.add(CardInst.patent(id, "w", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(p.stacks.rocket.fuel, 3, "isotope");
        int printed = com.hf4all.game.engine.Cards.stats(gw).abGain();
        assertTrue(printed > 1, "a GW with a printed afterburn: +" + printed);
        com.hf4all.game.bot.Engines.Handle h = com.hf4all.game.bot.Engines.of(g, "rocket").stream().filter(x -> gw.uid.equals(x.uid())).findFirst().orElseThrow();
        assertTrue(h.canAfterburn(), "it afterburns on its isotopes");
        assertEquals(printed, h.spec().afterburnThrustGain(), "the planner's afterburn is the printed +" + printed);
    }

    /**
     * Change 228 (seed 3327 loop g37 P1 Y60-Y84, B025): the GW in the Rocket at the Bank takes its TW's Purple-Side supports from the Hand
     * along - Amat-catalyzed Fission-fusion's TW needs a pulsed generator; the Flywheel Compulsator stayed in the Hand and the promoted TW
     * stood non-Operational on Friederike to the end. Away from the Bank nothing is asked (a boost reaches the Rocket only there).
     */
    @Test
    void theTwSupportsGoAlongFromTheBank() {
        GameState g = atSFactory();
        Player p = g.players.get(0);
        p.stacks.rocket.node = StateOps.bankNode(p);
        CardInst gw = CardInst.patent("M1W157", "b", Operations.newUid(g));
        p.stacks.rocket.cards.add(gw);
        StateOps.syncRocketDry(p);
        for (List<String> d : g.decks.values()) d.remove("CG111");
        p.hand.add("CG111"); // Flywheel Compulsator: a pulsed generator (White-Side)
        String zone = GameData.get().map.zoneOf(p.stacks.rocket.node);
        assertEquals(List.of("CG111"), GwRocketGoal.twAlong(g, 0, gw, zone), "the pulsed generator goes along for the TW");
        PromotionsGoal promotions = new PromotionsGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), promotions));
        assertTrue(promotions.boosts(g, 0, planner.context()).stream().anyMatch(b -> com.hf4all.game.bot.goals.leaf.BoostLeaf.NAME.equals(b.to())
                && b.note() != null && b.note().contains("for the TW")), "asked by the promotions");
        p.stacks.rocket.node = "96";
        assertTrue(GwRocketGoal.twAlong(g, 0, gw, zone).isEmpty(), "away from the Bank: nothing");
    }

    @Test
    void isotopesNeverMixDownIntoAWaterTank() {
        GameState g = atSFactory();
        Player p = g.players.get(0);
        p.stacks.rocket.cards.add(CardInst.patent(GW, "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        p.isoStd = "S";
        FuelTrack.addFuel(p.stacks.rocket.fuel, 2, "water");
        RefuelLeaf leaf = new RefuelLeaf(Map.of("stack", "rocket"), PARAMS);
        List<MacroAction> ms = leaf.propose(g, 0, null);
        assertTrue(ms.stream().anyMatch(m -> m.label().contains("kept as cargo")), "the FTs kept as cargo: " + ms);
        assertTrue(ms.stream().anyMatch(m -> m.label().contains("water pumped into FTs")), "or the water pumped into FTs for the GW (change 153): " + ms);
        MacroAction pump = ms.stream().filter(m -> m.label().contains("water pumped into FTs")).findFirst().orElseThrow();
        Simulator ps = new Simulator(g, 0, PARAMS);
        int steps = FuelTrack.fuelSteps(p.stacks.rocket.fuel);
        assertTrue(pump.run(ps), "the pumped refuel runs");
        Stack pr = ps.state().players.get(0).stacks.rocket;
        assertEquals("isotope", pr.fuel.grade, "the isotopes in the tank");
        assertEquals(2, pr.ftsOr0(), "the 2 water tanks kept as 2 FTs, none jettisoned (" + steps + " steps before)");
        assertTrue(ps.state().log.stream().noneMatch(e -> e.text.contains("jettisons")), "nothing jettisoned");
        MacroAction cargo = ms.stream().filter(m -> m.label().contains("kept as cargo")).findFirst().orElseThrow();
        Simulator sim = new Simulator(g, 0, PARAMS);
        assertTrue(cargo.run(sim), "the refuel runs");
        Stack r = sim.state().players.get(0).stacks.rocket;
        assertTrue(r.isoFtsOr0() > 0, "isotope FTs as cargo");
        assertEquals("water", r.fuel.grade, "the water tank untouched");
        // The water burnt: the free action makes the isotopes Fuel.
        com.hf4all.game.engine.FuelTrack.burn(r.fuel, FuelTrack.fuelSteps(r.fuel));
        assertEquals(1, FreeActions.isotopeFuel(sim));
        r = sim.state().players.get(0).stacks.rocket;
        assertEquals("isotope", r.fuel.grade);
        assertTrue(FuelTrack.fuelSteps(r.fuel) > 0);
        assertFalse(GwRocketGoal.fuelled(sim.state(), 0) == false, "the GW's stack holds isotopes");
        // Change 147: the isotopes burnt by a flight are the flight's cost, not the stage lost; the empty tank still asks for its refuel.
        r.setIsoFts(0);
        FuelTrack.burn(r.fuel, FuelTrack.fuelSteps(r.fuel));
        assertEquals("isotope", r.fuel.grade, "the grade stays");
        assertTrue(GwRocketGoal.fuelled(sim.state(), 0) && !GwRocketGoal.hasIsotopes(sim.state(), 0));
        GwRocketGoal goal = new GwRocketGoal(PARAMS);
        GoalContext c = ctx(goal);
        assertFalse(goal.stagesLeft(sim.state(), 0).contains("isotopes"), "the stage holds with the tank empty");
        assertTrue(goal.boosts(sim.state(), 0, c).stream().anyMatch(b -> RefuelLeaf.NAME.equals(b.to())), "the refuel is still asked");
        // Change 151 priced the empty tank (one Turn to restore it); change 295 (ECO-07): only once the GW is Operational - this one has no
        // supports, so the isotopes it lacks cost nothing and no flight away from the iso Factory reads as a loss.
        assertFalse(GwRocketGoal.operational(sim.state(), 0), "the GW has no supports");
        double empty = goal.distance(sim.state(), 0);
        FuelTrack.addFuel(r.fuel, 1, "isotope");
        assertTrue(GwRocketGoal.hasIsotopes(sim.state(), 0));
        double full = goal.distance(sim.state(), 0);
        assertEquals(empty, full, 1e-9, "a non-Operational GW gains nothing from the refuel: " + empty + " vs " + full);
    }
}
