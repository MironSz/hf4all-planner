package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.PlanPruning;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The kit's cards lying in LEO with the Bank elsewhere: the recall and the fetch priced in Aquas and Turns with the whole trip, the cheaper one taken. */
class LeoCardsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private record Setup(FactoryNetworkGoal goal, GoalPlanner planner, GameState g, int me, int lying, BotParams params) {}

    private static BotParams params() {
        BotParams p = BotParams.defaults();
        p.factoryNetwork.maxFuelTanks = 24; // this fixture's Rocket reaches no Site on fewer
        return p;
    }

    /** A Home Bernal and a working kit with a thruster at the Bank, the kit's robonaut lying in LEO. */
    private static Setup setup(BotParams params) {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), goal, new GoodRocketGoal(params)));
        goal.begin(planner.context());
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        List<String> ids = FactoryNetworkGoalTest.kitInHand(goal, g, me);
        p.hand.clear();
        Stack home = p.stacks.get(BernalStack.homeKey(p));
        int lying = -1, uid = 990000;
        for (String id : ids) {
            CardInst c = CardInst.patent(id, "w", uid++);
            if ("robonaut".equals(GameData.get().cards.deckOf(id))) {
                p.stacks.leo.cards.add(c);
                lying = c.uid;
            } else home.cards.add(c);
        }
        home.cards.addAll(thrusterKit(g, me));
        p.aquas = 90;
        return new Setup(goal, planner, g, me, lying, params);
    }

    /** A thruster that flies with these supports and no Crew, with the supports it needs, as cards from 991000. */
    private static List<CardInst> thrusterKit(GameState g, int me) {
        for (String t : g.decks.get("thruster")) {
            CardInst thruster = CardInst.patent(t, "w", 991000);
            if (!RocketKit.enginesOf(g, me, List.of(thruster), false).isEmpty()) return List.of(thruster);
            for (String d : GoodRocketGoal.SUPPORTS) for (String sup : g.decks.get(d)) {
                CardInst support = CardInst.patent(sup, "w", 991001);
                if (RocketKit.enginesOf(g, me, List.of(thruster, support), false).stream().anyMatch(e -> e.engine().uid() == 991000)) return List.of(thruster, support);
            }
        }
        throw new AssertionError("no thruster flies without a Crew");
    }

    private static List<Boost> asks(Setup s, String name) {
        return s.goal().boosts(s.g(), s.me(), s.planner().context()).stream().filter(b -> name.equals(b.to())).toList();
    }

    /** The asks of the kit goal: the free actions that take the cards are priced there. */
    private static List<Boost> kitAsks(Setup s, String name) {
        FactoryKitGoal kit = new FactoryKitGoal(java.util.Map.of("type", "any"), s.params());
        kit.begin(s.planner().context());
        return kit.boosts(s.g(), s.me(), s.planner().context()).stream().filter(b -> name.equals(b.to())).toList();
    }

    @Test
    void onlyACardAwayFromTheBankLiesThere() {
        Setup s = setup(params());
        FactoryKitGoal.Kit kit = s.goal().kit(s.g(), s.me());
        assertTrue(kit.onMap(), "the kit is whole on the map");
        assertEquals(List.of(s.lying()), FactoryNetworkGoal.leoCards(s.g(), s.me(), kit));

        FactoryNetworkGoal goal = new FactoryNetworkGoal(params());
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        GoalPlanner planner = new GoalPlanner(s.params(), new InProcessRoutePlanner(s.params()), null, null);
        goal.begin(planner.context());
        List<String> ids = FactoryNetworkGoalTest.kitInHand(goal, g, me);
        p.hand.clear();
        int uid = 992000;
        for (String id : ids) p.stacks.leo.cards.add(CardInst.patent(id, "w", uid++));
        assertEquals(List.of(), FactoryNetworkGoal.leoCards(g, me, goal.kit(g, me)), "with the Bank in LEO the ship loads them there");
    }

    @Test
    void dearAquasFetchAndDearFlightsRecall() {
        BotParams dearAquas = params();
        dearAquas.weights.aqua = 1;
        Setup fetch = setup(dearAquas);
        FactoryNetworkGoal.Assessment f = fetch.goal().assess(fetch.g(), fetch.me());
        assertNotNull(f.site(), f.detail());
        assertNotNull(f.site().leo(), f.detail());
        assertFalse(f.site().leo().recall(), "the boost dearer than the leg: " + f.detail());
        assertEquals(3, f.stage(), f.detail());
        assertNotNull(f.site().leo().toLeo(), "the Rocket's route to LEO");
        assertEquals(GameData.get().map.leo, f.site().leo().toLeo().end);

        BotParams dearFlights = params();
        dearFlights.routePrice.flightTurn = 20;
        Setup recall = setup(dearFlights);
        FactoryNetworkGoal.Assessment r = recall.goal().assess(recall.g(), recall.me());
        assertNotNull(r.site(), r.detail());
        assertNotNull(r.site().leo(), r.detail());
        assertTrue(r.site().leo().recall(), "the leg dearer than the boost: " + r.detail());
        assertEquals(2, r.stage(), r.detail());
    }

    @Test
    void theRecallTakesTheCardToTheHandForTheBoost() {
        BotParams dearFlights = params();
        dearFlights.routePrice.flightTurn = 20;
        Setup s = setup(dearFlights);
        List<Boost> recall = kitAsks(s, WriteOffLeaf.NAME);
        assertEquals(1, recall.size(), "the recall is asked by the goal that prices it");
        assertEquals(String.valueOf(s.lying()), recall.get(0).params().get("uids"));
        assertEquals("only", recall.get(0).params().get("cards"), "the card alone");

        Stack leo = s.g().players.get(s.me()).stacks.leo;
        int idx = -1;
        for (int i = 0; i < leo.cards.size(); i++) if (Integer.valueOf(s.lying()).equals(leo.cards.get(i).uid)) idx = i;
        Simulator sim = new Simulator(s.g(), s.me(), s.params());
        assertTrue(sim.exec(Cmd.of("actions.voluntaryDecommission", "leo", idx)), "a free action: " + sim.lastRefusal());
        GameState after = sim.state();
        FactoryKitGoal.Kit kit = s.goal().kit(after, s.me());
        assertTrue(kit.complete() && kit.inHand(), "the kit waits for its boost");
        assertEquals(List.of(), FactoryNetworkGoal.leoCards(after, s.me(), kit));
        assertEquals(2, s.goal().assess(after, s.me()).stage());
    }

    /** Like supports in LEO: the one recalled stays the kit's in the Hand, so the recall leaves nothing lying and the distance falls. */
    @Test
    void aRecalledCardKeepsItsPlaceInTheKit() throws Exception {
        Setup s = setup(params());
        Player p = s.g().players.get(s.me());
        Stack home = p.stacks.get(BernalStack.homeKey(p));
        for (CardInst c : new ArrayList<>(home.cards)) {
            String deck = GameData.get().cards.deckOf(c.id);
            if (c.uid == null || c.uid >= 991000 || deck == null || !FactoryKitGoal.SUPPORTS.contains(deck)) continue;
            home.cards.remove(c);
            p.stacks.leo.cards.add(CardInst.patent(c.id, "w", 992000));
            p.stacks.leo.cards.add(CardInst.patent(c.id, "w", 992001));
            if (FactoryNetworkGoal.leoCards(s.g(), s.me(), s.goal().kit(s.g(), s.me())).size() == 2) break; // needed: exactly one copy stays
            p.stacks.leo.cards.removeIf(x -> x.uid != null && x.uid >= 992000);
            home.cards.add(c);
        }
        FactoryKitGoal.Kit kit = s.goal().kit(s.g(), s.me());
        List<Integer> lying = FactoryNetworkGoal.leoCards(s.g(), s.me(), kit);
        assertEquals(2, lying.size(), "the fixture: the robonaut and one of the like supports: " + lying);

        FactoryKitGoal fk = new FactoryKitGoal(Map.of("type", "V"), s.params());
        fk.begin(s.planner().context());
        double before = fk.distance(s.g(), s.me());
        GameState c = com.hf4all.game.bot.Sim.asCurrent(s.g(), s.me());
        Stack leo = c.players.get(s.me()).stacks.leo;
        for (int i = leo.cards.size() - 1; i >= 0; i--)
            if (leo.cards.get(i).uid != null && lying.contains(leo.cards.get(i).uid)) com.hf4all.game.engine.Actions.voluntaryDecommission(c, "leo", i);

        FactoryKitGoal.Kit after = s.goal().kit(c, s.me());
        assertTrue(FactoryNetworkGoal.leoCards(c, s.me(), after).isEmpty(), "nothing lies after the recall: " + FactoryKitGoal.names(after));
        assertTrue(fk.distance(c, s.me()) < before, "the recall moves the kit on: " + before + " to " + fk.distance(c, s.me()));
    }

    /** The whole fetch as the planner plays it: the flight to LEO, the card aboard, the flight on. */
    @Test
    void thePlanFliesToLeoTakesTheCardAndFliesOn() {
        BotParams dearAquas = params();
        dearAquas.weights.aqua = 1;
        dearAquas.planner.horizon = 3;
        Setup s = setup(dearAquas);
        assertFalse(s.goal().assess(s.g(), s.me()).site().leo().recall(), "the fixture's choice");
        var goals = List.<com.hf4all.game.bot.Goal>of(new HomeBernalGoal(dearAquas), s.goal(), new GoodRocketGoal(dearAquas));
        GoalPlanner.Plan plan = s.planner().plan(s.g(), s.me(), goals, null);
        List<String> labels = new ArrayList<>();
        for (var turn : plan.turns()) for (var act : turn.actions()) labels.add(act.action().label());
        int aboard = -1;
        for (int i = 0; i < labels.size(); i++) if (labels.get(i).contains("aboard in LEO")) aboard = i;
        assertTrue(aboard > 0, "the card comes aboard after the flight: " + labels);
        assertTrue(labels.subList(aboard + 1, labels.size()).stream().anyMatch(l -> l.startsWith("fly the factory kit")), "and the kit flies on: " + labels);
    }

    /** The boost after the recall moves the card from LEO to the Home Bernal: no undoing for the plan's pruning (Y40 of seed 7: the recall, then 4 Turns of fundraising with the boost refused). */
    @Test
    void theBoostAfterTheRecallUndoesNothing() {
        Setup s = setup(params());
        GameState g = s.g();
        int me = s.me();
        Player p = g.players.get(me);
        String id = null;
        int idx = -1;
        for (int i = 0; i < p.stacks.leo.cards.size(); i++) if (Integer.valueOf(s.lying()).equals(p.stacks.leo.cards.get(i).uid)) { idx = i; id = p.stacks.leo.cards.get(i).id; }
        PlanPruning pruning = new PlanPruning(s.params().planner, me);
        Map<String, String> before = PlanPruning.owned(g, me);
        Simulator sim = new Simulator(g, me, s.params());
        assertTrue(sim.exec(Cmd.of("actions.voluntaryDecommission", "leo", idx)), "the recall: " + sim.lastRefusal());
        pruning.applied(before, PlanPruning.owned(sim.state(), me), 1);
        MacroAction boost = new MacroAction("boost", null, ops -> true, null, Map.of(GoalPlanner.EV_BOOSTS, List.of(id)));
        assertNull(pruning.undoes(boost, sim.state()), "to the Home Bernal, not back to LEO");
    }

    @Test
    void theFetchTakesTheCardAboardInLeoAndFliesOn() {
        BotParams dearAquas = params();
        dearAquas.weights.aqua = 1;
        Setup s = setup(dearAquas);
        Player p = s.g().players.get(s.me());
        List<Boost> flight = asks(s, TransportGoal.NAME);
        assertTrue(flight.stream().anyMatch(b -> GameData.get().map.leo.equals(b.params().get("to"))), "the Rocket flies to LEO: " + flight);
        assertFalse(flight.stream().anyMatch(b -> "kit".equals(b.params().get("cargo"))), "no rendezvous of the kit's transport: " + flight);

        Stack home = p.stacks.get(BernalStack.homeKey(p));
        Stack rocket = Stack.at(GameData.get().map.leo);
        for (int i = home.cards.size() - 1; i >= 0; i--) if (home.cards.get(i).crew == null && !BernalStack.isBernalCard(home.cards.get(i))) rocket.cards.add(home.cards.remove(i));
        p.stacks.rocket = rocket;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(rocket.fuel, Math.min(12, FuelTrack.MAX_MASS - rocket.fuel.dry - 4), "water");
        FactoryNetworkGoal.Assessment there = s.goal().assess(s.g(), s.me());
        assertNotNull(there.site(), there.detail());
        assertNotNull(there.site().leo(), there.detail());
        assertEquals(null, there.site().leo().toLeo(), "the Rocket stands there");
        List<Boost> aboard = kitAsks(s, TransferLeaf.NAME);
        assertEquals(1, aboard.size(), "the cards aboard, asked by the goal that prices them");

        List<Integer> idxs = new ArrayList<>();
        for (int i = 0; i < p.stacks.leo.cards.size(); i++) if (Integer.valueOf(s.lying()).equals(p.stacks.leo.cards.get(i).uid)) idxs.add(i);
        Simulator sim = new Simulator(s.g(), s.me(), s.params());
        assertTrue(sim.exec(Cmd.of("actions.transfer", "leo", "rocket", idxs, 0, 0)), "colocated in LEO: " + sim.lastRefusal());
        GameState after = sim.state();
        assertTrue(FactoryNetworkGoal.kitAboard(after, s.me()), "the kit is whole aboard");
        assertEquals(List.of(), FactoryNetworkGoal.leoCards(after, s.me(), s.goal().kit(after, s.me())));
    }
}
