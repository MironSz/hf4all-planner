package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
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
        double noneDistance = goal.distance(g, me);
        assertEquals(1, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        kitInHand(goal, g, me);
        double inHand = goal.assess(g, me).price();
        double inHandDistance = goal.distance(g, me);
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
        double boostedDistance = goal.distance(g, me);

        // The Crew and the kit in the Rocket on the chosen Site: first unclaimed (prospect), then claimed (industrialize). A laser kit may
        // have chosen a hub Space (2026-11-04): then its biggest Site in reach.
        String site = boosted.site().node();
        if (!GameData.get().map.isSite(site)) site = FactoryNetworkGoal.biggest(ProspectOdds.planned(g, me, goal.kit(g, me), List.of()).read(site, t -> true).targets());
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
        r.cards.removeIf(c -> "robonaut".equals(com.hf4all.game.data.GameData.get().cards.deckOf(c.id))); // I7: the Factory took the robonaut, no kit is left for the next Site
        double built = goal.distance(g, me); // coarse: the next Factory's share of a first one

        // Stage 1 prices the trip by an estimate (FLIGHT_TURNS, maxFuelTanks), stage 2 by the Site the kit will fly to - a farther one may cost more
        // than the estimate; the coarse distance the planner scores falls with every stage.
        assertTrue(noneDistance > inHandDistance, noneDistance + " > " + inHandDistance);
        // The fine price may rise with the boost when the Site the boosted kit flies to is farther than the one the Hand's kit was priced on (Luna
        // is never a trip's target); the coarse distance the planner scores falls with the stage.
        assertTrue(inHandDistance >= boostedDistance, inHandDistance + " >= " + boostedDistance + " " + boosted.detail()); // equal when the boost was paid for (the money stage counts as done)
        assertTrue(boosted.price() > atSite.price(), boosted.price() + " > " + atSite.price());
        assertTrue(atSite.price() > claimed.price(), atSite.price() + " > " + claimed.price());
        // The next Factory: every stage, plus (change 114) its price capped at vp(value), times the next Factory's share - at most 10, what the
        // Factory's manual score gives back (manualScore), so building it is never a loss.
        double value = new com.hf4all.game.bot.Currency(PARAMS).vp(PARAMS.factoryNetwork.value) * PARAMS.factoryNetwork.nextFactoryShare;
        assertTrue(built >= value - 1e-9 && built <= value * (1 + PARAMS.factoryNetwork.priceShare) + 1e-9 && built <= 10, value + " .. " + built);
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
        String sn = GameData.get().map.isSite(a.node()) ? a.node() : FactoryNetworkGoal.biggest(ProspectOdds.planned(g, me, kit, List.of()).read(a.node(), t -> true).targets()); // a laser hub: its biggest Site
        assertTrue(goal.siteMap(g, me, own).get(sn) > goal.siteMap(g, me, other).get(sn), "the wanted type is wanted more (site map)");
        double asWanted = goal.sites(g, me, kit, own).stream().filter(x -> x.node().equals(a.node())).findFirst().orElseThrow().score();
        double asOther = goal.sites(g, me, kit, other).stream().filter(x -> x.node().equals(a.node())).findFirst().orElseThrow().score();
        assertTrue(asWanted <= asOther + 1e-9, "the wanted type pays no more: " + asWanted + " <= " + asOther);
        // Two Sites of different types at the same price: the wanted one ranks first.
        for (FactoryNetworkGoal.SiteChoice b : any) {
            if (spec(b).equals(own) || Math.abs(b.score() - a.score()) > 1e-9 || Math.abs(b.prospect() - a.prospect()) > 1e-9) continue;
            assertEquals(b.node(), goal.sites(g, me, kit, spec(b)).get(0).node(), "at the same price the wanted type wins");
        }
    }

    /** The spectral type of the choice: a Site's own, a laser hub's that of its biggest Site in reach. */
    private static String spec(FactoryNetworkGoal.SiteChoice s) {
        GameMap.Node n = GameData.get().map.node(s.node());
        if (n.isSite()) return n.spec;
        List<String> targets = GameData.get().map.adjacentSites(s.node());
        String best = null;
        for (String id : targets) if (GameData.get().map.node(id).isSite() && (best == null || GameData.get().map.node(id).size > GameData.get().map.node(best).size)) best = id;
        return best == null ? null : GameData.get().map.node(best).spec;
    }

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
    /**
     * Change 179 (economy-01): in the last {@code minYearsLeft} years the next Factory is pursued while its price in Turns fits in the years left
     * (loop games g19-g26: at Y71 nearly every seat held a ready kit and the goal went away at Y72), never with fewer than {@code minYearsFit}.
     */
    @Test
    void aReadyKitIsStillFlownInTheLastYearsWhenItsPriceFits() {
        GameState g = home();
        int me = g.current;
        int end = g.config.cycles * 12;
        FactoryNetworkGoal probe = goal();
        kitInHand(probe, g, me);
        // Change 241 (economy-02): a complete kit still in the Hand at Y76 (8 years left) - its stage-2 reading names no Site, but the Site the
        // boost was priced for is near: rounds 14-17 dropped every such kit at Y76 (the flight read as FLIGHT_TURNS, the prospect as EST_TRIES).
        g.year = end - 8;
        FactoryNetworkGoal inHand = goal();
        FactoryNetworkGoal.Assessment h = inHand.assess(g, me);
        assertEquals(2, h.stage(), h.detail());
        assertTrue(inHand.active(g, me), "a ready kit in the Hand is flown with 8 years left: " + h.detail());

        Player p = g.players.get(me);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) items.add(Map.of("handIdx", i));
        p.aquas = 40;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, null, true).args());
        g.turn = com.hf4all.game.model.Turn.fresh();
        g.year = end - PARAMS.factoryNetwork.minYearsLeft - 1;
        FactoryNetworkGoal early = goal();
        assertTrue(early.active(g, me), "before the last years: active as before");
        g.year = end - PARAMS.factoryNetwork.minYearsLeft + 2;
        FactoryNetworkGoal late = goal();
        FactoryNetworkGoal.Assessment a = late.assess(g, me);
        double turns = FactoryNetworkGoal.turnsAhead(a);
        assertTrue(turns <= end - g.year + 1, "the boosted kit's trip fits: " + turns + " Turns, " + a.detail());
        assertTrue(late.active(g, me), "the boosted kit is still flown with " + (end - g.year) + " years left");
        g.year = end - PARAMS.factoryNetwork.minYearsFit + 1;
        assertFalse(goal().active(g, me), "never with fewer than minYearsFit years left");
    }

    /**
     * Change 242 (economy-02): the kit aboard at its Site (here a laser hub) has only the prospect and the industrialization ahead - the network stays active in the
     * last years (no minYearsFit floor, no flight counted). Replay g46-s62110 Y72 (economy-02): the kit reached Himalia at Y80, the network went
     * away at Y81 (the stage-4 reading counted FLIGHT_TURNS) and the last three Turns were Fundraises.
     */
    @Test
    void theKitAtItsSiteIsProspectedInTheLastYears() {
        GameState g = home();
        int me = g.current;
        int end = g.config.cycles * 12;
        Player p = g.players.get(me);
        FactoryNetworkGoal goal = goal();
        kitInHand(goal, g, me);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) items.add(Map.of("handIdx", i));
        p.aquas = 40;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, null, true).args());
        g.turn = com.hf4all.game.model.Turn.fresh();
        FactoryNetworkGoal.Assessment boosted = goal().assess(g, me);
        assertNotNull(boosted.site(), boosted.detail()); // a laser hub here (Lagrange #434): its prospect reads as stage 4 too
        String node = boosted.site().node();
        Stack home = p.stacks.get(StateOps.crewLocation(g, p).key());
        Stack r = Stack.at(node);
        for (int i = home.cards.size() - 1; i >= 0; i--) {
            CardInst c = home.cards.get(i);
            if (c.crew != null || !com.hf4all.game.engine.BernalStack.isBernalCard(c)) r.cards.add(0, home.cards.remove(i));
        }
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        g.year = end - 3;
        FactoryNetworkGoal atSite = goal();
        FactoryNetworkGoal.Assessment a = atSite.assess(g, me);
        assertEquals(4, a.stage(), a.detail());
        assertTrue(atSite.active(g, me), "the kit at its Site with 3 years left: the prospect and the Factory fit (" + a.detail() + ")");
        g.year = end - 2;
        assertTrue(goal().active(g, me), "2 years left: a prospect and the industrialization still fit");
        g.year = end;
        assertFalse(goal().active(g, me), "the last Turn: no time for both");
    }

    @Test
    void theNextFactorysDropFadesOverTheLastFourCycles() {
        // The user's rule of 2026-11-06: share^factories until the 4th cycle starts, then the drop shrinks by 1/48 a year, to none at the end.
        GameState g = home();
        int me = g.current;
        FactoryNetworkGoal goal = goal();
        int built = 0;
        for (com.hf4all.game.data.GameMap.Node n : GameData.get().map.sites()) {
            Site s = StateOps.site(g, n.id);
            if (built < 2 && s.claim == null) { s.claim = me; s.factory = true; built++; }
        }
        assertEquals(2, FactoryNetworkGoal.factories(g, me));
        double s2 = Math.pow(PARAMS.factoryNetwork.nextFactoryShare, 2);
        int end = g.config.cycles * 12;
        g.year = end - FactoryNetworkGoal.SHARE_FADE_YEARS - 5;
        assertEquals(s2, goal.nextShare(g, me), 1e-9, "before the 4th cycle");
        g.year = end - FactoryNetworkGoal.SHARE_FADE_YEARS;
        assertEquals(s2, goal.nextShare(g, me), 1e-9, "at its start");
        g.year = end - FactoryNetworkGoal.SHARE_FADE_YEARS + 12;
        assertEquals(s2 + (1 - s2) * 12 / 48.0, goal.nextShare(g, me), 1e-9, "a cycle in");
        g.year = end;
        assertEquals(1, goal.nextShare(g, me), 1e-9, "at the end every Factory is worth 1");
    }

    /** Change 125: the kit in the Hand flies only with the Rocket at the Bank: the Rocket away prices its way home into the kit's stages. */
    @Test
    void aRocketAwayPricesItsWayHomeIntoTheKit() {
        FactoryNetworkGoal goal = goal();
        GameState g = home();
        int me = g.current;
        kitInHand(goal, g, me);
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        StateOps.syncFuelDry(p, loc.key());
        p.stacks.rocket = Stack.at(StateOps.bankNode(p));
        p.stacks.rocket.cards.add(crew);
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(p.stacks.rocket.fuel, 20, "water");
        assertEquals(0, goal.rocketHome(g, me), 1e-9, "at the Bank");
        double atBank = goal.assess(g, me).price();
        p.stacks.rocket.node = "33"; // LEO: no Bank once the Home Bernal is anchored
        FactoryNetworkGoal away = goal();
        double home = away.rocketHome(g, me);
        assertTrue(home > 0, "the way home from LEO is priced: " + home);
        assertTrue(away.assess(g, me).price() >= atBank + home - 1e-9, away.assess(g, me) + " vs " + atBank + " + " + home);
    }
}
