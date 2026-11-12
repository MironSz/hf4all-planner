package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.ColonyLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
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

/**
 * Changes 111-113 (the user's requests of 2026-11-08): the GW goal brings its supports aboard (ET production, boost, transfer), the GW's
 * promotion to its TW Purple-Side asks for the Factory and the Colony of its dome, and the temporary goal of two Factories near Saturn.
 */
class GwTwSaturnTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String GW = "M1W156"; // Salt-water Zubrin: Black-Side S, 5 Therms; dome M (its TW Zubrin-GDM)
    private static final String FOUNTAIN = "CD102"; // Black-Side Thermochemical Heatsink Fountain, S, 6 Therms
    private static final String TUBE = "CD094"; // Microtube Array, 3 Therms

    private static GameState game() {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        for (String id : List.of(GW, FOUNTAIN, TUBE)) for (List<String> d : g.decks.values()) d.remove(id);
        return g;
    }

    private static String siteOf(String spec) {
        for (GameMap.Node n : GameData.get().map.sites()) if (spec.equals(n.spec) && n.syn == null && n.size < 6 && !n.atmo) return n.id;
        throw new IllegalStateException(spec);
    }

    /** The Rocket with the Crew and the GW made on its Black-Side, standing on {@code node}. */
    private static void rocketAt(GameState g, String node) {
        Player p = g.players.get(0);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        StateOps.syncFuelDry(p, loc.key());
        p.stacks.rocket = Stack.at(node);
        p.stacks.rocket.cards.add(crew);
        p.stacks.rocket.cards.add(CardInst.patent(GW, "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        p.isoStd = "S";
    }

    private static Site factory(GameState g, String node) {
        Site s = StateOps.site(g, node);
        s.factory = true;
        s.claim = 0;
        return s;
    }

    private static GoalContext ctx(com.hf4all.game.bot.Goal... goals) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        List<com.hf4all.game.bot.Goal> all = new java.util.ArrayList<>(List.of(new HomeBernalGoal(PARAMS)));
        all.addAll(List.of(goals));
        planner.begin(all);
        return planner.context();
    }

    /* ---------------------------------------------------------------- change 111: the GW's supports aboard */

    @Test
    void theGwAsksForItsRadiatorMadeAtTheFactoryWhereItStands() {
        GameState g = game();
        String s = siteOf("S");
        factory(g, s);
        rocketAt(g, s);
        Player p = g.players.get(0);
        p.hand.add(FOUNTAIN);
        GwRocketGoal goal = new GwRocketGoal(PARAMS);
        GoalContext c = ctx(goal);
        assertFalse(GwRocketGoal.operational(g, 0), "Zubrin needs 5 Therms");
        assertTrue(goal.stagesLeft(g, 0).contains("operational"));
        List<Boost> bs = goal.boosts(g, 0, c);
        assertTrue(bs.stream().anyMatch(b -> EtProduceLeaf.NAME.equals(b.to()) && FOUNTAIN.equals(b.params().get("card")) && "rocket".equals(b.params().get("into"))), "the fountain made here: " + bs);
        double before = goal.distance(g, 0);
        p.hand.remove(FOUNTAIN);
        p.stacks.rocket.cards.add(CardInst.patent(FOUNTAIN, "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        GwRocketGoal after = new GwRocketGoal(PARAMS);
        ctx(after);
        assertTrue(GwRocketGoal.operational(g, 0), "6 Therms aboard");
        assertEquals(List.of("isotopes"), after.stagesLeft(g, 0));
        assertTrue(after.distance(g, 0) < before, before + " -> " + after.distance(g, 0));
    }

    @Test
    void atTheBankTheRadiatorIsBoostedIntoTheRocketOrTransferredFromLeo() {
        GameState g = game();
        Player p = g.players.get(0);
        String leo = StateOps.bankNode(p);
        rocketAt(g, leo);
        p.hand.add(TUBE);
        GwRocketGoal goal = new GwRocketGoal(PARAMS);
        GoalContext c = ctx(goal);
        List<Boost> bs = goal.boosts(g, 0, c);
        assertTrue(bs.stream().anyMatch(b -> BoostLeaf.NAME.equals(b.to()) && TUBE.equals(b.params().get("cards")) && "rocket".equals(b.params().get("into"))), "boosted into the Rocket: " + bs);
        // The same radiator already in our LEO stack: transferred aboard.
        p.hand.remove(TUBE);
        if (p.stacks.leo == null) p.stacks.leo = Stack.at(leo);
        p.stacks.leo.node = leo;
        CardInst tube = CardInst.patent(TUBE, "w", Operations.newUid(g));
        p.stacks.leo.cards.add(tube);
        GwRocketGoal g2 = new GwRocketGoal(PARAMS);
        GoalContext c2 = ctx(g2);
        List<Boost> bs2 = g2.boosts(g, 0, c2);
        assertTrue(bs2.stream().anyMatch(b -> TransferLeaf.NAME.equals(b.to()) && String.valueOf(tube.uid).equals(b.params().get("cards"))), "transferred from LEO: " + bs2);
    }

    /* ---------------------------------------------------------------- change 112: the TW promotion */

    @Test
    void theGwAsksForAColonyOnOurFactoryOfItsDome() {
        GameState g = game();
        String s = siteOf("S"), m = siteOf("M");
        factory(g, s);
        rocketAt(g, s);
        PromotionsGoal goal = new PromotionsGoal(PARAMS);
        GoalContext c = ctx(goal);
        double none = goal.distance(g, 0);
        List<Boost> bs = goal.boosts(g, 0, c);
        assertTrue(bs.stream().anyMatch(b -> FactoryNetworkGoal.ID.equals(b.to()) && "M".equals(b.params().get("type"))), "a Factory of the dome's type: " + bs);
        assertTrue(bs.stream().anyMatch(b -> SupportChainGoal.NAME.equals(b.to()) && "p".equals(b.params().get("side"))), "the Purple-Side's supports: " + bs);
        // Our M Factory, no Colony yet: the Colony on it and the Crew's flight there.
        factory(g, m);
        PromotionsGoal g2 = new PromotionsGoal(PARAMS);
        GoalContext c2 = ctx(g2);
        double withFactory = g2.distance(g, 0);
        assertTrue(withFactory < none, none + " -> " + withFactory);
        List<Boost> bs2 = g2.boosts(g, 0, c2);
        assertTrue(bs2.stream().anyMatch(b -> ColonyLeaf.NAME.equals(b.to()) && m.equals(b.params().get("site"))), "a Colony on our M Factory: " + bs2);
        assertTrue(bs2.stream().anyMatch(b -> TransportGoal.NAME.equals(b.to()) && "crew".equals(b.params().get("cargo")) && m.equals(b.params().get("to"))), "the Crew flies there: " + bs2);
        // The Colony stands: the Rocket with the GW flies there.
        StateOps.site(g, m).colony = true;
        PromotionsGoal g3 = new PromotionsGoal(PARAMS);
        GoalContext c3 = ctx(g3);
        assertTrue(g3.distance(g, 0) < withFactory);
        assertTrue(g3.boosts(g, 0, c3).stream().anyMatch(b -> TransportGoal.NAME.equals(b.to()) && "promote".equals(b.params().get("cargo")) && m.equals(b.params().get("to"))), "the GW to the Colony");
    }

    /* ---------------------------------------------------------------- change 113: two Factories near Saturn */

    @Test
    void theSaturnGoalWaitsForAnOperationalGwThenRaisesTheSaturnSites() {
        GameState g0 = game();
        String s = siteOf("S");
        factory(g0, s);
        rocketAt(g0, s);
        SaturnFactoriesGoal goal = new SaturnFactoriesGoal(PARAMS);
        assertFalse(goal.active(g0, 0), "change 291 (EXP-13): no GW/TW thruster of ours Operational, the near Factories first");
        GameState g = operationalAtS();
        GoalContext c = ctx(goal);
        assertTrue(goal.active(g, 0), "the GW Operational");
        assertFalse(SaturnFactoriesGoal.SITES.contains("619"), "not the Kreutz itself");
        assertTrue(SaturnFactoriesGoal.SITES.stream().allMatch(id -> "saturn".equals(GameData.get().map.node(id).z)));
        List<Boost> bs = goal.boosts(g, 0, c);
        assertFalse(bs.stream().anyMatch(b -> GwRocketGoal.ID.equals(b.to())), "the GW is Operational already: " + bs);
        assertTrue(bs.stream().anyMatch(b -> FactoryNetworkGoal.ID.equals(b.to()) && "yes".equals(b.params().get("saturn"))), "the network: " + bs);
        double before = goal.distance(g, 0);
        factory(g, "1214"); // Mimas
        assertTrue(goal.distance(g, 0) < before);
        factory(g, "653"); // Rhea
        assertFalse(goal.active(g, 0), "two Factories near Saturn");
        // The network's site map: a Saturn Site's want doubled (Mimas is S, the GW's Black-Side type: tripled) when asked.
        GameState h = game();
        factory(h, s);
        rocketAt(h, s);
        FactoryNetworkGoal fn = new FactoryNetworkGoal(PARAMS);
        ctx(fn);
        double plain = fn.siteMap(h, 0, null).get("1214");
        fn.receive(h, 0, List.of(Asks.to(goal, PARAMS, FactoryNetworkGoal.ID, Map.of("saturn", "yes"), "test")));
        assertEquals(plain * 3, fn.siteMap(h, 0, null).get("1214"), 1e-9);
    }

    /* ---------------------------------------------------------------- changes 153-154: the fuel pump, the GW commitment, 3 isotope FTs */

    /** The Rocket at our S Factory with the GW made Operational by the fountain. */
    private static GameState operationalAtS() {
        GameState g = game();
        String s = siteOf("S");
        factory(g, s);
        rocketAt(g, s);
        Player p = g.players.get(0);
        p.stacks.rocket.cards.add(CardInst.patent(FOUNTAIN, "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        assertTrue(GwRocketGoal.operational(g, 0), "6 Therms aboard");
        return g;
    }

    @Test
    void anOperationalGwRefuelsItsIsotopesFirstUpToThree() {
        GameState g = operationalAtS();
        com.hf4all.game.bot.Simulator sim = new com.hf4all.game.bot.Simulator(g, 0, PARAMS);
        assertTrue(com.hf4all.game.bot.FreeActions.isotopeRefuel(sim), "the mandatory refuel: " + sim.lastRefusal());
        Stack r = sim.state().players.get(0).stacks.rocket;
        assertEquals(1.0, com.hf4all.game.bot.FuelPump.isotopes(r), 1e-9, "one isotope FT a refuel");
        assertEquals("isotope", r.fuel.grade, "pumped into the tank");
        assertFalse(com.hf4all.game.bot.FreeActions.isotopeRefuel(sim), "one Operation a Turn");
        GwRocketGoal goal = new GwRocketGoal(PARAMS);
        GoalContext c = ctx(goal);
        assertTrue(goal.boosts(sim.state(), 0, c).stream().anyMatch(b -> com.hf4all.game.bot.goals.leaf.RefuelLeaf.NAME.equals(b.to())), "below 3: still asked");
        double one = goal.distance(sim.state(), 0);
        r.setIsoFts(2);
        double three = goal.distance(sim.state(), 0);
        assertTrue(one > three + 1e-9, "the two isotope FTs short cost the goal: " + one + " vs " + three);
        assertFalse(goal.boosts(sim.state(), 0, c).stream().anyMatch(b -> com.hf4all.game.bot.goals.leaf.RefuelLeaf.NAME.equals(b.to())), "3 aboard: no refuel asked");
    }

    /** Change 156: near the end the 3 FTs are no longer refuelled for - one isotope FT aboard is enough when the refuels and 4 years of flying do not fit. */
    @Test
    void nearTheEndTheMandatoryRefuelIsSkipped() {
        GameState g = operationalAtS();
        Stack r0 = g.players.get(0).stacks.rocket;
        int end = g.config.cycles * 12;
        g.year = end - (GwRocketGoal.MIN_ISOTOPE_FTS + GwRocketGoal.USE_YEARS);
        assertEquals(GwRocketGoal.MIN_ISOTOPE_FTS, GwRocketGoal.isotopeTarget(g, r0), "3 refuels + 4 years still fit");
        g.year = end - (GwRocketGoal.MIN_ISOTOPE_FTS + GwRocketGoal.USE_YEARS) + 1;
        assertEquals(1, GwRocketGoal.isotopeTarget(g, r0), "they no longer fit");
        com.hf4all.game.bot.Simulator sim = new com.hf4all.game.bot.Simulator(g, 0, PARAMS);
        assertFalse(com.hf4all.game.bot.FreeActions.isotopeRefuel(sim), "no mandatory refuel this late");
        GwRocketGoal goal = new GwRocketGoal(PARAMS);
        GoalContext c = ctx(goal);
        assertTrue(goal.boosts(g, 0, c).stream().anyMatch(b -> com.hf4all.game.bot.goals.leaf.RefuelLeaf.NAME.equals(b.to())), "an empty tank: one refuel still asked");
        r0.setIsoFts(1);
        g.year = end - (2 + GwRocketGoal.USE_YEARS) + 1; // 2 refuels short of 3 + 4 years no longer fit
        assertEquals(1, GwRocketGoal.isotopeTarget(g, r0));
        assertFalse(goal.boosts(g, 0, c).stream().anyMatch(b -> com.hf4all.game.bot.goals.leaf.RefuelLeaf.NAME.equals(b.to())), "1 aboard is enough this late");
        // with 2 aboard one refuel is short: it still fits when 1 + 4 years are left
        r0.setIsoFts(2);
        g.year = end - (1 + GwRocketGoal.USE_YEARS);
        assertEquals(GwRocketGoal.MIN_ISOTOPE_FTS, GwRocketGoal.isotopeTarget(g, r0));
    }

    @Test
    void theRocketCommittedToItsGwPlansOnTheIsotopesAndPumpsBothWays() {
        GameState g = operationalAtS();
        Player p = g.players.get(0);
        Stack r = p.stacks.rocket;
        com.hf4all.game.engine.FuelTrack.addFuel(r.fuel, 3, "water");
        r.setIsoFts(2);
        StateOps.syncRocketDry(p);
        assertEquals("isotope", GwRocketGoal.flyGrade(g, 0), "an Operational GW with isotopes: the Rocket flies on them");
        RocketKit.Ship ship = RocketKit.shipOf(g, 0, "rocket", null);
        assertTrue(ship != null && !ship.engines().isEmpty(), "the Rocket flies");
        for (com.hf4all.game.bot.Engines.Handle h : ship.engines())
            assertTrue(RocketKit.isotopeEngine(r, h) || h.fuelCons() <= 1e-9, "only the GW or an engine that burns nothing: " + h.name());
        assertTrue(ship.fuelSteps() > 0, "the isotopes pumped in for the plan");
        assertEquals("water", r.fuel.grade, "the real tank untouched by the plan");

        com.hf4all.game.bot.Simulator sim = new com.hf4all.game.bot.Simulator(g, 0, PARAMS);
        assertTrue(com.hf4all.game.bot.FuelPump.to(sim, "rocket", "isotope"), sim.lastRefusal());
        Stack s = sim.state().players.get(0).stacks.rocket;
        assertEquals("isotope", s.fuel.grade);
        assertEquals(3, s.ftsOr0(), "the 3 water tanks pumped into 3 FTs");
        assertEquals(0, s.isoFtsOr0());
        assertTrue(com.hf4all.game.bot.FuelPump.to(sim, "rocket", "water"), sim.lastRefusal());
        s = sim.state().players.get(0).stacks.rocket;
        assertEquals("water", s.fuel.grade);
        assertEquals(2, s.isoFtsOr0(), "the 2 isotope FTs back as cargo, none lost");
        assertEquals(0, s.ftsOr0());
    }
}
