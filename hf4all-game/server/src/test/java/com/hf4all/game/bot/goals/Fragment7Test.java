package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.AnchorLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.FuelTrack;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fragment 7 (BOT-KONCEPCJA-3, section 8.7), the Factory that was never built in the seed-7 game: the kit's transport prices the
 * flight leg by leg (a leg off the route is no gain), asks for the Aquas of the tanks it cannot pay, flies on with the Crew after
 * the first leg (no rendezvous at the Bank once the kit is aboard), the prospect on the Site is priced on its gain (a failed Size
 * Roll costs the attempt only), and the first Home Bernal's anchoring takes along a Crew that would be stranded in LEO (2B3a).
 */
class Fragment7Test {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    static { PARAMS.factoryNetwork.maxFuelTanks = 24; } // this fixture's Rocket reaches no Site on fewer
    private static final Currency CUR = new Currency(PARAMS);

    /** A factory network bound to a fresh planner's context (with the Home Bernal goal, as the bot lists them). */
    record Setup(FactoryNetworkGoal goal, GoalContext ctx) {}

    static Setup setup() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal));
        return new Setup(goal, planner.context());
    }

    /**
     * The Home Bernal at 91 and the factory kit boosted there; with {@code fuel >= 0} assembled with the Crew into a Rocket with
     * {@code fuel} tanks.
     */
    static GameState kitRocketAtHome(Setup s, int fuel) {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        FactoryNetworkGoalTest.kitInHand(s.goal(), g, me);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) items.add(Map.of("handIdx", i));
        p.aquas = 40;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, null, true).args());
        g.turn = Turn.fresh();
        if (fuel < 0) return g;
        Stack home = p.stacks.get(StateOps.crewLocation(g, p).key());
        Stack r = Stack.at(home.node);
        for (int i = home.cards.size() - 1; i >= 0; i--) {
            CardInst c = home.cards.get(i);
            if (c.crew != null || !BernalStack.isBernalCard(c)) r.cards.add(0, home.cards.remove(i));
        }
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        if (fuel > 0) FuelTrack.addFuel(r.fuel, fuel, "water");
        return g;
    }

    /** The factory network's ask to fly the kit. */
    private static Boost kitAsk(Setup s, GameState g, int me) {
        FactoryNetworkGoal.Assessment a = s.goal().assess(g, me);
        assertEquals(3, a.stage(), a.detail());
        List<Boost> bs = s.goal().boosts(g, me, s.ctx());
        Boost b = bs.stream().filter(x -> TransportGoal.NAME.equals(x.to()) && "kit".equals(x.params().get("cargo"))).findFirst()
                .orElseThrow(() -> new AssertionError("the kit's transport: " + bs));
        return b;
    }

    /** The transport goal the ask creates, bound to the same context. */
    private static TransportGoal transport(Setup s, GameState g, int me, Boost b) {
        TransportGoal t = new TransportGoal(b.params(), PARAMS);
        t.begin(s.ctx());
        t.receive(g, me, List.of(b));
        return t;
    }

    @Test
    void theKitTransportCountsTheLegAlongTheRouteAndNotALegOffIt() {
        Setup s = setup();
        GameState g = kitRocketAtHome(s, -1); // the Crew and the kit at the Home Bernal: the Rocket is assembled by the flight
        int me = g.current;
        g.players.get(me).aquas = 40; // the tanks paid for
        Boost ask = kitAsk(s, g, me);
        TransportGoal t = transport(s, g, me, ask);
        RoutePlan route = ((TransportGoal.Plan) ask.payload()).flight().route();
        assertNotNull(route, "the network's route for the kit");
        double atBank = t.distance(g, me);
        assertTrue(atBank >= CUR.turns(route.turns) - 1e-9, "the Turns of the whole route: " + atBank);

        // The first leg, as the planner tries it: the flight leaf the transport asks for, on a simulation (the rest is remembered).
        Boost fly = t.boosts(g, me, s.ctx()).stream().filter(x -> FlightLeaf.NAME.equals(x.to())).findFirst().orElseThrow();
        FlightLeaf leaf = new FlightLeaf(fly.params(), PARAMS);
        leaf.begin(s.ctx());
        leaf.receive(g, me, List.of(fly));
        List<MacroAction> legs = leaf.propose(g, me, s.ctx());
        assertEquals(1, legs.size(), "the leg: " + legs);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(legs.get(0).run(sim), "the kit flies its first leg");
        GameState after = sim.state();
        Stack r = after.players.get(me).stacks.rocket;
        assertNotNull(r, "the Rocket assembled");
        double along = t.distance(after, me);
        assertTrue(along < atBank, "a leg along the route is a gain: " + along + " < " + atBank);

        // A leg off the route (here: to LEO), with no route remembered from there: priced by the new route, never a flat Turn.
        r.node = GameData.get().map.leo;
        s.ctx().memo().clear();
        double off = t.distance(after, me);
        FlightLeaf own = new FlightLeaf(FlightLeaf.args("rocket", t.params().get("to"), null), PARAMS);
        own.begin(s.ctx());
        assertEquals(own.distance(after, me), off, 1e-9, "the flight leaf's own route from where the stack stands");
        assertTrue(off > CUR.turns(1) + 1e-9, "more than the flat Turn the transport used to assume off the route: " + off);
    }

    @Test
    void theKitTransportAsksForTheAquasOfTheTanksItCannotPay() {
        Setup s = setup();
        GameState g = kitRocketAtHome(s, -1); // the Crew and the kit at the Home Bernal, no Rocket yet
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = PARAMS.economy.reserveAquas;
        s.ctx().memo().clear();
        Boost ask = kitAsk(s, g, me);
        TransportGoal t = transport(s, g, me, ask);
        int tanks = ((TransportGoal.Plan) ask.payload()).flight().tanks();
        assertTrue(tanks > 0, "no fuel yet: the route loads tanks at the Bank");
        List<Boost> asks = t.boosts(g, me, s.ctx());
        Boost money = asks.stream().filter(b -> AquasLeaf.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("an Aquas ask: " + asks));
        assertTrue(Integer.parseInt(money.params().get("amount")) >= tanks + PARAMS.economy.reserveAquas, "the tanks above the reserve: " + money);
        assertEquals(Boost.Strength.MID, money.strength());
        assertTrue(asks.stream().anyMatch(b -> FlightLeaf.NAME.equals(b.to())), "the flight is still asked: " + asks);

        // Change 244 (economy-02, B008): in the purse the tanks are still the flight's - asked for, so a boost for room in the Hand
        // (AquasLeaf.free) cannot take them (seed 26883 g70 P0 Y61: 12 Aquas, 7 tanks in them, 8 boosted away, the kit flew years later).
        p.aquas = 99;
        s.ctx().memo().clear();
        Boost held = t.boosts(g, me, s.ctx()).stream().filter(b -> AquasLeaf.NAME.equals(b.to())).findFirst()
                .orElseThrow(() -> new AssertionError("the tanks in the purse are still asked for"));
        assertEquals(money.params().get("amount"), held.params().get("amount"), "the same tanks and FINAO, paid for or not");
    }

    @Test
    void theFirstHomeBernalTakesAlongACrewThatWouldBeStrandedInLeo() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        BernalKit.Bundle b = HomeFixtures.bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, fig).args());
        p.stacks.get(fig).node = "91";
        g.turn = Turn.fresh();
        // The Crew in an empty-tanked Rocket in LEO (7 P2 Y7-Y17): once the Bank moves to 91, LEO sells it no fuel.
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(GameData.get().map.leo);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);

        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        AnchorLeaf leaf = new AnchorLeaf(AnchorLeaf.args(fig, "91"), PARAMS);
        planner.begin(List.of(leaf));
        List<MacroAction> ps = leaf.propose(g, me, planner.context());
        assertEquals(1, ps.size(), "the anchoring: " + ps);
        assertTrue(ps.get(0).label().contains("steps out"), ps.get(0).label());
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(ps.get(0).run(sim), "the Crew steps out and the Bernal anchors");
        Player q = sim.state().players.get(me);
        assertTrue(BernalStack.hasHome(q), "anchored");
        StateOps.CrewLoc now = StateOps.crewLocation(sim.state(), q);
        assertEquals(fig, now.key(), "the Crew went along into the Home Bernal (2B3a)");
        assertFalse(q.stacks.rocket != null && q.stacks.rocket.cards.stream().anyMatch(c -> c.crew != null), "no Crew left in LEO");

        // With the fuel for the trip aboard, the Crew stays in its Rocket and flies there itself.
        FuelTrack.addFuel(r.fuel, 10, "water");
        planner.begin(List.of(leaf));
        List<MacroAction> fuelled = leaf.propose(g, me, planner.context());
        assertFalse(fuelled.get(0).label().contains("steps out"), fuelled.get(0).label());
    }

    /** A Site the kit's robonaut can prospect, of Size {@code size} (not Luna). */
    private static String siteFor(GameState g, int me, int isru, int size) {
        for (var n : GameData.get().map.sites()) {
            String id = n.id;
            if (n.size == size && com.hf4all.game.engine.Operations.siteWater(g, g.players.get(me), id) >= isru && !com.hf4all.game.engine.Operations.isLuna(id)) return id;
        }
        throw new AssertionError("no Site of Size " + size);
    }

    @Test
    void theKitFliesOnWithTheCrewAfterTheFirstLeg() {
        Setup s = setup();
        GameState g = kitRocketAtHome(s, 10);
        int me = g.current;
        String site = siteFor(g, me, s.goal().kit(g, me).isru(), 3);
        g.players.get(me).stacks.rocket.node = "86"; // one leg out of the Cycler, the kit and the Crew aboard
        assertTrue(FactoryNetworkGoal.kitWithCrew(g, me), "the kit flies with the Crew");
        assertFalse(FactoryNetworkGoal.crewAtBankNode(g, me));
        Map<String, String> args = TransportGoal.args("kit", "rocket", site, null);
        TransportGoal t = new TransportGoal(args, PARAMS);
        t.begin(s.ctx());
        t.receive(g, me, List.of(Boost.of(GoalId.of(s.goal()), TransportGoal.NAME, args, Boost.Strength.HIGH, "fly the factory kit")));
        List<Boost> asks = t.boosts(g, me, s.ctx());
        assertTrue(asks.stream().noneMatch(b -> CrewHomeGoal.ID.equals(b.to())), "no rendezvous at the Bank with the kit aboard: " + asks);
        assertTrue(asks.stream().anyMatch(b -> FlightLeaf.NAME.equals(b.to()) && site.equals(b.params().get("to"))), "the next leg to the Site: " + asks);
    }

    @Test
    void theKitOnASizeThreeSiteIsProspected() {
        Setup s = setup();
        GameState g = kitRocketAtHome(s, 10);
        int me = g.current;
        String site = siteFor(g, me, s.goal().kit(g, me).isru(), 3);
        g.players.get(me).stacks.rocket.node = site;
        assertEquals(4, s.goal().assess(g, me).stage(), s.goal().assess(g, me).detail());
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(new HomeBernalGoal(PARAMS), goal), null);
        List<GoalPlanner.Scored> first = plan.turns().get(0).actions();
        assertFalse(first.isEmpty(), "the first Turn acts: " + plan.turns().get(0).decisions().get(0).candidates());
        assertTrue(first.get(0).action().label().contains("prospect"), "P(success) 1/2 x the Claim beats waiting on the Site: " + first.get(0).action().label() + " " + plan.turns().get(0).decisions().get(0).candidates());
        assertEquals(Boolean.TRUE, first.get(0).action().evidence().get(GoalPlanner.EV_GAIN_AT_STAKE), "the prospect's risk is priced on its gain");
    }
}
