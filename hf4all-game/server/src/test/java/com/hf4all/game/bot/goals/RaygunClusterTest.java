package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The user's scenario of 2026-11-04: a thrifty ship of net thrust about 4 with a raygun robonaut of ISRU 0 (Quantum Cascade Laser) should go
 * and prospect the Koronis cluster (Lacrimosa, Neckar, Dresda, Koronis, Urda around Lagrange 384; Karin A/B/C around 388; Ida at 387): a raygun
 * prospects every Site in reach of its Space in one Operation, many Claims for one action. The cluster is of type S: it is the trip with
 * cards of that type in hand; without them a Vesta or a Ceres hub of the types held ranks first (the formula's T, {@link ProspectOdds}).
 */
class RaygunClusterTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    /** The kit: Metastable Helium (thrust 5, fuel 1) on a Penning Trap, a Bubble Membrane, a Photon Tether Rectenna, the laser (Black side) and a CVD Molding refinery. */
    static final List<String[]> KIT = List.of(new String[]{"CT044", "w"}, new String[]{"CX086", "w"}, new String[]{"CD092", "w"}, new String[]{"CG109", "w"}, new String[]{"CB065", "b"}, new String[]{"CF070", "w"});

    /** The Rocket with the Crew and the kit at the Bank, fuelled, 40 Aquas; the Home Bernal anchored at 91. */
    static GameState scenario(List<String[]> kit, int fuel) {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 40;
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(StateOps.bankNode(p));
        r.cards.add(crew);
        int uid = 990100;
        for (String[] c : kit) r.cards.add(CardInst.patent(c[0], c[1], uid++));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        if (fuel > 0) FuelTrack.addFuel(r.fuel, fuel, "water");
        g.turn = Turn.fresh();
        return g;
    }

    @Test
    void theRaygunShipGoesForTheCluster() {
        GameState g = scenario(KIT, 10);
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.addAll(List.of("CT054", "CT054", "CT054")); // three cards of type S (Timberwind's Black-Side), the most numerous type
        Stack r = p.stacks.rocket;
        System.out.println("ROCKET @" + r.node + " dry " + r.fuel.dry + " fuel " + FuelTrack.fuelSteps(r.fuel) + " aquas " + p.aquas);
        List<CardInst> cards = new ArrayList<>(r.cards);
        cards.removeIf(c -> c.crew != null);
        for (RocketKit.EngineInfo e : RocketKit.enginesOf(g, me, cards)) System.out.println("   engine " + e.engine().name() + " net " + e.net() + " fuel/burn " + e.fuelPerBurn() + " dry " + e.dry());
        for (String hub : List.of("384", "388", "387")) System.out.println("   in reach of " + hub + ": " + GameData.get().map.adjacentSites(hub));
        GameState c = Sim.asCurrent(g, me);
        c.players.get(me).stacks.rocket.node = "384";
        System.out.println("   prospect options at 384: " + Operations.prospectOptions(c).stream().map(o -> o.name + " ISRU " + o.isru + " raygun " + o.raygun + " -> " + o.targets).toList());
        List<Goal> goals = Goals.standard(PARAMS);
        DecisionLog log = new DecisionLog(false);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, log);
        Goals.registerFactories(planner, PARAMS);
        FactoryNetworkGoal fn = null;
        for (Goal goal : goals) if (goal instanceof FactoryNetworkGoal f) fn = f;
        assertNotNull(fn);
        // The status of the real position before the plan, as GoalBot reads it at the start of the Turn (HUB-04: read after the plan it
        // took what the plan's positions left in the goal - out 1 Turn instead of 2 even with every kit ship priced in the search).
        planner.begin(goals);
        fn.begin(planner.context());
        String status = fn.status(g, me);
        GoalPlanner.Plan plan = planner.plan(g, me, goals, null);
        System.out.println("FN status: " + status);
        String text = log.text();
        int i = text.indexOf("importances:");
        System.out.println(text.substring(Math.max(0, i - 60), Math.min(text.length(), i + 5000)));
        assertTrue(status.contains("laser"), "the laser's cluster is the trip: " + status);
        assertTrue(status.contains("Lagrange #384") || status.contains("Lagrange #388") || status.contains("Lagrange #387"), "the Koronis cluster: " + status);
        String first = plan.turns().get(0).actions().get(0).action().label();
        assertTrue(first.startsWith("fly the factory kit"), "the first Turn flies: " + first);
    }

    /** Without a card of type S the Koronis cluster loses to a hub of the types held, with a sure Size 6 among its Sites. */
    @Test
    void withoutCardsOfItsTypeTheClusterLosesToAWellTypedHub() {
        GameState g = scenario(KIT, 10);
        int me = g.current;
        List<Goal> goals = Goals.standard(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(goals);
        FactoryNetworkGoal fn = null;
        for (Goal goal : goals) if (goal instanceof FactoryNetworkGoal f) fn = f;
        assertNotNull(fn);
        fn.begin(planner.context());
        FactoryKitGoal.Kit kit = fn.kit(g, me);
        List<FactoryNetworkGoal.SiteChoice> choices = fn.sites(g, me, kit, fn.wantedType(g, me));
        ProspectOdds.Reading best = ProspectOdds.planned(g, me, kit, List.of()).read(choices.get(0).node(), t -> true);
        assertTrue(best.targets().stream().anyMatch(id -> GameData.get().map.node(id).size >= 6 && List.of("V", "C").contains(GameData.get().map.node(id).spec)), "a sure Size 6 of a type held: " + choices.get(0));
        FactoryNetworkGoal.SiteChoice koronis = choices.stream().filter(c -> c.node().equals("384")).findFirst().orElseThrow(); // priced: the candidates are cut on the rank
        assertTrue(choices.get(0).prospect() < koronis.prospect());
    }

    /** Game L of 2026-11-04: one fuel step at Hohmann 454, the Kleopatra Sites a leg away. Where the kit refuels the landing needs no fuel kept, without its ISRU card it does. */
    @Test
    void aShipThatRefuelsThereKeepsNoFuelForTheLiftoff() {
        GameState g = scenario(KIT, 1);
        int me = g.current;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        r.node = "454";
        assertEquals(1, FuelTrack.fuelSteps(r.fuel));
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(Goals.standard(PARAMS));
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", planner.context());
        com.hf4all.game.bot.RoutePlan landing = RocketKit.routes(planner.context(), ship, "454", 1, g.cyclePos).best("457");
        assertNotNull(landing, "a leg away");
        assertEquals(0, landing.fuelLeft, "the fuel just does");
        assertTrue(Operations.refuelsOn(g, p, r, "457"), "the laser's ISRU 0 on Hydration 1");
        assertTrue(RocketKit.landsSafely(g, me, ship, landing, PARAMS), "no reserve where it refuels");
        r.cards.removeIf(c -> c.id.equals("CB065"));
        assertTrue(!Operations.refuelsOn(g, p, r, "457"), "the laser gone: no ISRU card");
        assertTrue(!RocketKit.landsSafely(g, me, ship, landing, PARAMS), "the reserve again");
    }

    /** Seed 7 P1 Y40: the cargo moves the Wet chit along the red line, so the hypothetical ship holds the steps the engine will leave, not those of the lighter stack. */
    @Test
    void theShipPlannedWithItsCargoHoldsTheStepsTheEngineLeaves() {
        GameState g = scenario(KIT, 0);
        List<CardInst> cards = new ArrayList<>(g.players.get(g.current).stacks.rocket.cards);
        cards.removeIf(x -> x.crew != null);
        RocketKit.EngineInfo engine = RocketKit.enginesOf(g, g.current, cards, false).get(0);
        for (int[] c : new int[][]{{10, 12, 2}, {10, 12, 4}, {5, 9, 3}, {12, 20, 6}}) {
            com.hf4all.game.model.Fuel f = FuelTrack.create(c[0]);
            f.wet = FuelTrack.massToStep(c[0]) + c[2];
            com.hf4all.game.model.Fuel moved = FuelTrack.create(c[0]);
            moved.wet = f.wet;
            FuelTrack.setDry(moved, c[1], "red");
            RocketKit.Ship ship = RocketKit.shipAt("91", List.of(new RocketKit.EngineInfo(engine.engine(), engine.net(), engine.fuelPerBurn(), c[1])), f);
            assertEquals(FuelTrack.fuelSteps(moved), ship.fuelSteps(), "Dry " + c[0] + " to " + c[1] + " with " + c[2] + " steps");
            assertEquals(moved.wet, ship.wetStep());
        }
    }

    /** A Factory of ours refuels anything that lands, a rival's is not read as ours. */
    @Test
    void aFactoryOfOursRefuelsWithoutAnIsruCard() {
        GameState g = scenario(KIT, 1);
        int me = g.current;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        r.cards.removeIf(c -> c.id.equals("CB065"));
        com.hf4all.game.model.Site s = new com.hf4all.game.model.Site();
        s.claim = me;
        s.factory = true;
        g.sites.put("457", s);
        assertTrue(Operations.refuelsOn(g, p, r, "457"));
        s.claim = 1 - me;
        assertTrue(!Operations.refuelsOn(g, p, r, "457"));
    }

    /** The rest of game L: fired from 454 with the last fuel step, the laser's Claims are the way on, the prospect no loss; the Claim outranks a better Site further away. */
    @Test
    void theLastFuelStepStillFiresTheLaserAndLandsOnItsClaim() {
        GameState g = scenario(KIT, 1);
        int me = g.current;
        g.players.get(me).stacks.rocket.node = "454";
        BotParams threeTurns = BotParams.defaults();
        threeTurns.planner.horizon = 3; // the fire, the leg, the Factory; a whole plan takes a minute
        List<Goal> goals = Goals.standard(threeTurns);
        GoalPlanner planner = new GoalPlanner(threeTurns, new InProcessRoutePlanner(threeTurns), null, new DecisionLog(false));
        Goals.registerFactories(planner, threeTurns);
        GoalPlanner.Plan plan = planner.plan(g, me, goals, null);
        List<String> labels = new ArrayList<>();
        for (var turn : plan.turns()) for (var a : turn.actions()) labels.add(a.action().label());
        assertTrue(labels.get(0).startsWith("prospect"), "the first act fires the laser: " + labels);
        assertTrue(labels.stream().anyMatch(l -> l.startsWith("fly the factory kit")), "and flies to a Claim: " + labels);
        assertTrue(labels.stream().anyMatch(l -> l.startsWith("industrialize")), "and builds there: " + labels);
    }

    /**
     * Seed 7 P0 Y64: Lagrange 354 with 0 fuel, the Sites a free flight away Busted, Ceres claimed and out of reach. A Busted Site still refuels (I6.5): the kit lands on
     * one of them, refuels there and flies to its Claim, no write-off on the way.
     */
    @Test
    void afterTheBustsTheKitRefuelsOnABustedSiteInsteadOfTheWriteOff() { refuelsOnABustToCeres(false); }

    /**
     * Change 158: the same with our Factory of Ceres' type in Ceres' zone (seed 139 fix141 P1 Y65-Y73: the refuels to the Claim were priced
     * without the duplicate penalty the flight after them pays, the refuel raised the distance and the kit stood until its write-off).
     */
    @Test
    void theRefuelsForAClaimPayTheDuplicatePenaltyTheFlightPays() { refuelsOnABustToCeres(true); }

    private void refuelsOnABustToCeres(boolean duplicate) {
        GameState g = scenario(KIT, 0);
        int me = g.current;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        r.node = "354";
        for (String busted : List.of("349", "350", "351", "352")) {
            com.hf4all.game.model.Site s = new com.hf4all.game.model.Site();
            s.busted = true;
            g.sites.put(busted, s);
        }
        com.hf4all.game.model.Site ceres = new com.hf4all.game.model.Site();
        ceres.claim = me;
        g.sites.put("353", ceres);
        if (duplicate) {
            com.hf4all.game.data.GameMap map = GameData.get().map;
            String twin = map.sites().stream().map(n -> n.id)
                    .filter(id -> !List.of("349", "350", "351", "352", "353").contains(id) && !g.sites.containsKey(id))
                    .filter(id -> map.node("353").spec.equals(map.node(id).spec) && map.zoneOf("353").equals(map.zoneOf(id)))
                    .findFirst().orElseThrow();
            com.hf4all.game.model.Site f = new com.hf4all.game.model.Site();
            f.claim = me;
            f.factory = true;
            g.sites.put(twin, f);
        }
        BotParams threeTurns = BotParams.defaults();
        threeTurns.planner.horizon = 3;
        List<Goal> goals = Goals.standard(threeTurns);
        GoalPlanner planner = new GoalPlanner(threeTurns, new InProcessRoutePlanner(threeTurns), null, null);
        Goals.registerFactories(planner, threeTurns);
        planner.begin(goals);
        FactoryNetworkGoal fn = null;
        for (Goal goal : goals) if (goal instanceof FactoryNetworkGoal f) fn = f;
        assertNotNull(fn);
        fn.begin(planner.context());

        FactoryNetworkGoal.Assessment atHub = fn.assess(g, me);
        assertEquals(3, atHub.stage(), atHub.detail());
        assertNotNull(atHub.site(), atHub.detail());
        assertTrue(g.sites.get(atHub.site().node()).busted, atHub.detail());
        assertEquals(0, atHub.site().tanks());
        assertTrue(!StuckShipGoal.stuck(g, me, planner.context(), "rocket", threeTurns), "on its way to the fuel");

        r.node = atHub.site().node();
        FactoryNetworkGoal.Assessment onBust = fn.assess(g, me);
        assertTrue(onBust.detail().startsWith(FactoryNetworkGoal.REFUELS), onBust.detail());
        assertEquals("353", onBust.site().node(), "for our Claim: " + onBust.detail());
        assertTrue(onBust.price() < atHub.price(), "nearer: " + atHub.price() + " -> " + onBust.price());
        RocketKit.Ship onSite = RocketKit.shipOf(g, me, "rocket", planner.context());
        RocketKit.Refuelled toCeres = RocketKit.afterRefuels(g, me, planner.context(), onSite, List.of("353"));
        assertNotNull(toCeres);
        assertTrue(onSite.landing(toCeres.route()).net() > GameData.get().map.node("353").size, "the engine that lands beats the Size, not the thrifty one that gets there on paper");
        double before = fn.distance(g, me);
        assertTrue(fn.boosts(g, me, planner.context()).stream().noneMatch(b -> b.to().startsWith("write-off")), "no write-off while the fuel is here");
        assertTrue(fn.boosts(g, me, planner.context()).stream().anyMatch(b -> b.to().startsWith("refuel")), "the refuel is asked for");

        int refuels = 0;
        FactoryNetworkGoal.Assessment a = onBust;
        while (a.detail().startsWith(FactoryNetworkGoal.REFUELS)) { // every refuel counts, not only the last
            int fts = 0;
            for (Operations.RefuelOpt o : Operations.refuelOptions(g)) if ("rocket".equals(o.key)) fts = Math.max(fts, o.fts);
            assertTrue(fts > 0, "the Bust refuels");
            FuelTrack.addFuel(r.fuel, fts, "water");
            a = fn.assess(g, me);
            double after = fn.distance(g, me);
            assertTrue(after < before, "nearer after refuel " + (++refuels) + ": " + before + " -> " + after + ", " + a.detail());
            before = after;
            assertTrue(refuels <= RocketKit.MAX_REFUELS);
        }
        assertTrue(a.detail().contains("our Claim"), a.detail());
        assertEquals("353", a.site().node(), a.detail());
    }

    /** Nothing a free flight away refuels the kit: the write-off stays the answer. */
    @Test
    void withoutASiteToRefuelOnTheKitIsWrittenOff() {
        GameState g = scenario(KIT, 0);
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket.node = "354";
        BotParams params = BotParams.defaults();
        List<Goal> goals = Goals.standard(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(goals);
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", planner.context());
        assertNotNull(RocketKit.refuelStop(g, me, planner.context(), ship), "the laser's ISRU refuels on a Site nearby");
        p.stacks.rocket.cards.removeIf(c -> c.id.equals("CB065"));
        planner.begin(goals);
        assertEquals(null, RocketKit.refuelStop(g, me, planner.context(), RocketKit.shipOf(g, me, "rocket", planner.context())), "no ISRU card, no stop");
    }

    /** At the hub the laser prospects every Site in reach in one Operation; with the Claims made, the goal lands on the biggest. */
    @Test
    void theLaserProspectsEverySiteInReachAtOnce() {
        GameState g = scenario(KIT, 10);
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket.node = "384";
        List<Goal> goals = Goals.standard(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(goals);
        FactoryNetworkGoal fn = null;
        for (Goal goal : goals) if (goal instanceof FactoryNetworkGoal f) fn = f;
        assertNotNull(fn);
        FactoryKitGoal.Kit aboard = FactoryKitGoal.kitIn(g, me, p.stacks.rocket, GameData.get().map.zoneOf("384"));
        assertNotNull(aboard, "the kit works in the " + GameData.get().map.zoneOf("384") + " zone");
        assertTrue(FactoryNetworkGoal.raygun(aboard), "a laser kit");
        ProspectOdds.Reading odds = ProspectOdds.now(g, me, p.stacks.rocket, aboard).read("384", t -> true);
        assertEquals(10, odds.targets().size(), "the cluster in reach: " + odds.targets());
        assertTrue(odds.x() + odds.pAny() >= 2.5, "about three Claims per Operation: " + odds);
        assertTrue(FactoryNetworkGoal.isHub(g, me, "384", odds.targets(), false));
        assertTrue(!StateOps.atBank(p, "384"), "no Bank at the hub");
        FactoryNetworkGoal.Assessment now = fn.assessNow(g, me);
        assertEquals(4, now.stage(), "assessNow: " + now.detail());
        FactoryNetworkGoal.Assessment a = fn.assess(g, me);
        assertEquals(4, a.stage(), a.detail());
        assertTrue(a.detail().contains("with the laser") && a.detail().contains("10 Sites"), a.detail());
        double before = fn.distance(g, me);
        com.hf4all.game.bot.goals.leaf.ClaimLeaf leaf = new com.hf4all.game.bot.goals.leaf.ClaimLeaf(com.hf4all.game.bot.goals.leaf.ClaimLeaf.args("rocket", "381"), PARAMS);
        leaf.begin(planner.context());
        List<com.hf4all.game.bot.MacroAction> ps = leaf.propose(g, me, planner.context());
        assertEquals(1, ps.size(), "one prospect: " + ps);
        assertTrue(ps.get(0).label().contains("10 Sites"), ps.get(0).label());
        com.hf4all.game.bot.Simulator sim = new com.hf4all.game.bot.Simulator(g, me, PARAMS);
        assertTrue(ps.get(0).run(sim), sim.lastRefusal());
        int claims = 0;
        for (String id : List.of("397", "390", "389", "392", "391", "383", "382", "381", "380", "379")) {
            com.hf4all.game.model.Site s = sim.state().sites.get(id);
            if (s != null && s.claim != null && s.claim == me) claims++;
        }
        // Change 274 (sim-vs-real-09, EXP-01): the simulation wins the expected Claims of the Operation (round(sum of the chances), at least one),
        // not every target; with the change off the best-outcome dice still claim the cluster.
        java.util.LinkedHashMap<String, Double> chance = ProspectOdds.chances(g, me, "384", odds.targets(), true);
        com.hf4all.game.bot.goals.leaf.ClaimLeaf.Laser laser = com.hf4all.game.bot.goals.leaf.ClaimLeaf.laser(chance);
        int expected = odds.targets().size() - laser.losses().size() + (laser.losses().contains(com.hf4all.game.model.SimHooks.FIRST_SITE) ? 1 : 0);
        double sum = chance.values().stream().mapToDouble(Double::doubleValue).sum();
        assertEquals(expected, claims, "the expected Claims of the Operation (chances " + chance + ")");
        assertTrue(claims >= 1 && Math.abs(claims - sum) <= 1, "about the sum of the chances " + sum + ": " + claims);
        BotParams off = com.hf4all.game.util.Json.copy(PARAMS, BotParams.class);
        off.planner.laserClaims = false;
        com.hf4all.game.bot.goals.leaf.ClaimLeaf best = new com.hf4all.game.bot.goals.leaf.ClaimLeaf(com.hf4all.game.bot.goals.leaf.ClaimLeaf.args("rocket", "381"), off);
        best.begin(planner.context());
        com.hf4all.game.bot.Simulator allWon = new com.hf4all.game.bot.Simulator(g, me, off);
        assertTrue(best.propose(g, me, planner.context()).get(0).run(allWon), allWon.lastRefusal());
        int bestClaims = 0;
        for (String id : List.of("397", "390", "389", "392", "391", "383", "382", "381", "380", "379")) {
            com.hf4all.game.model.Site s = allWon.state().sites.get(id);
            if (s != null && s.claim != null && s.claim == me) bestClaims++;
        }
        assertTrue(bestClaims >= 5, "laserClaims off: the best-outcome dice claim the cluster: " + bestClaims);
        StringBuilder sb = new StringBuilder();
        for (String id : List.of("397", "390", "389", "392", "391", "383", "382", "381", "380", "379")) { com.hf4all.game.model.Site s = sim.state().sites.get(id); sb.append(id).append('=').append(s == null ? "-" : s.claim).append(' '); }
        List<FactoryNetworkGoal.SiteChoice> choices = fn.sites(sim.state(), me, aboard, null);
        for (int k = 0; k < Math.min(6, choices.size()); k++) sb.append(" | choice ").append(choices.get(k).node()).append(' ').append(GameData.get().map.name(choices.get(k).node())).append(" score ").append(choices.get(k).score()).append(" tries ").append(choices.get(k).tries()).append(" out ").append(choices.get(k).out() == null ? "-" : choices.get(k).out().turns);
        FactoryNetworkGoal.Assessment after = fn.assess(sim.state(), me);
        assertTrue(after.detail().contains("our Claim"), after.detail() + " | " + sb);
        assertEquals(3, after.stage(), after.detail());
        assertTrue(after.detail().contains("our Claim"), after.detail());
        assertTrue(FactoryNetworkGoal.ownOpenClaim(sim.state(), me, after.site().node()), "one of the cluster's Claims: " + after.detail());
        assertEquals(1, after.site().out().turns, "a leg away: " + after.detail());
        assertTrue(fn.distance(sim.state(), me) < before, "nearer the Factory: " + before + " -> " + fn.distance(sim.state(), me));
    }
}
