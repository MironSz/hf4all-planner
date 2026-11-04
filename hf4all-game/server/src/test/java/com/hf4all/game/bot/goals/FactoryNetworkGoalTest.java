package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The first factory: the price falls stage by stage, the kit research comes first, the wanted type beats another at the same price. */
class FactoryNetworkGoalTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    static { PARAMS.factoryNetwork.maxFuelTanks = 24; } // this fixture's Rocket reaches no Site on fewer

    static FactoryNetworkGoal goal() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal));
        return goal;
    }

    /** The Home Bernal anchored, the Crew at home, 30 Aquas, an empty Hand. */
    static GameState home() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        HomeFixtures.anchorHome(g, me);
        g.players.get(me).hand.clear();
        return g;
    }

    /** Put the cards of a working kit into the Hand: every robonaut, refinery and support card, then only the kit's cards. */
    static List<String> kitInHand(FactoryNetworkGoal goal, GameState g, int me) {
        Player p = g.players.get(me);
        for (String d : List.of("robonaut", "refinery", "generator", "reactor", "radiator")) p.hand.addAll(g.decks.get(d));
        FactoryKitGoal.Kit kit = goal.kit(g, me);
        assertTrue(kit.complete(), "some robonaut + refinery pair works");
        List<String> ids = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) ids.add(o.card().id);
        p.hand.clear();
        for (String id : ids) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
        return ids;
    }

    @Test
    void thePriceFallsStageByStage() {
        FactoryNetworkGoal goal = goal();
        GameState g = home();
        int me = g.current;
        Player p = g.players.get(me);
        assertTrue(goal.active(g, me));
        double none = goal.assess(g, me).price();
        assertEquals(1, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        kitInHand(goal, g, me);
        double inHand = goal.assess(g, me).price();
        assertEquals(2, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) items.add(Map.of("handIdx", i));
        p.aquas = 40;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, null, true).args());
        p.aquas = 30;
        g.turn = com.hf4all.game.model.Turn.fresh();
        FactoryNetworkGoal.Assessment boosted = goal.assess(g, me);
        assertEquals(3, boosted.stage(), boosted.detail());
        assertNotNull(boosted.site(), boosted.detail());

        // The Crew and the kit in the Rocket on the chosen Site: first unclaimed (prospect), then claimed (industrialize).
        String site = boosted.site().node();
        Stack home = p.stacks.get(StateOps.crewLocation(g, p).key());
        Stack r = Stack.at(site);
        for (int i = home.cards.size() - 1; i >= 0; i--) {
            CardInst c = home.cards.get(i);
            if (c.crew != null || !com.hf4all.game.engine.BernalStack.isBernalCard(c)) r.cards.add(0, home.cards.remove(i));
        }
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 4, "water");
        FactoryNetworkGoal.Assessment atSite = goal.assess(g, me);
        assertEquals(4, atSite.stage(), atSite.detail());
        StateOps.site(g, site).claim = me;
        FactoryNetworkGoal.Assessment claimed = goal.assess(g, me);
        assertEquals(5, claimed.stage(), claimed.detail());
        Site s = g.sites.get(site);
        s.factory = true;
        double built = goal.distance(g, me); // coarse: the next Factory's share of a first one

        assertTrue(none > inHand, none + " > " + inHand);
        assertTrue(inHand > boosted.price(), inHand + " > " + boosted.price() + " " + boosted.detail() + " score " + boosted.site().score());
        assertTrue(boosted.price() > atSite.price(), boosted.price() + " > " + atSite.price());
        assertTrue(atSite.price() > claimed.price(), atSite.price() + " > " + claimed.price());
        assertEquals(new com.hf4all.game.bot.Currency(PARAMS).vp(PARAMS.factoryNetwork.value) * PARAMS.factoryNetwork.nextFactoryShare, built, 1e-9);
    }

    /** A robonaut, a refinery and a generator that needs a reactor in the Hand; on the decks a reactor and a radiator too few to cool them. */
    private static GameState halfAKit() {
        GameState g = home();
        Player p = g.players.get(g.current);
        for (String id : List.of("CB066", "CF070", "CG108")) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
        for (String id : List.of("CX086", "CD095", "CD097")) { List<String> deck = g.decks.get(GameData.get().cards.deckOf(id)); deck.remove(id); deck.add(0, id); }
        return g;
    }

    @Test
    void aGeneratorThatLacksAReactorMissesTheReactorAndARadiatorTooFewIsNoUselessTop() {
        GameState g = halfAKit();
        int me = g.current;
        FactoryKitGoal.Kit kit = FactoryKitGoal.kit(g, me, null);
        assertEquals(List.of("reactor", "radiator", "radiator"), kit.missing());
        assertFalse(kit.cycle());
        FactoryKitGoal goal = new FactoryKitGoal(Map.of("type", "any"), PARAMS);
        double before = goal.distance(g, me);
        g.decks.get("reactor").remove("CX086");
        g.players.get(me).hand.add("CX086");
        assertEquals(List.of("radiator", "radiator"), FactoryKitGoal.kit(g, me, null).missing());
        assertTrue(goal.distance(g, me) < before, "the reactor researched: " + goal.distance(g, me) + " < " + before);
    }

    @Test
    void theHandsKitCardsAreNotSpareWithNoPairInSight() {
        FactoryNetworkGoal goal = goal();
        GameState g = halfAKit();
        int me = g.current;
        assertTrue(goal.kit(g, me).cards().isEmpty(), "no pair in sight");
        for (String id : List.of("CB066", "CF070", "CG108")) assertTrue(goal.cardValue(g, me, id) > 0, id);
        g.players.get(me).hand.add(0, g.decks.get("robonaut").remove(0));
        assertEquals(0, goal.cardValue(g, me, "CB066"), 1e-9, "a second robonaut is: the plan works from the first");
    }

    @Test
    void theKitResearchComesFirst() {
        FactoryNetworkGoal goal = goal();
        GameState g = home();
        int me = g.current;
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal));
        List<MacroAction> ps = Proposals.of(goal, g, me, planner.context());
        assertFalse(ps.isEmpty());
        assertTrue(ps.get(0).label().startsWith("research ") || ps.get(0).label().startsWith("cycle "), "proposals: " + ps);
    }

    @Test
    void theWantedTypeBeatsAnotherAtTheSamePrice() {
        FactoryNetworkGoal goal = goal();
        GameState g = home();
        int me = g.current;
        Player p = g.players.get(me);
        kitInHand(goal, g, me);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) items.add(Map.of("handIdx", i));
        p.aquas = 40;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, null, true).args());
        p.aquas = 30;
        FactoryKitGoal.Kit kit = goal.kit(g, me);
        List<FactoryNetworkGoal.SiteChoice> any = goal.sites(g, me, kit, null);
        assertFalse(any.isEmpty(), "a Site for the kit");
        FactoryNetworkGoal.SiteChoice a = any.get(0);
        String own = spec(a);
        String other = own.equals("C") ? "S" : "C";
        assertTrue(goal.siteMap(g, me, own).get(a.node()) > goal.siteMap(g, me, other).get(a.node()), "the wanted type is wanted more (site map)");
        double asWanted = goal.sites(g, me, kit, own).stream().filter(x -> x.node().equals(a.node())).findFirst().orElseThrow().score();
        double asOther = goal.sites(g, me, kit, other).stream().filter(x -> x.node().equals(a.node())).findFirst().orElseThrow().score();
        assertTrue(asWanted <= asOther + 1e-9, "the wanted type pays no more: " + asWanted + " <= " + asOther);
        // Two Sites of different types at the same price: the wanted one ranks first.
        for (FactoryNetworkGoal.SiteChoice b : any) {
            if (spec(b).equals(own) || Math.abs(b.score() - a.score()) > 1e-9 || Math.abs(b.tries() - a.tries()) > 1e-9) continue;
            assertEquals(b.node(), goal.sites(g, me, kit, spec(b)).get(0).node(), "at the same price the wanted type wins");
        }
    }

    private static String spec(FactoryNetworkGoal.SiteChoice s) { return GameData.get().map.node(s.node()).spec; }

    /**
     * The kit aboard the Rocket one leg into its flight keeps the Site of the remembered route and stage 3: no fresh search from the
     * intermediate Space, which found no Site and dropped the goal to every stage, so the planner never flew the kit (seed 7 P2 Y48-Y71).
     */
    @Test
    void theKitInFlightKeepsItsRememberedSite() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal));
        GameState g = home();
        int me = g.current;
        Player p = g.players.get(me);
        kitInHand(goal, g, me);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) items.add(Map.of("handIdx", i));
        p.aquas = 40;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, null, true).args());
        p.aquas = 30;
        g.turn = com.hf4all.game.model.Turn.fresh();
        FactoryNetworkGoal.Assessment boosted = goal.assess(g, me);
        assertEquals(3, boosted.stage(), boosted.detail());
        assertNotNull(boosted.site(), boosted.detail());
        com.hf4all.game.bot.RoutePlan out = boosted.site().out();
        com.hf4all.game.bot.RoutePlan.Leg first = out.movingLegs().get(0);
        // The Rocket one leg along the route: at the first leg's end with the rest remembered, or (a one-leg route) one Space in with the way on.
        com.hf4all.game.bot.RoutePlan rest = out.rest();
        String node = first.to();
        if (rest == null) {
            org.junit.jupiter.api.Assumptions.assumeTrue(first.steps().size() >= 2, "a route of more than one Space: " + out);
            node = first.steps().get(0);
            rest = com.hf4all.game.bot.TestRoutes.oneLeg(node, first.steps().subList(1, first.steps().size()), 0);
        }
        Stack home = p.stacks.get(StateOps.crewLocation(g, p).key());
        Stack r = Stack.at(node);
        for (int i = home.cards.size() - 1; i >= 0; i--) {
            CardInst c = home.cards.get(i);
            if (c.crew != null || !com.hf4all.game.engine.BernalStack.isBernalCard(c)) r.cards.add(0, home.cards.remove(i));
        }
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 4, "water");
        planner.context().remember("rocket", node, FuelTrack.fuelSteps(r.fuel), g.cyclePos, rest);
        planner.context().memo().clear();
        FactoryNetworkGoal.Assessment flying = goal.assess(g, me);
        assertEquals(3, flying.stage(), flying.detail());
        assertNotNull(flying.site(), flying.detail());
        assertEquals(rest.end, flying.site().node(), flying.detail());
        org.junit.jupiter.api.Assertions.assertSame(rest, flying.site().out(), "the remembered rest of the route, not a fresh search");
        assertEquals(List.of("atSite", "claimed", "built"), goal.stagesLeft(g, me), flying.detail());
        // Without the memory the goal is on its own again (whatever a fresh search finds, the stages are not the remembered route's).
        planner.context().forget("rocket", node, FuelTrack.fuelSteps(r.fuel));
        planner.context().memo().clear();
        FactoryNetworkGoal.Assessment fresh = goal.assess(g, me);
        assertTrue(fresh.site() == null || fresh.site().out() != rest, fresh.detail());
    }
}
