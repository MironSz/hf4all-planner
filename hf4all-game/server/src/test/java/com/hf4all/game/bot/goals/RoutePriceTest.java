package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BeltRisk;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.TestRoutes;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A route's price: the Turns to get the water it burns, half the Turns flown, FINAO in Turns and a heavy risk. */
class RoutePriceTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private record Setup(GoalContext ctx, FactoryNetworkGoal goal) {}

    private static Setup setup() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal));
        return new Setup(planner.context(), goal);
    }

    private static RocketKit.Ship ship(GameState g, int me, String node, int dry, int fuel, boolean atBank) {
        RocketKit.EngineInfo crew = RocketKit.bestEngineOf(g, me, List.of());
        return new RocketKit.Ship("rocket", node, crew.engine(), dry, fuel, FuelTrack.massToStep(dry) + fuel, atBank);
    }

    private static CardInst rocket(GameState g, int me, String side, int uid, String node) {
        Player p = g.players.get(me);
        CardInst card = CardInst.patent(g.decks.get("generator").get(0), side, uid);
        Stack r = p.stacks.rocket != null ? p.stacks.rocket : Stack.at(node);
        r.cards.add(card);
        p.stacks.rocket = r;
        return card;
    }

    /** Change 130: a Turn of the route that ends in open space before a red-season Event Roll (a Solar Flare) adds the chance the CME Roll takes a card. */
    @Test
    void aTurnEndingInOpenSpaceBeforeASolarFlareIsPricedAsARisk() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket = null;
        CardInst card = rocket(g, me, "w", 9001, "229");
        var rules = GameData.get().rules;
        int flare = -1, calm = -1;
        for (int i = 0; i < rules.cycle.size(); i++) {
            boolean red = rules.cycle.get(i).event() && "red".equals(rules.seasonAt(i));
            if (red && flare < 0) flare = i;
            if (!red && calm < 0) calm = i;
        }
        RocketKit.Ship ship = new RocketKit.Ship("rocket", "229", RocketKit.bestEngineOf(g, me, List.of()).engine(), 5, 3, FuelTrack.massToStep(5) + 3, false);
        RoutePlan open = TestRoutes.oneLeg("229", List.of("316"), 0);
        RoutePlan site = TestRoutes.oneLeg("229", List.of("365"), 0);
        g.cyclePos = Math.floorMod(flare - 1, rules.cycle.size());
        RoutePrice price = RoutePrice.of(g, me, null, ship, PARAMS);
        assertTrue(price.flareLoss(open, 0) > 0, "open space before a flare: rad " + com.hf4all.game.engine.Cards.stats(card).radOr0());
        // change 219: a red Event Roll is a Solar Flare on 5-6 only (1-2 Inspiration, 3 Glitch, 4 Pad Explosion)
        assertTrue(price.flareLoss(open, 0) <= RoutePrice.FLARE_CHANCE + 1e-9, "at most the chance of the flare itself: " + price.flareLoss(open, 0));
        assertEquals(2.0 / 6, RoutePrice.FLARE_CHANCE, 1e-12);
        assertEquals(0, price.flareLoss(site, 0), 1e-9, "a Site is a bunker");
        assertTrue(price.turns(open) > price.turns(site), "the open-space end is dearer");
        g.cyclePos = Math.floorMod(calm - 1, rules.cycle.size());
        assertEquals(0, RoutePrice.of(g, me, null, ship, PARAMS).flareLoss(open, 0), 1e-9, "no red Event Roll after this Turn");
        assertEquals(price.flareLoss(open, 0), RoutePrice.of(g, me, null, ship, PARAMS).flareLoss(open, Math.floorMod(flare - calm, rules.cycle.size())), 1e-9, "a later Turn reads its own year");
    }

    /**
     * sim-vs-real 04: a stack that has flown this Turn meets this year's Event Roll where it stands, and its route is next year's (seed 92919
     * g16 P0 Y33: the leg ended at Hohmann #441 before a red Event Roll and read as no risk; the Solar Flare took the radiator and the robonaut).
     */
    @Test
    void aStackThatHasFlownMeetsThisYearsFlareWhereItStands() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket = null;
        rocket(g, me, "w", 9001, "316");
        var rules = GameData.get().rules;
        int flare = -1;
        for (int i = 0; i < rules.cycle.size() && flare < 0; i++) if (rules.cycle.get(i).event() && "red".equals(rules.seasonAt(i))) flare = i;
        g.cyclePos = Math.floorMod(flare - 1, rules.cycle.size()); // this year ends with a red Event Roll
        RocketKit.Ship open = new RocketKit.Ship("rocket", "316", RocketKit.bestEngineOf(g, me, List.of()).engine(), 5, 3, FuelTrack.massToStep(5) + 3, false);
        RocketKit.Ship site = new RocketKit.Ship("rocket", "365", open.engine(), 5, 3, FuelTrack.massToStep(5) + 3, false);
        double before = RoutePrice.of(g, me, null, open, PARAMS).turns();
        assertEquals(0, before, 1e-9, "not flown yet: the Turn's own leg carries the flare");
        g.turn.moved = true;
        RoutePrice flown = RoutePrice.of(g, me, null, open, PARAMS);
        assertTrue(flown.flareNow("316") > 0 && flown.turns() > 0, "flown into open space before the flare: " + flown.turns());
        assertTrue(flown.flareNow("316") <= RoutePrice.FLARE_CHANCE + 1e-9, "change 219: a flare on 5-6 of the Event Roll only");
        assertEquals(0, RoutePrice.of(g, me, null, site, PARAMS).turns(), 1e-9, "flown onto a Site: sheltered");
    }

    /**
     * Change 220 (SVR-01): a glitched ship rolls a Glitch Roll at every flyby; a value that takes its last thruster strands it (seed 98113 g30
     * P0 Y36: the crewless Rocket lost In-core Thermionic and De Laval Nozzle at the flyby #252 and was written off).
     */
    @Test
    void aGlitchedShipPaysTheStrandingChanceOfEveryFlyby() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket = null;
        String node = "316";
        CardInst thruster = null;
        for (String id : g.decks.get("thruster")) {
            CardInst c = CardInst.patent(id, "w", 9100);
            Integer rad = com.hf4all.game.engine.Cards.stats(c).rad;
            if (rad != null && rad >= 1 && rad <= 6 && !RocketKit.enginesOfExactly(g, me, List.of(c), node).isEmpty()) { thruster = c; break; }
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(thruster != null, "a thruster that flies alone");
        Stack r = Stack.at(node);
        r.cards.add(thruster);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        int rad = com.hf4all.game.engine.Cards.stats(thruster).rad;
        assertEquals(java.util.Set.of(rad), RocketKit.strandingRads(g, me, r, node), "its only thruster's rad strands it");
        RocketKit.Ship ship = new RocketKit.Ship("rocket", node, RocketKit.bestEngineOf(g, me, List.of()).engine(), 5, 3, FuelTrack.massToStep(5) + 3, false);
        RoutePlan viaFlyby = TestRoutes.oneLeg(node, List.of("252", "147"), 0);
        RoutePlan noFlyby = TestRoutes.oneLeg(node, List.of("318", "360"), 0);
        assertEquals(0, RoutePrice.of(g, me, null, ship, PARAMS).glitchStrandLoss(viaFlyby), 1e-9, "not glitched: no Glitch Roll");
        r.glitch = true;
        RoutePrice glitched = RoutePrice.of(g, me, null, ship, PARAMS);
        assertEquals(1.0 / 6, glitched.glitchStrandLoss(viaFlyby), 1e-9, "one flyby, one stranding value");
        assertEquals(0, glitched.glitchStrandLoss(noFlyby), 1e-9, "no flyby, no Glitch Roll");
        assertTrue(glitched.turns(viaFlyby) > glitched.turns(noFlyby), "the flyby is dearer for the glitched ship");
    }

    @Test
    void waterIsWhatTheStepsHoldFromTheBottomOfTheStrip() {
        assertEquals(2, RoutePrice.water(5, FuelTrack.massToStep(7) - FuelTrack.massToStep(5)), 1e-9);
        int interval = FuelTrack.interval(5);
        assertEquals(1.0 / interval, RoutePrice.water(5, 1), 1e-9, "a step inside an interval counts as its share");
        assertEquals(0, RoutePrice.water(5, 0), 1e-9);
    }

    @Test
    void atABankAnAquaIsATurnAFlightTurnIsHalfOneAndFinaoIsPaidInTurns() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket = null;
        RocketKit.Ship ship = ship(g, me, StateOps.bankNode(p), 5, 0, true);
        int steps = FuelTrack.massToStep(9) - FuelTrack.massToStep(5);
        RoutePlan r = TestRoutes.route("a", "b", 3, 2, 0, steps);
        double price = RoutePrice.of(g, me, null, ship, PARAMS).turns(r);
        assertEquals(0.5 * 3 + 4 + 2 * Actions.finaoCost(g, p), price, 1e-9);
    }

    /** Fix of 2026-11-04: the water aboard is paid for; a route the fuel aboard covers costs its Turns and risk only, and a leg flown never makes the rest dearer. */
    @Test
    void theWaterAboardIsNotPricedAgain() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket = null;
        int steps = FuelTrack.massToStep(9) - FuelTrack.massToStep(5);
        RoutePlan whole = TestRoutes.route("a", "b", 3, 0, 0, steps);
        RocketKit.Ship empty = ship(g, me, "116", 5, 0, false);
        RocketKit.Ship full = ship(g, me, "116", 5, steps, false);
        assertEquals(0.5 * 3 + 4, RoutePrice.of(g, me, null, empty, PARAMS).turns(whole), 1e-9, "no fuel aboard: the whole route's water");
        assertEquals(0.5 * 3, RoutePrice.of(g, me, null, full, PARAMS).turns(whole), 1e-9, "the fuel aboard covers it: the Turns only");
        RocketKit.Ship half = ship(g, me, "116", 5, steps / 2, false);
        assertEquals(0.5 * 3 + RoutePrice.water(5, steps - steps / 2), RoutePrice.of(g, me, null, half, PARAMS).turns(whole), 1e-9, "only the shortfall");
        RoutePlan rest = TestRoutes.route("c", "b", 2, 0, 0, steps - 1);
        assertTrue(RoutePrice.of(g, me, null, full, PARAMS).turns(rest) < RoutePrice.of(g, me, null, full, PARAMS).turns(whole), "a leg flown: the rest is cheaper");
    }

    @Test
    void aSlowThriftyRouteBeatsAFastThirstyOne() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket = null;
        RocketKit.Ship ship = ship(g, me, StateOps.bankNode(p), 5, 0, true);
        RoutePlan fast = TestRoutes.route("a", "b", 1, 0, 0, FuelTrack.massToStep(11) - FuelTrack.massToStep(5));
        RoutePlan slow = TestRoutes.route("a", "b", 4, 0, 0, FuelTrack.massToStep(7) - FuelTrack.massToStep(5));
        RoutePrice price = RoutePrice.of(g, me, null, ship, PARAMS);
        assertTrue(price.order().compare(slow, fast) < 0, price.turns(slow) + " < " + price.turns(fast));
    }

    @Test
    void theRiskGrowsWithTheWholeShipsMassAndItsBlackAndPurpleCards() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        p.stacks.rocket = null;
        CardInst white = rocket(g, me, "w", 995000, bank);
        int belt = 20;
        double pFail = BeltRisk.pFailOfWorst(List.of(white), belt);
        assertTrue(pFail > 0, "the belt can take the card");
        RoutePlan r = TestRoutes.route("a", "b", 0, 0, belt, 0);

        RocketKit.Ship light = ship(g, me, bank, 5, 0, true), heavy = ship(g, me, bank, 12, 0, true);
        assertEquals(pFail * 5, RoutePrice.of(g, me, null, light, PARAMS).turns(r), 1e-9);
        assertEquals(pFail * 12, RoutePrice.of(g, me, null, heavy, PARAMS).turns(r), 1e-9);

        white.side = "b";
        assertEquals(pFail * (5 + 6), RoutePrice.of(g, me, null, light, PARAMS).turns(r), 1e-9, "a black card");
        String purple = GameData.get().cards.allIds().stream().filter(id -> GameData.get().cards.def(id).p != null).findFirst().orElseThrow();
        p.stacks.rocket.cards.add(CardInst.patent(purple, "p", 995001));
        double pBoth = BeltRisk.pFailOfWorst(p.stacks.rocket.cards, belt);
        assertEquals(pBoth * (5 + 12), RoutePrice.of(g, me, null, light, PARAMS).turns(r), 1e-9, "and a purple one");
    }

    @Test
    void onAWateredSiteTheWaterCostsWhatARefuelThereYieldsAndALegOffItIsNotDearer() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        List<String> ids = FactoryNetworkGoalTest.kitInHand(s.goal(), g, me);
        List<CardInst> kit = new ArrayList<>();
        for (String id : ids) { p.hand.remove(id); kit.add(CardInst.patent(id, "w", 996000 + kit.size())); }
        Stack probe = Stack.at(GameData.get().map.leo);
        probe.cards.addAll(kit);
        int isru = FactoryKitGoal.kitIn(g, me, probe, "earth").isru();
        String site = null;
        for (var n : GameData.get().map.sites()) if (n.size >= 3 && Operations.siteWater(g, p, n.id) > isru && !Operations.isLuna(n.id)) { site = n.id; break; }
        assertNotNull(site, "a Site with water above the kit's ISRU");
        Stack r = Stack.at(site);
        r.cards.addAll(kit);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);

        int yield = Operations.refuelOptions(com.hf4all.game.bot.Sim.asCurrent(g, me)).stream().filter(o -> "rocket".equals(o.key) && o.grade == null).mapToInt(o -> o.fts).max().orElse(0);
        assertTrue(yield > 1, "the refuel yields more than the Bank's Aqua a Turn: " + yield);
        RocketKit.Ship ship = ship(g, me, site, 5, 0, false);
        int steps = FuelTrack.massToStep(9) - FuelTrack.massToStep(5);
        RoutePlan whole = TestRoutes.route(site, "b", 2, 0, 0, steps);
        double onSite = RoutePrice.of(g, me, s.ctx(), ship, PARAMS).turns(whole);
        assertEquals(0.5 * 2 + 4.0 / yield, onSite, 1e-9);

        // The leg off it: the water aboard came from that Site, the rest of the route is no dearer.
        r.node = "116";
        RocketKit.Ship off = ship(g, me, "116", 5, 0, false);
        RoutePlan rest = TestRoutes.route("116", "b", 1, 0, 0, steps / 2);
        assertEquals(yield, RoutePrice.waterPerTurn(g, me, s.ctx(), off), 1e-9, "the last source's rate");
        assertTrue(RoutePrice.of(g, me, s.ctx(), off, PARAMS).turns(rest) < onSite);
    }

    @Test
    void aSimulationDoesNotMoveTheRememberedRate() {
        Setup s = setup();
        s.ctx().waterRate("rocket", 7);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        RocketKit.Ship off = ship(g, me, "116", 5, 0, false);
        assertEquals(7, RoutePrice.waterPerTurn(g, me, s.ctx(), off), 1e-9, "open space reads it");
        assertEquals(1, RoutePrice.waterPerTurn(g, me, null, off), 1e-9, "1 without a memory");
    }

    @Test
    void theFlightLeafAndTheWayHomeUseThePrice() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        Stack r = Stack.at("116");
        r.cards.add(p.stacks.get(loc.key()).cards.remove(loc.idx()));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 12, "water");

        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", s.ctx());
        assertNotNull(ship);
        RoutePlan home = RocketKit.returnHome(g, me, s.ctx(), ship);
        assertNotNull(home, "the Crew has a way home");
        RoutePrice price = RoutePrice.of(g, me, s.ctx(), ship, PARAMS);
        Routes routes = RocketKit.routes(s.ctx(), ship, ship.node(), ship.fuelSteps(), g.cyclePos);
        RoutePlan cheapest = routes.all(StateOps.bankNode(p)).stream().min(Comparator.comparingDouble(x -> price.turns(x))).orElseThrow();
        assertTrue(price.turns(home) <= price.turns(cheapest) + 1 + 1e-9, "the cheapest, or one leg within a Turn of it: " + home + " vs " + cheapest);

        FlightLeaf leaf = new FlightLeaf(FlightLeaf.args("rocket", StateOps.bankNode(p), null), PARAMS);
        leaf.begin(s.ctx());
        assertEquals(new Currency(PARAMS).turns(price.turns(home)), leaf.priced(g, me, FlightLeaf.Plan.of(home)), 1e-9);
    }

    @Test
    void theRiskIsPricedOnTheKitOfAShipNotOnTheMapYet() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket = null;
        RocketKit.Ship ship = new RocketKit.Ship(null, StateOps.bankNode(p), RocketKit.bestEngineOf(g, me, List.of()).engine(), 5, 0, FuelTrack.massToStep(5), true);
        CardInst card = CardInst.patent(g.decks.get("generator").get(0), "w", 995100);
        RoutePlan r = TestRoutes.route("a", "b", 0, 0, 20, 0);
        assertEquals(0, RoutePrice.of(g, me, null, ship, PARAMS).turns(r), 1e-9, "nothing aboard");
        assertTrue(RoutePrice.of(g, me, null, ship, PARAMS).with(List.of(card)).turns(r) > 0, "the kit aboard");
    }
}
