package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.Goals;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.bot.goals.RoutePrice;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Politics;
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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The eight leaves of the goal DAG (BOT-KONCEPCJA-3, section 3): distance, satisfies and proposals on small built positions. */
class LeafTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final Currency CUR = new Currency(PARAMS);
    /** The booster of the test boosts. */
    private static final GoalId FROM = GoalId.of("booster");

    static GameState game() {
        return StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)),
                List.of("m0", "m1", "m2"), false, true);
    }

    private static GoalContext context() { return new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null).context(); }

    /** The instance a boost of {@code f} with {@code args} goes to, bound to {@code ctx} and given the boost. */
    @SuppressWarnings("unchecked")
    private static <T extends Goal> T leaf(GoalFactory f, Map<String, String> args, String note, Object payload, GameState g, int me, GoalContext ctx) {
        Goal leaf = f.create(f.identity(args));
        leaf.begin(ctx);
        leaf.receive(g, me, List.of(Boost.of(FROM, f.name(), args, Boost.Strength.HIGH, note).with(payload)));
        return (T) leaf;
    }

    private static boolean run(Simulator sim, MacroAction a) {
        boolean ok = a.run(sim);
        sim.resolvePending();
        return ok;
    }

    /** The Crew moved from the Bank stack into a Rocket at {@code node} with {@code fuel} steps. */
    private static Stack crewRocket(GameState g, int me, String node, int fuel) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(node);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        if (fuel > 0) FuelTrack.addFuel(r.fuel, fuel, "water");
        return r;
    }

    @Test
    void acquireCardResearchesTheDeckAndIsDoneWhenTheCardArrives() {
        GameState g = game();
        int me = g.current;
        GoalContext ctx = context();
        AcquireCardLeaf deck = leaf(AcquireCardLeaf.factory(PARAMS), Map.of("deck", "radiator"), "research a radiator for X", null, g, me, ctx);
        assertEquals("acquire-card[deck=radiator]", deck.id());
        assertEquals(CUR.card(1, PARAMS.research.assumedCost), deck.distance(g, me), 1e-9);
        List<MacroAction> ps = deck.propose(g, me, ctx);
        assertEquals(1, ps.size(), "proposals: " + ps);
        assertEquals("research a radiator for X", ps.get(0).label());
        assertTrue(ps.get(0).servedIds().contains("booster"), "it serves the booster: " + ps.get(0).servedIds());
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)));
        assertEquals(0, deck.distance(sim.state(), me), 1e-9, "a radiator more in the Hand");

        String top = g.decks.get("radiator").get(0), next = g.decks.get("radiator").get(1);
        AcquireCardLeaf card = leaf(AcquireCardLeaf.factory(PARAMS), Map.of("deck", "radiator", "card", next), null, null, g, me, ctx);
        assertTrue(card.propose(g, me, ctx).isEmpty(), "the card is not on top");
        assertFalse(card.satisfies(g, me, card.params()));
        AcquireCardLeaf not = leaf(AcquireCardLeaf.factory(PARAMS), Map.of("deck", "radiator", "not", top), null, null, g, me, ctx);
        assertTrue(not.propose(g, me, ctx).isEmpty(), "never this top");
        g.players.get(me).hand.add(g.decks.get("radiator").remove(1));
        assertTrue(card.satisfies(g, me, card.params()), "owned");
        assertEquals(0, card.distance(g, me), 1e-9);
    }

    @Test
    void aquasSumsTheDemandAndSellsResearchWhileABoosterWaits() {
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        p.aquas = PARAMS.aquas.high(false) + 5;
        GoalContext ctx = context();
        AquasLeaf a = new AquasLeaf(p.aquas + 10, PARAMS);
        a.begin(ctx);
        assertEquals(Map.of(), AquasLeaf.factory(PARAMS).identity(Map.of("amount", "5")), "one instance whatever the amount");
        a.receive(g, me, List.of());
        assertEquals(CUR.worth(p.aquas + 10, false) - CUR.worth(p.aquas, false), a.distance(g, me), 1e-9);
        assertFalse(a.propose(g, me, ctx).stream().anyMatch(x -> x.label().contains(" to sell")), "nothing waits, a full purse");
        a.receive(g, me, List.of(Boost.of(FROM, AquasLeaf.NAME, Map.of("amount", String.valueOf(p.aquas + 5), "by", "9"), Boost.Strength.MID, "a"),
                Boost.of(GoalId.of("other"), AquasLeaf.NAME, Map.of("amount", "15"), Boost.Strength.MID, "b")));
        assertEquals(CUR.worth(p.aquas + 10, false) - CUR.worth(-20, false), a.distance(g, me), 1e-9, "the demand is summed over the boosters");
        assertTrue(a.status(g, me).contains(String.valueOf(p.aquas + 20)) && a.status(g, me).contains("Y9"), a.status(g, me));
        List<MacroAction> ps = a.propose(g, me, ctx);
        assertTrue(ps.stream().anyMatch(x -> x.label().equals("fundraise")));
        assertTrue(ps.stream().anyMatch(x -> x.label().contains(" to sell")), "a booster waits for 25: " + ps);
    }

    @Test
    void boostLeafBoostsTheCardsIntoTheNamedStack() {
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 40;
        String card = g.decks.get("radiator").remove(0);
        p.hand.add(card);
        crewRocket(g, me, GameData.get().map.leo, 0);
        GoalContext ctx = context();
        Map<String, String> args = new java.util.LinkedHashMap<>(BoostLeaf.args(List.of(card), "leo", "rocket"));
        args.put("reserve", "3");
        assertFalse(BoostLeaf.factory(PARAMS).identity(args).containsKey("reserve"), "the reserve does not name the instance");
        BoostLeaf b = leaf(BoostLeaf.factory(PARAMS), args, "boost the radiator", null, g, me, ctx);
        assertTrue(b.distance(g, me) > CUR.turns(1), "the quote and the Operation: " + b.distance(g, me));
        assertFalse(b.satisfies(g, me, b.params()));
        List<MacroAction> ps = b.propose(g, me, ctx);
        assertEquals(1, ps.size());
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
        Player q = sim.state().players.get(me);
        assertTrue(q.stacks.rocket.cards.stream().anyMatch(c -> card.equals(c.id)), "boosted to LEO and into the Rocket");
        assertEquals(0, b.distance(sim.state(), me), 1e-9);
        assertTrue(b.satisfies(sim.state(), me, b.params()));
        p.aquas = 2;
        assertTrue(b.propose(g, me, ctx).isEmpty(), "the boost and its reserve cost more than the Aquas");
    }

    @Test
    void flightLeafFliesTheNextLegHomeAndRemembersTheRest() {
        GoalContext ctx = context();
        for (String node : List.of("482", "523", "398", "116", "152", "257")) {
            GameState g = game();
            int me = g.current;
            crewRocket(g, me, node, 12);
            RoutePlan back = RocketKit.returnHome(g, me, ctx, RocketKit.shipOf(g, me, "rocket", ctx));
            if (back == null) continue;
            FlightLeaf own = leaf(FlightLeaf.factory(PARAMS), FlightLeaf.args("rocket", FlightLeaf.BANK, null), null, null, g, me, ctx);
            FlightLeaf given = leaf(FlightLeaf.factory(PARAMS), FlightLeaf.args("rocket", FlightLeaf.BANK, null), "fly the Crew home", FlightLeaf.Plan.of(back), g, me, ctx);
            assertFalse(own.satisfies(g, me, own.params()));
            // The route's price (RoutePrice: flight Turns, the water not aboard, FINAO, belt risk), as the leaf prices every plan of a ship.
            RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
            assertEquals(CUR.turns(RoutePrice.of(g, me, ctx, ship, PARAMS).turns(back)), given.distance(g, me), 1e-9, "the booster's route priced");
            assertEquals(1, own.propose(g, me, ctx).size(), "its own route home");
            List<MacroAction> ps = given.propose(g, me, ctx);
            assertEquals("fly the Crew home", ps.get(0).label());
            Simulator sim = new Simulator(g, me, PARAMS);
            assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
            Stack r = sim.state().players.get(me).stacks.rocket;
            assertEquals(back.movingLegs().get(0).to(), r.node);
            if (back.movingLegs().size() > 1) assertNotNull(ctx.remembered("rocket", r.node, FuelTrack.fuelSteps(r.fuel), sim.state().cyclePos, back.end), "the rest remembered");
            else assertTrue(given.satisfies(sim.state(), me, given.params()) && given.distance(sim.state(), me) == 0, "at the Bank");
            assertTrue(given.propose(sim.state(), me, ctx).isEmpty(), "moved this Turn");
            return;
        }
        throw new AssertionError("no way home found from the test Spaces");
    }

    @Test
    void flightLeafLegFliesAPlan() {
        GoalContext ctx = context();
        GameState g = game();
        int me = g.current;
        crewRocket(g, me, "116", 12);
        RoutePlan back = RocketKit.returnHome(g, me, ctx, RocketKit.shipOf(g, me, "rocket", ctx));
        assertNotNull(back);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertEquals(Flight.Outcome.FLOWN, FlightLeaf.leg(sim, ctx, "rocket", FlightLeaf.Plan.of(back)), sim.lastRefusal());
    }

    @Test
    void refuelLeafLoadsTanksAtTheBankAndRefuelsOnOurFactory() {
        GoalContext ctx = context();
        GameState g = game();
        int me = g.current;
        g.players.get(me).aquas = 30;
        crewRocket(g, me, GameData.get().map.leo, 0);
        RefuelLeaf steps = leaf(RefuelLeaf.factory(PARAMS), Map.of("stack", "rocket", "steps", "4"), null, null, g, me, ctx);
        assertTrue(steps.distance(g, me) > 0, "tanks to load");
        List<MacroAction> ps = steps.propose(g, me, ctx);
        assertEquals(1, ps.size());
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
        assertTrue(FuelTrack.fuelSteps(sim.state().players.get(me).stacks.rocket.fuel) >= 4);
        assertEquals(0, steps.distance(sim.state(), me), 1e-9);

        StringBuilder seen = new StringBuilder();
        for (String site : List.of("115", "114", "261", "260", "13", "4", "241", "353", "342")) {
            GameState h = game();
            int m = h.current;
            Site s = StateOps.site(h, site);
            s.claim = m;
            s.factory = true;
            crewRocket(h, m, site, 0);
            RefuelLeaf here = leaf(RefuelLeaf.factory(PARAMS), Map.of("stack", "rocket"), null, null, h, m, ctx);
            assertEquals(0, here.distance(h, m), 1e-9, "the boosters' distances score the fuel");
            List<MacroAction> rs = here.propose(h, m, ctx);
            seen.append(site).append(' ').append(rs).append("; ");
            if (rs.isEmpty()) continue;
            Simulator sm = new Simulator(h, m, PARAMS);
            assertTrue(run(sm, rs.get(0)), sm.lastRefusal());
            assertTrue(FuelTrack.fuelSteps(sm.state().players.get(m).stacks.rocket.fuel) > 0, "the FTs became Fuel");
            return;
        }
        throw new AssertionError("no refuel on our Factory: " + seen);
    }

    @Test
    void discardLeafSellsTheCardAndDiscardsOnlyWhenAllowed() {
        GoalContext ctx = context();
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        String card = g.decks.get("radiator").remove(0);
        p.hand.add(card);
        DiscardCardLeaf d = leaf(DiscardCardLeaf.factory(PARAMS), Map.of("card", card), "money for X", null, g, me, ctx);
        assertEquals(CUR.turns(1), d.distance(g, me), 1e-9);
        List<MacroAction> ps = d.propose(g, me, ctx);
        assertEquals(1, ps.size());
        assertTrue(ps.get(0).label().startsWith("sell ") && ps.get(0).label().endsWith(" (money for X)"), ps.get(0).label());
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
        assertTrue(d.satisfies(sim.state(), me, d.params()));
        assertEquals(0, d.distance(sim.state(), me), 1e-9);

        g.turn.op = "research"; // the Operation used: a sale is impossible
        assertTrue(d.propose(g, me, ctx).isEmpty(), "never a discard unasked");
        DiscardCardLeaf allowed = leaf(DiscardCardLeaf.factory(PARAMS), Map.of("card", card, "discard", "yes"), null, null, g, me, ctx);
        assertTrue(allowed.propose(g, me, ctx).get(0).label().startsWith("discard "));
        DiscardCardLeaf spare = leaf(DiscardCardLeaf.factory(PARAMS), Map.of("card", DiscardCardLeaf.SPARE), null, null, g, me, ctx);
        assertEquals(CUR.turns(1), spare.distance(g, me), 1e-9, "the radiator is spare: no goal values it");
    }

    @Test
    void cubesLeafFundraisesADelegateUntilTheBoostersHaveThem() {
        GoalContext ctx = context();
        GameState g = game();
        int me = g.current;
        assertTrue(Politics.active(g));
        int now = Politics.delegates(g, me);
        CubesLeaf c = leaf(CubesLeaf.factory(PARAMS), Map.of("n", String.valueOf(now + 1)), null, null, g, me, ctx);
        assertEquals(CUR.turns(1), c.distance(g, me), 1e-9);
        List<MacroAction> ps = c.propose(g, me, ctx);
        assertEquals(!Politics.electable(g, me).isEmpty(), !ps.isEmpty(), "proposals: " + ps);
        if (!ps.isEmpty()) {
            Simulator sim = new Simulator(g, me, PARAMS);
            assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
            assertEquals(0, c.distance(sim.state(), me), 1e-9);
        }
        CubesLeaf done = leaf(CubesLeaf.factory(PARAMS), Map.of("n", String.valueOf(now)), null, null, g, me, ctx);
        assertTrue(done.propose(g, me, ctx).isEmpty());
        assertEquals(0, done.distance(g, me), 1e-9);
    }

    @Test
    void writeOffLeafDecommissionsTheStack() {
        GoalContext ctx = context();
        GameState g = game();
        int me = g.current;
        Stack r = crewRocket(g, me, "342", 0);
        r.cards.add(CardInst.patent(g.decks.get("radiator").remove(0), "w", 990001));
        StateOps.syncRocketDry(g.players.get(me));
        WriteOffLeaf w = leaf(WriteOffLeaf.factory(PARAMS), Map.of("stack", "rocket", "cards", "only"), "no Site for the kit", null, g, me, ctx);
        assertEquals(0, w.distance(g, me), 1e-9, "the boosters score it");
        List<MacroAction> ps = w.propose(g, me, ctx);
        assertEquals(1, ps.size());
        assertEquals("write off the rocket (no Site for the kit)", ps.get(0).label());
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
        assertTrue(sim.state().players.get(me).stacks.rocket.cards.stream().allMatch(c -> c.crew != null), "only the Crew is left");
    }

    @Test
    void aBoostOfAV2GoalBecomesALeafProposalThatServesIt() {
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        GameState g = game();
        int me = g.current;
        String card = g.decks.get("radiator").remove(0);
        g.players.get(me).hand.add(card);
        Goal booster = new Goal() {
            @Override public String id() { return "booster"; }
            @Override public int layer() { return STRATEGIC; }
            @Override public Set<String> boostsTo() { return Set.of(DiscardCardLeaf.NAME); }
            @Override public boolean active(GameState gg, int pi) { return true; }
            @Override public double importance(GameState gg, int pi) { return 2; }
            @Override public double distance(GameState gg, int pi) { return 0; }
            @Override public List<Boost> boosts(GameState gg, int pi, GoalContext c) {
                return List.of(Boost.of(GoalId.of(this), DiscardCardLeaf.NAME, Map.of("card", card), Boost.Strength.HIGH, "for the booster"));
            }
        };
        planner.begin(List.of(booster));
        List<MacroAction> ps = planner.proposals(g, me, List.of(booster));
        assertEquals(1, ps.size(), "proposals: " + ps);
        assertEquals("discard[card=" + card + "]", ps.get(0).source().id());
        assertEquals(Set.of("discard[card=" + card + "]", "booster"), ps.get(0).servedIds());
        assertTrue(ps.get(0).source().isLeaf());
    }
}
