package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The capability goals of layer 2 (BOT-KONCEPCJA-3, section 3): distance, satisfies and boosts on built positions. */
class CapabilityTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final Currency CUR = new Currency(PARAMS);

    private static GoalPlanner planner() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        return planner;
    }

    /** The goal bound to a context and given one boost (with {@code payload}). */
    private static <T extends Goal> T bound(T goal, Object payload, GameState g, int me, GoalContext ctx) {
        goal.begin(ctx);
        goal.receive(g, me, List.of(Boost.of(GoalId.of("booster"), goal.name(), goal.params(), Boost.Strength.HIGH, "asked").with(payload)));
        return goal;
    }

    private static Boost only(List<Boost> bs, String to) {
        List<Boost> m = bs.stream().filter(b -> b.to().equals(to)).toList();
        assertEquals(1, m.size(), "boosts: " + bs);
        return m.get(0);
    }

    @Test
    void aBernalKitPricesNoBoostItsSupportsAreTheChains() {
        GoalPlanner planner = planner();
        planner.begin(List.of(new HomeBernalGoal(PARAMS)));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        String bernal = null;
        for (String id : g.decks.get("bernal")) {
            p.hand.clear();
            p.hand.add(id);
            if (!new SupportChainGoal(Map.of("card", id), PARAMS).satisfies(g, me, Map.of("card", id))) { bernal = id; break; }
        }
        assertNotNull(bernal, "a Bernal that needs a support");
        BernalKitGoal kit = bound(new BernalKitGoal(Map.of("card", bernal), PARAMS), null, g, me, planner.context());
        assertFalse(kit.satisfies(g, me, kit.params()));
        assertEquals(0, kit.distance(g, me), 1e-9, "the support is the chain's, the boost the transport's: the last card removes no unpaid cost");
    }

    @Test
    void anchoringTheBernalDoesNotMoveTheFactoryKitsDistance() {
        GoalPlanner planner = planner();
        planner.begin(List.of(new HomeBernalGoal(PARAMS)));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        BernalKit.Bundle b = HomeFixtures.bundleInHand(g, me);
        Player p = g.players.get(me);
        String fig = com.hf4all.game.engine.BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        com.hf4all.game.api.Rpc.call(g, "ops.boost", com.hf4all.game.bot.Cmd.of("ops.boost", items, fig).args());
        p.stacks.get(fig).node = "91";
        g.turn = com.hf4all.game.model.Turn.fresh();
        FactoryKitGoal kit = bound(new FactoryKitGoal(Map.of("type", "any"), PARAMS), null, g, me, planner.context());
        double inFlight = kit.distance(g, me);
        com.hf4all.game.api.Rpc.call(g, "ops.anchor", com.hf4all.game.bot.Cmd.of("ops.anchor", fig, Map.of(), false, false).args());
        assertTrue(com.hf4all.game.engine.BernalStack.hasHome(p));
        assertEquals(inFlight, kit.distance(g, me), 1e-9, "the supports aboard count as Hand cards, the boost as one to the Home Bernal");
    }

    @Test
    void aFactoryKitsLastCardDoesNotAddTheBoostToTheDistance() {
        FactoryNetworkGoal network = FactoryNetworkGoalTest.goal();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        List<String> kit = FactoryNetworkGoalTest.kitInHand(network, g, me);
        GoalContext ctx = planner().context();
        FactoryKitGoal goal = bound(new FactoryKitGoal(Map.of("type", "any"), PARAMS), null, g, me, ctx);
        double complete = goal.distance(g, me);
        int seen = 0;
        for (String last : kit) { // with any one card of the kit still on top of its deck, the rest in the Hand
            GameState c = com.hf4all.game.bot.Sim.copy(g);
            c.players.get(me).hand.remove(last);
            c.decks.get(GameData.get().cards.deckOf(last)).add(0, last);
            FactoryKitGoal.Kit without = FactoryKitGoal.kit(c, me, ctx);
            if (without.complete() || without.cards().isEmpty()) continue; // the kit does without this card, or its top completes no pair
            seen++;
            assertTrue(goal.distance(c, me) >= complete, "without " + last + ": " + goal.distance(c, me) + " against " + complete + " with the kit complete");
        }
        assertTrue(seen > 0, "a kit one visible top short");
    }

    @Test
    void aSupportChainMissingAReactorAsksForTheTopThatHelpsHighAndCyclesOtherwiseLow() {
        GoalContext ctx = planner().context();
        GameState base = HomeBernalGoalTest.game();
        int me = base.current;
        String bernal = base.decks.get("bernal").get(0);
        // A generator that needs a reactor: the Bernal's chain misses the reactor.
        for (String gen : new ArrayList<>(base.decks.get("generator"))) {
            GameState g = com.hf4all.game.bot.Sim.copy(base);
            Player p = g.players.get(me);
            p.hand.clear();
            p.hand.addAll(List.of(bernal, gen));
            SupportChainGoal chain = bound(new SupportChainGoal(Map.of("card", bernal), PARAMS), null, g, me, ctx);
            if (!"missing a reactor".equals(chain.status(g, me))) continue;
            assertFalse(chain.satisfies(g, me, chain.params()));
            assertTrue(chain.distance(g, me) >= CUR.card(1, PARAMS.research.assumedCost));
            String helping = null, useless = null;
            for (String r : g.decks.get("reactor")) {
                List<CardInst> with = new ArrayList<>(SupportChainGoal.ownedSupports(g, me, bernal));
                with.add(CardInst.patent(r, "w", 1));
                boolean helps = !"reactor".equals(SupportChainGoal.missing(CardInst.patent(bernal, "w", 2), with, GameData.get().map.zoneOf(StateOps.bankNode(p))));
                if (helps && helping == null) helping = r;
                if (!helps && useless == null) useless = r;
            }
            assertNotNull(helping, "a reactor that supports the generator");
            g.decks.get("reactor").remove(helping);
            g.decks.get("reactor").add(0, helping);
            Boost high = only(chain.boosts(g, me, ctx), AcquireCardLeaf.NAME);
            assertEquals(Boost.Strength.HIGH, high.strength());
            assertEquals(Map.of("deck", "reactor", "card", helping), high.params());
            assertNotNull(useless, "a reactor that does not support the generator");
            g.decks.get("reactor").remove(useless);
            g.decks.get("reactor").add(0, useless);
            Boost low = only(chain.boosts(g, me, ctx), AcquireCardLeaf.NAME);
            assertEquals(Boost.Strength.LOW, low.strength());
            assertEquals(Map.of("deck", "reactor", "cycle", "yes"), low.params(), "the deck past its useless top (!x)");

            p.hand.add(helping);
            assertTrue(chain.satisfies(g, me, chain.params()) || !"missing a reactor".equals(chain.status(g, me)), "what owned cards satisfy is ignored");
            return;
        }
        throw new AssertionError("no generator that needs a reactor");
    }

    /**
     * Change 145: Budget Cuts discards one card of our choice (K2f), so a GW deck cycle is not barred by the Hand before the roll: the
     * cycled card is the one to go (seed 131 P0 Y58-Y66: three spare patents kept "cycle the GW deck" off the plan for 8 years).
     */
    @Test
    void aCycleIsNotBarredByTheHandBeforeBudgetCuts() {
        GoalContext ctx = planner().context();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        int pos = -1;
        for (int c = 0; c < 12 && pos < 0; c++) { g.cyclePos = c; if (AcquireCardLeaf.turnsBeforeBudgetCuts(g) == 0) pos = c; }
        assertTrue(pos >= 0, "a year right before a yellow Event Roll");
        p.hand.removeIf(id -> !"bernal".equals(GameData.get().cards.deckOf(id)) && com.hf4all.game.engine.Contracts.patentHand(p) > 0);
        while (com.hf4all.game.engine.Contracts.patentHand(p) < 3) p.hand.add(g.decks.get("reactor").remove(g.decks.get("reactor").size() - 1));
        assertTrue(AcquireCardLeaf.saleResearches(g, me, PARAMS).stream().noneMatch(r -> r.deck().equals("gw")), "a research to sell is barred");
        AcquireCardLeaf cycle = bound(new AcquireCardLeaf(Map.of("deck", "gw", "cycle", "yes"), PARAMS), null, g, me, ctx);
        assertEquals(1, cycle.propose(g, me, ctx).size(), "the GW cycle is proposed");
        AcquireCardLeaf other = bound(new AcquireCardLeaf(Map.of("deck", "thruster", "cycle", "yes"), PARAMS), null, g, me, ctx);
        assertTrue(other.propose(g, me, ctx).isEmpty(), "another deck's cycle still waits for the roll (seed 131 fix133)");
        AcquireCardLeaf plain = bound(new AcquireCardLeaf(Map.of("deck", "thruster"), PARAMS), null, g, me, ctx);
        assertTrue(plain.propose(g, me, ctx).isEmpty(), "a card to keep still waits for the roll");
    }

    /**
     * OT-13 (opening.cutsResearch): before our first Factory a research right before Budget Cuts is not barred - the cut takes one card of our
     * choice, so with cards in the Hand the research leaves one more after it (h3-s96047 P1 Y27, Y29: "missing [refinery]", a Fundraise each).
     */
    @Test
    void beforeTheFirstFactoryAResearchIsNotBarredByTheHandBeforeBudgetCuts() {
        GoalContext ctx = planner().context();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        int pos = -1;
        for (int c = 0; c < 12 && pos < 0; c++) { g.cyclePos = c; if (AcquireCardLeaf.turnsBeforeBudgetCuts(g) == 0) pos = c; }
        assertTrue(pos >= 0, "a year right before a yellow Event Roll");
        p.hand.removeIf(id -> !"bernal".equals(GameData.get().cards.deckOf(id)) && com.hf4all.game.engine.Contracts.patentHand(p) > 0);
        while (com.hf4all.game.engine.Contracts.patentHand(p) < 2) p.hand.add(g.decks.get("reactor").remove(g.decks.get("reactor").size() - 1));
        BotParams on = BotParams.defaults();
        on.opening.cutsResearch = true;
        AcquireCardLeaf off = bound(new AcquireCardLeaf(Map.of("deck", "refinery"), PARAMS), null, g, me, ctx);
        assertTrue(off.propose(g, me, ctx).isEmpty(), "off: the research waits for the roll");
        AcquireCardLeaf free = bound(new AcquireCardLeaf(Map.of("deck", "refinery"), on), null, g, me, ctx);
        assertEquals(1, free.propose(g, me, ctx).size(), "on, no Factory of ours: the research is proposed");
        // the research to sell too (rounds w1 + j2: 27 of the Home Bernal's 36 stage-3 Fundraises in the yellow season, 2-3 cards in the Hand)
        assertTrue(AcquireCardLeaf.saleResearches(g, me, PARAMS).isEmpty(), "off: no research to sell before the roll");
        assertFalse(AcquireCardLeaf.saleResearches(g, me, on).isEmpty(), "on, no Factory of ours: a research to sell");
        String site = "1148"; // Titan: Kraken Mare
        StateOps.site(g, site).claim = me;
        StateOps.site(g, site).factory = true;
        assertTrue(free.propose(g, me, ctx).isEmpty(), "on, with a Factory: the limit as before");
        assertTrue(AcquireCardLeaf.saleResearches(g, me, on).isEmpty(), "on, with a Factory: no research to sell before the roll");
    }

    @Test
    void aGoodRocketInstanceIsSatisfiedByTheCrewsEngine() {
        GoalContext ctx = planner().context();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        GoodRocketGoal weak = bound(new GoodRocketGoal(Map.of("net", "1"), PARAMS), null, g, me, ctx);
        assertEquals("good-rocket[net=1]", weak.id());
        assertTrue(weak.satisfies(g, me, weak.params()), "the Crew's engine has net 1 or more");
        assertEquals(0, weak.distance(g, me), 1e-9);
        assertEquals(0, weak.importance(g, me), 1e-9, "only boosts raise an instance");
        GoodRocketGoal strong = bound(new GoodRocketGoal(Map.of("net", "99"), PARAMS), null, g, me, ctx);
        assertFalse(strong.satisfies(g, me, strong.params()));
        assertTrue(strong.distance(g, me) > 0);
    }

    /** The Crew in a Rocket at {@code node} with fuel. */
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
    void aTransportAsksForTheBoostThenTheFlightOnTheStoredRoute() {
        GoalContext ctx = planner().context();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        String card = g.decks.get("radiator").remove(0);
        p.hand.add(card);
        TransportGoal boost = bound(new TransportGoal(TransportGoal.args("support", "rocket", "116", null), PARAMS),
                TransportGoal.Plan.boost(List.of(card), "leo", null, 0, null), g, me, ctx);
        Boost b = only(boost.boosts(g, me, ctx), BoostLeaf.NAME);
        assertEquals(Boost.Strength.MID, b.strength());
        assertTrue(boost.distance(g, me) > CUR.turns(1), "the boost and the flight");

        p.hand.remove(card);
        crewRocket(g, me, "116", 12);
        RoutePlan back = RocketKit.returnHome(g, me, ctx, RocketKit.shipOf(g, me, "rocket", ctx));
        assertNotNull(back);
        FlightLeaf.Plan stored = FlightLeaf.Plan.of(back);
        TransportGoal home = bound(new TransportGoal(TransportGoal.args("crew", "rocket", FlightLeaf.BANK, null), PARAMS), TransportGoal.Plan.flight(stored), g, me, ctx);
        Boost f = only(home.boosts(g, me, ctx), FlightLeaf.NAME);
        assertEquals(Boost.Strength.HIGH, f.strength());
        assertTrue(f.payload() == stored, "the flight on the stored route");
        assertEquals(CUR.turns(RoutePrice.of(g, me, ctx, RocketKit.shipOf(g, me, "rocket", ctx), PARAMS).turns(back)), home.distance(g, me), 1e-9);
        assertFalse(home.satisfies(g, me, home.params()));
        p.stacks.rocket.glitch = true;
        assertEquals(Boost.Strength.MID, only(home.boosts(g, me, ctx), GlitchRepairGoal.ID).strength(), "the stack's Glitch repair");
    }

    @Test
    void crewHomeAsksNoWriteOffTheStuckShipGoalDoes() {
        GoalPlanner planner = planner();
        CrewHomeGoal goal = new CrewHomeGoal(PARAMS);
        planner.begin(List.of(goal));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        crewRocket(g, me, "342", 0); // Mars without fuel: no way home
        g.anarchy = true;
        planner.setStuck(Set.of(CrewHomeGoal.ID), Set.of());
        List<Boost> asks = goal.boosts(g, me, planner.context());
        assertTrue(asks.stream().noneMatch(b -> b.to().equals(WriteOffLeaf.NAME)), "crew-home asks no write-off, stuck or not (fragment 9): " + asks);
        StuckShipGoal stuck = new StuckShipGoal("rocket", PARAMS);
        planner.begin(List.of(stuck));
        stuck.begin(planner.context());
        assertNotNull(Fragment9Test.strandFar(g, me, planner.context()), "off Mars (the Crew's ISRU refuels there): a dry Space");
        assertFalse(goal.active(g, me), "the stuck Rocket is the stuck-ship goal's");
        stuck.realTurn(g, me);
        stuck.realTurn(g, me);
        List<Boost> rescue = stuck.boosts(g, me, planner.context());
        assertTrue(rescue.stream().anyMatch(b -> b.to().equals(WriteOffLeaf.NAME) && "rocket".equals(b.params().get("stack"))), "stuck-ship: " + rescue);
    }

    @Test
    void aRobonautWithTheReadingIsAskedForAndSatisfiesWorseAsks() {
        GoalContext ctx = planner().context();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        g.players.get(me).hand.clear();
        RobonautGoal r = bound(new RobonautGoal(Map.of("isru", "4"), PARAMS), null, g, me, ctx);
        assertEquals(CUR.card(1, PARAMS.research.assumedCost), r.distance(g, me), 1e-9);
        Boost a = only(r.boosts(g, me, ctx), AcquireCardLeaf.NAME);
        assertEquals(Map.of("deck", "robonaut", "feature", "isru<=4"), a.params());
        // A robonaut of ours that works with the supports we hold satisfies [isru<=its reading] and every worse one.
        for (String id : g.decks.get("robonaut")) {
            g.players.get(me).hand.clear();
            for (String d : List.of("generator", "reactor", "radiator")) g.players.get(me).hand.addAll(g.decks.get(d));
            g.players.get(me).hand.add(id);
            int reading = com.hf4all.game.engine.Cards.sideStats(id, "w").isru == null ? 99 : com.hf4all.game.engine.Cards.sideStats(id, "w").isru.r;
            if (!r.satisfies(g, me, Map.of("isru", String.valueOf(reading)))) continue;
            assertTrue(r.satisfies(g, me, Map.of("isru", String.valueOf(reading + 1))), "a worse reading is satisfied too");
            assertTrue(AcquireCardLeaf.matches(id, "isru<=" + reading));
            assertFalse(AcquireCardLeaf.matches(id, "isru<=" + (reading - 1)));
            return;
        }
        throw new AssertionError("no robonaut that works with the supports");
    }

    @Test
    void aBernalKitIsSatisfiedByAFlyableBundleAndIsotopesAskForAGwThruster() {
        GoalPlanner planner = planner();
        HomeBernalGoal hb = new HomeBernalGoal(PARAMS);
        planner.begin(List.of(hb));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        BernalKit.Bundle b = HomeFixtures.bundleInHand(g, me);
        String bernal = g.players.get(me).hand.get(BernalKit.handIndex(g.players.get(me), "bernal"));
        BernalKitGoal kit = bound(new BernalKitGoal(Map.of("card", bernal), PARAMS), null, g, me, planner.context());
        assertTrue(kit.satisfies(g, me, kit.params()), "a bundle that flies: " + b.names());
        assertEquals(0, kit.distance(g, me), 1e-9);
        assertTrue(kit.boosts(g, me, planner.context()).isEmpty());

        IsotopesGoal iso = bound(new IsotopesGoal(Map.of("n", "2"), PARAMS), null, g, me, planner.context());
        assertEquals(CUR.aquas(2), iso.distance(g, me), 1e-9);
        Boost gw = only(iso.boosts(g, me, planner.context()), AcquireCardLeaf.NAME);
        assertEquals(Map.of("deck", "gw"), gw.params(), "no iso-standard yet: a GW thruster");
        g.players.get(me).isoStd = "H";
        assertEquals(Map.of("deck", "refinery", "feature", "spec=H"), only(iso.boosts(g, me, planner.context()), AcquireCardLeaf.NAME).params());
    }
}
