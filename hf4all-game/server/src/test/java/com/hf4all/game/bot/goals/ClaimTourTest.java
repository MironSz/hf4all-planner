package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Change 103: Claim tours of a Prospector Colonist, below the Factory flights, with a pull to a sail. */
class ClaimTourTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String PROSPECTOR = "M2C187"; // Juiced Cosmonauts: ISRU 3 missile, thrust 10

    /** The Rocket at the Bank with the Crew, and with the Prospector when {@code prospector}. */
    private static GameState atBank(boolean prospector) {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        StateOps.CrewLoc cl = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(cl.key()).cards.remove(cl.idx());
        StateOps.syncFuelDry(p, cl.key());
        p.stacks.rocket = Stack.at(StateOps.bankNode(p));
        p.stacks.rocket.cards.add(crew);
        if (prospector) {
            g.decks.values().forEach(d -> d.remove(PROSPECTOR));
            p.stacks.rocket.cards.add(CardInst.patent(PROSPECTOR, "w", Operations.newUid(g)));
        }
        StateOps.syncRocketDry(p);
        com.hf4all.game.engine.FuelTrack.addFuel(p.stacks.rocket.fuel, 8, "water");
        return g;
    }

    private static GoalContext ctx(ClaimTourGoal tour, FactoryNetworkGoal net) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), net, tour));
        return planner.context();
    }

    @Test
    void onlyAProspectorStartsTheTour() {
        GameState g = atBank(false);
        int me = g.current;
        ClaimTourGoal tour = new ClaimTourGoal(PARAMS);
        ctx(tour, new FactoryNetworkGoal(PARAMS));
        assertFalse(tour.active(g, me), "no Prospector of ours");
        GameState h = atBank(true);
        ClaimTourGoal t2 = new ClaimTourGoal(PARAMS);
        ctx(t2, new FactoryNetworkGoal(PARAMS));
        assertTrue(t2.active(h, me), "a Prospector aboard, the kit still to research");
    }

    @Test
    void theTourComesAfterTheFactoryFlights() {
        GameState g = atBank(true);
        int me = g.current;
        ClaimTourGoal tour = new ClaimTourGoal(PARAMS);
        FactoryNetworkGoal net = new FactoryNetworkGoal(PARAMS);
        ctx(tour, net);
        assertTrue(tour.importance(g, me) < PARAMS.factoryNetwork.priority, "below the network's priority");
        // The kit aboard the Rocket: the network flies it, no tour.
        Player p = g.players.get(me);
        for (String id : List.of("CB059", "CF076", "CG113", "CD103")) {
            g.decks.values().forEach(d -> d.remove(id));
            p.stacks.rocket.cards.add(CardInst.patent(id, "w", Operations.newUid(g)));
        }
        StateOps.syncRocketDry(p);
        assertTrue(FactoryNetworkGoal.kitAboard(g, me), "the kit aboard");
        assertFalse(tour.active(g, me), "the kit aboard: the Factory flight first");
    }

    @Test
    void theTourAsksForASailAndAStop() {
        GameState g = atBank(true);
        int me = g.current;
        ClaimTourGoal tour = new ClaimTourGoal(PARAMS);
        GoalContext ctx = ctx(tour, new FactoryNetworkGoal(PARAMS));
        List<Boost> asks = tour.boosts(g, me, ctx);
        assertTrue(asks.stream().anyMatch(b -> AcquireCardLeaf.NAME.equals(b.to()) && "sail".equals(b.params().get("feature"))), "a sail: " + asks);
        ClaimTourGoal.Stop s = tour.best(g, me);
        assertTrue(s != null, tour.status(g, me));
        assertTrue(asks.stream().anyMatch(b -> FlightLeaf.NAME.equals(b.to())), "the flight to " + s + ": " + asks);
        // On the stop: the Claim, and the distance is lower there.
        double before = tour.distance(g, me);
        g.players.get(me).stacks.rocket.node = s.node();
        ClaimTourGoal t2 = new ClaimTourGoal(PARAMS);
        GoalContext c2 = ctx(t2, new FactoryNetworkGoal(PARAMS));
        assertTrue(t2.boosts(g, me, c2).stream().anyMatch(b -> ClaimLeaf.NAME.equals(b.to()) && s.node().equals(b.params().get("site"))), t2.status(g, me));
        assertTrue(t2.distance(g, me) < before, before + " -> " + t2.distance(g, me));
    }

    @Test
    void aSailIsASailAndCalypsoToo() {
        assertTrue(AcquireCardLeaf.matches(sailId(), "sail"), "a sail thruster");
        assertTrue(ClaimTourGoal.isSail(com.hf4all.game.engine.Cards.stats(CardInst.patent("M2C180", "w", 0))), "Calypso 2 Seed Sail");
        assertFalse(ClaimTourGoal.isSail(com.hf4all.game.engine.Cards.stats(CardInst.patent(PROSPECTOR, "w", 0))));
    }

    /** The stack of ours (not the Rocket) standing where the Rocket stands: the Home Bernal at the Bank. */
    private static String stackBesideRocket(Player p) {
        for (String k : StateOps.STACKS)
            if (!"rocket".equals(k) && p.stacks.get(k) != null && p.stacks.rocket.node.equals(StateOps.stackNode(p, k))) return k;
        return null;
    }

    @Test
    void aRaygunRobonautComesAboardWithItsSupports() {
        GameState g = atBank(true);
        int me = g.current;
        Player p = g.players.get(me);
        String key = stackBesideRocket(p);
        assertTrue(key != null, "a stack of ours beside the Rocket");
        Stack beside = p.stacks.get(key);
        String zone = com.hf4all.game.data.GameData.get().map.zoneOf(p.stacks.rocket.node);
        com.hf4all.game.data.CardDb db = com.hf4all.game.data.GameData.get().cards;
        List<CardInst> pool = new java.util.ArrayList<>();
        for (String d : List.of("generator", "reactor", "radiator"))
            for (String id : g.decks.get(d).subList(0, Math.min(2, g.decks.get(d).size()))) pool.add(CardInst.patent(id, "w", Operations.newUid(g)));
        CardInst rob = null;
        for (String id : db.allIds()) {
            if (!"robonaut".equals(db.deckOf(id))) continue;
            CardInst c = CardInst.patent(id, "w", Operations.newUid(g));
            if (ClaimTourGoal.raygun(com.hf4all.game.engine.Cards.stats(c)) && ClaimTourGoal.withSupports(p.stacks.rocket.cards, c, pool, zone) != null) { rob = c; break; }
        }
        assertTrue(rob != null, "a raygun robonaut that works with these supports");
        String robId = rob.id;
        g.decks.values().forEach(d -> d.remove(robId));
        for (CardInst c : pool) g.decks.values().forEach(d -> d.remove(c.id));
        beside.cards.add(rob);
        beside.cards.addAll(pool);
        ClaimTourGoal tour = new ClaimTourGoal(PARAMS);
        GoalContext ctx = ctx(tour, new FactoryNetworkGoal(PARAMS));
        ClaimTourGoal.Robonaut take = ClaimTourGoal.robonautToTake(g, me, List.of());
        assertTrue(take != null && take.raygun() && take.from().equals(key), "the raygun robonaut from " + key + ": " + take);
        List<CardInst> after = new java.util.ArrayList<>(p.stacks.rocket.cards);
        after.addAll(take.cards());
        assertTrue(com.hf4all.game.engine.Cards.operational(com.hf4all.game.engine.Cards.analyze(after, zone), p.stacks.rocket.cards.size()), "Operational aboard with " + take.cards());
        int uid = rob.uid;
        assertTrue(tour.boosts(g, me, ctx).stream().anyMatch(b -> com.hf4all.game.bot.goals.leaf.TransferLeaf.NAME.equals(b.to())
                && b.params().get("cards").contains(String.valueOf(uid))), "the transfer is asked");
        // Too heavy to burn where it stands: no hand-over.
        List<CardInst> heavy = new java.util.ArrayList<>();
        String big = g.decks.get("reactor").stream().max(java.util.Comparator.comparingInt(id -> com.hf4all.game.engine.Cards.stats(CardInst.patent(id, "w", 0)).massOr0())).orElseThrow();
        int m = Math.max(1, com.hf4all.game.engine.Cards.stats(CardInst.patent(big, "w", 0)).massOr0());
        for (int i = 0; i * m <= com.hf4all.game.engine.FuelTrack.MAX_MASS; i++) heavy.add(CardInst.patent(big, "w", Operations.newUid(g)));
        assertFalse(ClaimTourGoal.fliesWith(g, me, heavy), "no net thrust over the Fuel Strip's end");
        assertTrue(ClaimTourGoal.fliesWith(g, me, List.of()), "the Rocket as it stands flies");
    }

    @Test
    void aRaygunProspectsFromOrbit() {
        GameState g = atBank(true);
        int me = g.current;
        com.hf4all.game.data.GameMap map = com.hf4all.game.data.GameData.get().map;
        var hub = map.raygunHubs().entrySet().stream().filter(e -> !map.isSite(e.getKey())).findFirst().orElseThrow();
        List<String> ts = ClaimTourGoal.targets(g, me, hub.getKey(), false, 99, 0);
        assertTrue(ts.size() >= 2, "a hub off any Site: several Sites from orbit " + ts);
        for (String id : ts) assertFalse(map.node(id).atmo, "no Atmospheric Site at range");
        assertTrue(ClaimTourGoal.targets(g, me, hub.getKey(), false, 0, 99).isEmpty(), "without a raygun nothing from orbit");
    }

    @Test
    void noStopWhereTheRocketCannotBurn() {
        com.hf4all.game.bot.Engines.Handle sail = new com.hf4all.game.bot.Engines.Handle(0, 1, "sail", new com.hf4all.planner.api.EngineSpec(1, 1, true, 0), 1, 0, false, 0);
        int light = com.hf4all.game.engine.FuelTrack.massToStep(1);
        assertTrue(ClaimTourGoal.netIn(sail, "earth", light) > 0, "a sail burns at Earth");
        assertTrue(ClaimTourGoal.netIn(sail, "jupiter", light) <= 0, "and not at Jupiter (1 + Wisp 2 - 3 = 0)");
        assertTrue(ClaimTourGoal.netIn(sail, "neptune", light) == Integer.MIN_VALUE, "nor in the Neptune zone");
        int heavy = com.hf4all.game.engine.FuelTrack.massToStep(30);
        assertTrue(ClaimTourGoal.netIn(sail, "earth", heavy) < ClaimTourGoal.netIn(sail, "earth", light), "the weight class takes thrust away");
    }

    /** The id of the thruster whose White-Side is a sail. */
    private static String sailId() {
        com.hf4all.game.data.CardDb db = com.hf4all.game.data.GameData.get().cards;
        return db.allIds().stream().filter(id -> "thruster".equals(db.deckOf(id)) && db.def(id).w != null && Boolean.TRUE.equals(db.def(id).w.sail)).findFirst().orElseThrow();
    }
}
