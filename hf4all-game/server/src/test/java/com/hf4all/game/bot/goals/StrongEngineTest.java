package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The user's rules of 2026-11-05: a rich purse buys a better rocket, one strong thrifty engine by the fifth cycle, useless cards discarded for a card that matters. */
class StrongEngineTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.GoodRocket.legacyShip(BotParams.defaults()); // SQ-11: tests of the old ship view (no Q, strongFuel 2)

    private record Setup(StrongEngineGoal strong, GoodRocketGoal ship, RocketPickupGoal pickup, GoalContext ctx) {}

    private static Setup setup() {
        StrongEngineGoal strong = new StrongEngineGoal(PARAMS);
        GoodRocketGoal ship = new GoodRocketGoal(PARAMS);
        RocketPickupGoal pickup = new RocketPickupGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), strong, ship, pickup));
        return new Setup(strong, ship, pickup, planner.context());
    }

    private static GoodRocketGoal.Kit anyKit(double single) {
        return new GoodRocketGoal.Kit(List.of(), null, 0, 0, false, 0, null, null, 0, 0, 0, single);
    }

    private static List<String> decks(List<Boost> asks) {
        List<String> out = new ArrayList<>();
        for (Boost b : asks) if (AcquireCardLeaf.NAME.equals(b.to()) && "yes".equals(b.params().get("cycle"))) out.add(b.params().get("deck"));
        return out;
    }

    /** Four patents no goal values: the Academia limit bars a research. */
    private static void uselessHand(GameState g, int me, int n) {
        Player p = g.players.get(me);
        p.hand.clear();
        List<String> robonauts = g.decks.get("robonaut");
        for (int i = 0; i < n; i++) p.hand.add(robonauts.remove(0));
    }

    private static AcquireCardLeaf clearing(String deck, GameState g, int me, GoalContext ctx) {
        AcquireCardLeaf leaf = new AcquireCardLeaf(Map.of("deck", deck, AcquireCardLeaf.CLEAR, "yes"), PARAMS);
        leaf.begin(ctx);
        leaf.receive(g, me, List.of());
        return leaf;
    }

    @Test
    void theGoalIsListed() {
        assertTrue(Goals.standard(PARAMS).stream().map(Goal::id).toList().contains(StrongEngineGoal.ID));
    }

    @Test
    void oneDiscardAboveFiveAquasAndOneMorePerThree() {
        BotParams.GoodRocket r = PARAMS.goodRocket;
        assertEquals(0, r.discards(5));
        assertEquals(1, r.discards(6));
        assertEquals(1, r.discards(7));
        assertEquals(2, r.discards(8));
        assertEquals(2, r.discards(10));
        assertEquals(3, r.discards(11));
    }

    @Test
    void richMeansAHomeBernalAndMoreThanFifteen() {
        assertFalse(PARAMS.aquas.rich(15, true));
        assertTrue(PARAMS.aquas.rich(16, true));
        assertFalse(PARAMS.aquas.rich(40, false), "the Home Bernal comes first");
    }

    @Test
    void theEngineMattersMoreOverTimeAndMoreWithARichPurse() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        g.players.get(me).aquas = 10;
        g.year = PARAMS.goodRocket.strongByYear / 2;
        double half = s.strong().importance(g, me);
        g.year = PARAMS.goodRocket.strongByYear;
        double full = s.strong().importance(g, me);
        assertEquals(2 * half, full, 1e-9, "it rises to the year wanted");
        g.year = PARAMS.goodRocket.strongByYear + 20;
        assertEquals(full, s.strong().importance(g, me), 1e-9, "and stays");
        g.players.get(me).aquas = 16;
        assertEquals(PARAMS.goodRocket.richFactor * full, s.strong().importance(g, me), 1e-9);
    }

    @Test
    void anEngineOfNetTenAtTwoFuelIsNoShortfall() {
        Setup s = setup();
        BotParams.GoodRocket r = PARAMS.goodRocket;
        assertEquals(0, s.strong().singlePart(10, 2), 1e-9);
        assertEquals(0, s.strong().singlePart(13, 1), 1e-9);
        assertEquals(r.wStrongNet, s.strong().singlePart(9, 2), 1e-9, "net above 9");
        assertEquals(r.wStrongFuel, s.strong().singlePart(10, 3), 1e-9, "at most 2 fuel per Burn");
    }

    @Test
    void noBlackSideTargetWithoutAFactoryOfItsType() {
        // Seed 7 P0 Y50: Electric Sail at a C Factory it did not have, 2.24 against 6.44 for the Crew's engine, and no purchase counted any more.
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        List<String> thrusters = g.decks.get("thruster");
        g.players.get(me).hand.addAll(thrusters.subList(0, 4));
        assertTrue(s.ship().targets(g, me).stream().noneMatch(GoodRocketGoal.Target::et), s.ship().targets(g, me).toString());
    }

    @Test
    void aBlackSideTargetIsTheRealShipAndOnlyWhenItIsAskedFor() {
        // Seed 7 P1 Y52-Y69: Mag Sail read 0.80 from its card alone, the real ship with it stayed at 1.80, nothing asked for it, and no purchase above 0.80 counted.
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        GameMap map = GameData.get().map;
        for (String id : g.decks.get("thruster")) {
            var def = GameData.get().cards.def(id);
            if (def.b == null || def.b.spec == null || p.hand.size() >= 8) continue;
            p.hand.add(id);
            for (String node : map.nodes().keySet()) {
                if (!map.isSite(node) || !def.b.spec.equals(map.node(node).spec)) continue;
                Site site = new Site();
                site.claim = me;
                site.factory = true;
                g.sites.put(node, site);
                break;
            }
        }
        double margin = PARAMS.goodRocket.significantDrop;
        GoodRocketGoal.Kit now = s.ship().bestKit(g, me, List.of());
        List<GoodRocketGoal.BlackSide> real = s.ship().blackSides(g, me);
        assertFalse(real.isEmpty(), "the Factories make the Hand's Black-Sides");
        List<GoodRocketGoal.Target> et = s.ship().targets(g, me).stream().filter(GoodRocketGoal.Target::et).toList();
        for (GoodRocketGoal.Target t : et) {
            assertTrue(real.stream().anyMatch(b -> b.card().equals(t.thrusterId()) && Math.abs(s.ship().view(b.kit()) - t.quality()) < 1e-9), "the real ship: " + t);
            assertTrue(s.ship().view(now) - t.quality() >= margin, "a drop the asks act on: " + t);
        }
        for (GoodRocketGoal.BlackSide b : real)
            if (s.ship().view(now) - s.ship().view(b.kit()) < margin) assertTrue(et.stream().noneMatch(t -> t.thrusterId().equals(b.card()) && Math.abs(s.ship().view(b.kit()) - t.quality()) < 1e-9), "no gain, no target: " + b.name());
    }

    @Test
    void aRichPurseWithUselessTopsCyclesTheDecks() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        g.players.get(me).aquas = 20;
        assertEquals(List.of("thruster", "reactor", "generator"), decks(s.strong().richAsks(g, me, anyKit(1), true)));
        assertTrue(decks(s.strong().richAsks(g, me, anyKit(1), false)).isEmpty(), "a top that helps comes first");
        assertTrue(decks(s.strong().richAsks(g, me, anyKit(0), true)).isEmpty(), "the engine is there");
        g.players.get(me).aquas = 15;
        assertTrue(s.strong().richAsks(g, me, anyKit(1), true).isEmpty(), "not rich");
    }

    @Test
    void uselessCardsAreDiscardedForAResearchThePurseAllows() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        uselessHand(g, me, 4);
        assertFalse(Operations.canBid(g, me), "the Academia limit");
        Player p = g.players.get(me);

        p.aquas = 5;
        assertTrue(clearing("thruster", g, me, s.ctx()).propose(g, me, s.ctx()).isEmpty(), "5 Aquas discard nothing");

        p.aquas = 6;
        List<MacroAction> ps = clearing("thruster", g, me, s.ctx()).propose(g, me, s.ctx());
        assertEquals(1, ps.size(), "proposals: " + ps);
        assertTrue(ps.get(0).label().contains("discard"), ps.get(0).label());
        String gone = (String) ((List<?>) ps.get(0).evidence().get(GoalPlanner.EV_DISCARDS)).get(0);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(ps.get(0).run(sim), sim.lastRefusal());
        assertFalse(sim.state().players.get(me).hand.contains(gone), "the discarded card left the Hand");
        assertEquals(6, g.players.get(me).aquas, "the real game is untouched");
    }

    @Test
    void twoDiscardsNeedEightAquas() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        uselessHand(g, me, 5);
        Player p = g.players.get(me);
        p.aquas = 7;
        assertTrue(clearing("thruster", g, me, s.ctx()).propose(g, me, s.ctx()).isEmpty(), "7 Aquas discard one");
        p.aquas = 8;
        List<MacroAction> ps = clearing("thruster", g, me, s.ctx()).propose(g, me, s.ctx());
        assertEquals(1, ps.size(), "proposals: " + ps);
        assertEquals(2, ((List<?>) ps.get(0).evidence().get(GoalPlanner.EV_DISCARDS)).size());
    }

    @Test
    void aValuableCardIsNeverDiscarded() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String id : g.decks.get("bernal")) { // never spare
            if (p.hand.size() < 4) p.hand.add(id);
        }
        assertEquals(4, p.hand.size());
        p.aquas = 40;
        assertTrue(clearing("thruster", g, me, s.ctx()).propose(g, me, s.ctx()).isEmpty());
    }

    /** A site of our Factory making the Black-Side of a Hand thruster that betters a ship of the Crew alone, with the Rocket {@code there} or not. */
    private record Yard(GameState g, int me, String thruster, String site) {}

    private static Yard yard(boolean there) {
        CardDb db = GameData.get().cards;
        GameState probe = FactoryNetworkGoalTest.home();
        for (String id : new ArrayList<>(probe.decks.get("thruster"))) {
            CardDb.CardDef def = db.def(id);
            if (def.b == null || def.b.thrust == null || def.b.spec == null) continue;
            String site = null;
            for (var n : GameData.get().map.nodes().values()) if (n.isSite() && def.b.spec.equals(n.spec) && n.syn == null) { site = n.id; break; }
            if (site == null) continue;
            GameState g = FactoryNetworkGoalTest.home();
            int me = g.current;
            Player p = g.players.get(me);
            Site s = StateOps.site(g, site);
            s.claim = me;
            s.factory = true;
            p.hand.clear();
            g.decks.get("thruster").remove(id);
            p.hand.add(id);
            Stack home = p.stacks.get(StateOps.crewLocation(g, p).key());
            Stack r = Stack.at(there ? site : "398"); // away: a Hohmann in the Belt
            for (int i = home.cards.size() - 1; i >= 0; i--) if (home.cards.get(i).crew != null) r.cards.add(0, home.cards.remove(i));
            p.stacks.rocket = r;
            StateOps.syncRocketDry(p);
            com.hf4all.game.engine.FuelTrack.addFuel(r.fuel, 12, "water");
            Setup su = setup();
            String at = site;
            if (there ? su.strong().boosts(g, me, su.ctx()).stream().anyMatch(b -> EtProduceLeaf.NAME.equals(b.to())) : su.pickup().boosts(g, me, su.ctx()).stream().anyMatch(b -> FlightLeaf.NAME.equals(b.to()) && at.equals(b.params().get("to"))))
                return new Yard(g, me, id, site);
        }
        return null;
    }

    @Test
    void theBlackSideIsMadeFromTheHandIntoTheRocketStandingThere() {
        Yard y = yard(true);
        assertNotNull(y, "a thruster whose Black-Side betters the ship");
        Setup s = setup();
        Boost et = s.strong().boosts(y.g(), y.me(), s.ctx()).stream().filter(b -> EtProduceLeaf.NAME.equals(b.to())).findFirst().orElseThrow();
        assertEquals("rocket", et.params().get("into"));
        EtProduceLeaf leaf = new EtProduceLeaf(et.params(), PARAMS);
        leaf.begin(s.ctx());
        leaf.receive(y.g(), y.me(), List.of(et));
        List<MacroAction> ps = leaf.propose(y.g(), y.me(), s.ctx());
        assertEquals(1, ps.size(), "proposals: " + ps);
        Simulator sim = new Simulator(y.g(), y.me(), PARAMS);
        assertTrue(ps.get(0).run(sim), sim.lastRefusal());
        Stack r = sim.state().players.get(y.me()).stacks.rocket;
        assertTrue(r.cards.stream().anyMatch(c -> y.thruster().equals(c.id) && "b".equals(c.side)), "aboard on its Black-Side: " + r.cards);
        assertFalse(sim.state().players.get(y.me()).hand.contains(y.thruster()));
    }

    @Test
    void aFlyingCardIsRemadeOnItsBlackSideAtTheFactory() {
        // The user's rule of 2026-11-06: the card the Rocket flies on its White-Side is decommissioned to the Hand at the Factory and made back into the Rocket on its Black-Side.
        Yard y = yard(true);
        assertNotNull(y);
        Player p = y.g().players.get(y.me());
        p.hand.remove(y.thruster());
        p.stacks.rocket.cards.add(com.hf4all.game.model.CardInst.patent(y.thruster(), "w", 991000));
        StateOps.syncRocketDry(p);
        Setup s = setup();
        Boost et = s.strong().boosts(y.g(), y.me(), s.ctx()).stream().filter(b -> EtProduceLeaf.NAME.equals(b.to())).findFirst().orElseThrow();
        assertEquals("991000", et.params().get("uid"));
        assertTrue(s.ship().targets(y.g(), y.me()).stream().anyMatch(GoodRocketGoal.Target::et));
        EtProduceLeaf leaf = new EtProduceLeaf(et.params(), PARAMS);
        leaf.begin(s.ctx());
        leaf.receive(y.g(), y.me(), List.of(et));
        assertEquals(0, leaf.distance(y.g(), y.me()), 1e-9, "possible where it stands");
        List<MacroAction> ps = leaf.propose(y.g(), y.me(), s.ctx());
        assertEquals(1, ps.size(), "proposals: " + ps);
        Simulator sim = new Simulator(y.g(), y.me(), PARAMS);
        assertTrue(ps.get(0).run(sim), sim.lastRefusal());
        Player after = sim.state().players.get(y.me());
        assertTrue(after.stacks.rocket.cards.stream().anyMatch(c -> y.thruster().equals(c.id) && "b".equals(c.side)), "aboard on its Black-Side: " + after.stacks.rocket.cards);
        assertTrue(after.stacks.rocket.cards.stream().noneMatch(c -> Integer.valueOf(991000).equals(c.uid)), "the White-Side card is gone");
        assertFalse(after.hand.contains(y.thruster()));
        assertTrue(leaf.satisfies(sim.state(), y.me(), et.params()));
    }

    @Test
    void aBlackSideUpgradeWantsItsFactoryType() {
        // The user's rule of 2026-11-06: no Factory of the type yet, the site map pulls hard to it.
        Yard y = yard(true);
        assertNotNull(y);
        Setup s = setup();
        String spec = GameData.get().cards.def(y.thruster()).b.spec;
        assertEquals(null, s.ship().blackUpgradeType(y.g(), y.me()), "the Factory is there");
        Site site = StateOps.site(y.g(), y.site());
        site.factory = false;
        site.claim = null;
        Setup s2 = setup();
        assertEquals(spec, s2.ship().blackUpgradeType(y.g(), y.me()));
    }

    @Test
    void aRocketAwayFliesToTheFactoryForABlackSide() {
        Yard y = yard(false);
        assertNotNull(y, "a thruster whose Black-Side betters the ship");
        Setup s = setup();
        assertTrue(s.pickup().boosts(y.g(), y.me(), s.ctx()).stream().anyMatch(b -> FlightLeaf.NAME.equals(b.to()) && y.site().equals(b.params().get("to"))));
        assertTrue(s.pickup().distance(y.g(), y.me()) > 0);
        assertTrue(s.pickup().importance(y.g(), y.me()) > 0);
    }

    @Test
    void aCardBoughtForARocketAwayWaitsForThePickup() {
        Yard y = yard(false);
        assertNotNull(y);
        Setup s = setup();
        Player p = y.g().players.get(y.me());
        assertTrue(s.pickup().distance(y.g(), y.me()) > 0, "the card in the Hand waits");
        Stack r = p.stacks.rocket;
        Stack clone = Stack.at(StateOps.bankNode(p));
        clone.cards.addAll(r.cards);
        p.stacks.rocket = clone;
        StateOps.syncRocketDry(p);
        Setup s2 = setup();
        // At the Bank the boost is the rocket goals' ask: no flight to the Bank; the Factory only for a Black-Side better than the boosted ship (2026-11-06).
        List<Boost> flights = s2.pickup().boosts(y.g(), y.me(), s2.ctx()).stream().filter(b -> FlightLeaf.NAME.equals(b.to())).toList();
        assertTrue(flights.stream().allMatch(b -> y.site().equals(b.params().get("to"))), "flights: " + flights);
    }

    @Test
    void aFactoryKitAboardComesFirst() {
        Fragment7Test.Setup k = Fragment7Test.setup();
        GameState g = Fragment7Test.kitRocketAtHome(k, 4);
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket.node = "398";
        assertTrue(FactoryNetworkGoal.kitAboard(g, me), "the kit aboard");
        List<String> thrusters = g.decks.get("thruster");
        p.hand.addAll(thrusters.subList(0, 4));
        Setup s = setup();
        assertEquals(0, s.pickup().distance(g, me), 1e-9);
        assertTrue(s.pickup().boosts(g, me, s.ctx()).isEmpty());
    }

    @Test
    void everyRefuelAtAFactoryBringsARocketThreeRefuelsFromHomeNearer() {
        // Seed 7 P1 Y50-Y84, 2026-11-05: the Rocket on Fortuna read no way home after one refuel, was priced as its write-off, which grows with the fuel aboard, and never refuelled.
        GameState g = FactoryNetworkGoalTest.home();
        g.cyclePos = 10; // the first blue year, as every route of the season was searched before sim-vs-real 02 (from position 0 the way home is no longer in blue)
        int me = g.current;
        Player p = g.players.get(me);
        String site = "472";
        Site st = StateOps.site(g, site);
        st.claim = me;
        st.factory = true;
        Stack home = p.stacks.get(StateOps.crewLocation(g, p).key());
        Stack r = Stack.at(site);
        for (int i = home.cards.size() - 1; i >= 0; i--) if (home.cards.get(i).crew != null) r.cards.add(0, home.cards.remove(i));
        int uid = 992000;
        while (r.cards.stream().mapToInt(com.hf4all.game.engine.Cards::massOf).sum() < 9) r.cards.add(com.hf4all.game.model.CardInst.patent(g.decks.get("refinery").remove(0), "w", uid++));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        p.hand.clear();
        Setup s = setup();
        CrewHomeGoal crew = new CrewHomeGoal(PARAMS);
        crew.begin(s.ctx());
        Simulator sim = new Simulator(g, me, PARAMS);
        double before = crew.raw(sim.state(), me);
        int fuel = 0, refuels = 0;
        while (RocketKit.returnToBank(sim.state(), me, s.ctx(), RocketKit.shipOf(sim.state(), me, "rocket", s.ctx()), 12) == null && refuels < 4) {
            sim.state().turn = com.hf4all.game.model.Turn.fresh();
            List<MacroAction> ps = new com.hf4all.game.bot.goals.leaf.RefuelLeaf(Map.of("stack", "rocket"), PARAMS).propose(sim.state(), me, s.ctx());
            assertEquals(1, ps.size(), "proposals: " + ps);
            assertTrue(ps.get(0).run(sim), sim.lastRefusal());
            int now = com.hf4all.game.engine.FuelTrack.fuelSteps(sim.state().players.get(me).stacks.rocket.fuel);
            assertTrue(now > fuel, "fuel " + fuel + " -> " + now);
            fuel = now;
            refuels++;
            sim.state().turn = com.hf4all.game.model.Turn.fresh();
            double after = crew.raw(sim.state(), me);
            assertTrue(after < before, "refuel " + refuels + ": " + before + " -> " + after);
            before = after;
        }
        assertTrue(refuels >= 2, "a Rocket more than one refuel from home: " + refuels);
    }
}
