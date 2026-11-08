package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Fragment 12: the Crew's write-off once stuck, no re-boost while the Crew is stranded, any Factory, the spare-card cap. */
class Fragment12Test {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final Currency CUR = new Currency(PARAMS);
    private static final String MARS = "342";

    /** The Crew in a Rocket without fuel on Mars (Hellas): no way home. */
    private static void strand(GameState g, int me) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(MARS);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
    }

    @Test
    void aStuckRocketsWriteOffComesFromTheStuckShipGoal() {
        StuckShipGoal goal = new StuckShipGoal("rocket", PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        strand(g, me);
        g.anarchy = true; // a Felony is possible
        assertNotNull(Fragment9Test.strandFar(g, me, planner.context()), "off Mars (the Crew's ISRU refuels there): a dry Space");
        goal.realTurn(g, me);
        assertTrue(Proposals.of(goal, g, me, planner.context()).isEmpty(), "stuck for one real Turn: not yet (stuckShip.confirmTurns)");
        goal.realTurn(g, me);
        List<MacroAction> ps = Proposals.of(goal, g, me, planner.context());
        assertTrue(ps.stream().anyMatch(a -> a.label().startsWith("write off the rocket")), "proposals: " + ps);
        g.anarchy = false;
        assertTrue(Proposals.of(goal, g, me, planner.context()).stream().noneMatch(a -> a.label().startsWith("write off")), "the Crew alone and no Felony: nothing to write off");
    }

    /** Every robonaut, refinery and support card into the Hand, then only the kit's: the kit in the Hand (stage 2). */
    private static void kitInHand(FactoryNetworkGoal goal, GameState g, int me) {
        Player p = g.players.get(me);
        for (String d : List.of("robonaut", "refinery", "generator", "reactor", "radiator")) p.hand.addAll(g.decks.get(d));
        FactoryKitGoal.Kit kit = goal.kit(g, me);
        assertTrue(kit.complete());
        List<String> ids = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) ids.add(o.card().id);
        p.hand.clear();
        for (String id : ids) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
    }

    @Test
    void aKitIsNotBoostedWhileTheCrewIsStranded() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        HomeFixtures.anchorHome(g, me);
        g.players.get(me).hand.clear();
        kitInHand(goal, g, me);
        g.players.get(me).aquas = 40;
        assertEquals(2, goal.assess(g, me).stage(), goal.assess(g, me).detail());
        assertTrue(Proposals.of(goal, g, me, planner.context()).stream().anyMatch(a -> a.label().startsWith("boost the factory kit")), "the Crew at home: boosted");

        strand(g, me);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal));
        List<MacroAction> ps = Proposals.of(goal, g, me, planner.context());
        assertTrue(ps.stream().noneMatch(a -> a.label().startsWith("boost the factory kit")), "the Crew stranded: not boosted: " + ps);
    }

    @Test
    void industrializingASiteOfAnotherTypeIsProgress() {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        HomeFixtures.anchorHome(g, me);
        p.hand.clear();
        kitInHand(goal, g, me);
        // A claimed Size-9 Site of another type than the wanted one (any other than "M" when nothing is wanted).
        String wanted = goal.wantedType(g, me);
        String site = null;
        for (var n : GameData.get().map.sites()) {
            if (n.size >= 9 && !n.spec.equals(wanted == null ? "M" : wanted)) { site = n.id; break; }
        }
        assertNotNull(site, "a Size-9 Site");
        Site s = StateOps.site(g, site);
        s.claim = me;
        // The Crew and the kit in the Rocket there, with fuel.
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(site);
        r.cards.add(crew);
        int uid = 990200;
        for (String id : new ArrayList<>(p.hand)) r.cards.add(CardInst.patent(id, "w", uid++));
        p.hand.clear();
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 4, "water");
        g.turn = Turn.fresh();
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertEquals(5, a.stage(), a.detail());
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(goal), null);
        GoalPlanner.Decision first = plan.turns().get(0).decisions().get(0);
        GoalPlanner.Scored ind = first.candidates().stream().filter(c -> c.action().label().startsWith("industrialize")).findFirst().orElse(null);
        assertNotNull(ind, "an industrialize proposal: " + first.candidates());
        assertTrue(ind.score() > 0, "a Factory of any type completes the goal: " + ind);
    }

    @Test
    void theSpareCardValueIsCapped() {
        AquasLeaf goal = new AquasLeaf(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        p.aquas = 2;
        for (int i = 0; i < 6; i++) p.hand.add(g.decks.get("thruster").remove(0));
        int spare = AquasLeaf.spareCount(g, me, planner.context()); // a thruster of the good rocket's target is not spare
        assertTrue(spare > PARAMS.aquas.spareCardsValued, "more spare cards than count: " + spare);
        double d = goal.distance(g, me);
        assertEquals(CUR.worth(PARAMS.aquas.target, false) - CUR.worth(2 + PARAMS.aquas.spareCardValue * PARAMS.aquas.spareCardsValued, false), d, 1e-9, "only " + PARAMS.aquas.spareCardsValued + " cards count");
        // A Bernal card is never spare.
        p.hand.add(g.decks.get("bernal").remove(0));
        planner.begin(List.of(goal));
        assertEquals(spare, AquasLeaf.spareCount(g, me, planner.context()));
    }

    @Test
    void researchToSellOnlyWhileAGoalWaitsOrBelowAFullPurse() {
        AquasLeaf goal = new AquasLeaf(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        p.aquas = 2;
        assertTrue(Proposals.of(goal, g, me, planner.context()).stream().anyMatch(a -> a.label().contains(" to sell")), "a thin purse");
        p.aquas = PARAMS.aquas.high(false) + 5;
        assertFalse(Proposals.of(goal, g, me, planner.context()).stream().anyMatch(a -> a.label().contains(" to sell")), "nothing waits for Aquas");
    }
}
