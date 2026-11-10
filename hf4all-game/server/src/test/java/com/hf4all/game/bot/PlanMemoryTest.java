package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The plan memory's re-validation (GoalBot.dryRun): a stored Turn whose flight lost its fuel reserve is dropped. */
class PlanMemoryTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** A liftoff reserve of two Burns: one water tank (9 steps) lands, but leaves less than 2 x 8 for the liftoff. */
    private static final BotParams PARAMS = reserve(2);

    private static BotParams reserve(int burns) {
        BotParams p = BotParams.defaults();
        p.landing.minBurnsReserve = burns;
        return p;
    }

    /** The Crew's Rocket on {@code node} with {@code fuel} steps. */
    private static GameState rocketAt(String node, int fuel) {
        GameState g = InvariantsTest.game();
        Player p = g.players.get(0);
        Stack r = Stack.at(node);
        r.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, fuel, "water");
        p.aquas = 20;
        return g;
    }

    /** A legal landing on a Site (the move ends there) one step away that would break the liftoff reserve, or false. */
    private static boolean landingLegal(GameState g) {
        GameState c = Sim.copy(g);
        try { Movement.start(c, 0, false, null); } catch (RuntimeException e) { return false; }
        for (Movement.MoveOption o : Movement.options(c)) {
            var n = GameData.get().map.node(o.to);
            if (o.legal && Boolean.TRUE.equals(o.endsMove) && n != null && n.isSite() && n.size > 0
                    && InvariantsTest.hard(new Invariants(PARAMS).check(c, 0, Cmd.of("movement.step", o.to, Map.of()), null), "fuel-for-return")) return true;
        }
        return false;
    }

    /** A position where the Rocket can land on a Site in one step but with too little fuel left for the liftoff reserve. */
    private static GameState lowOnFuelNextToASite() {
        for (GameMap.Node site : GameData.get().map.sites()) {
            for (String n : GameData.get().map.adj(site.id)) {
                for (int fuel = 1; fuel <= 12; fuel++) {
                    GameState g = rocketAt(n, fuel);
                    if (landingLegal(g)) return g;
                }
            }
        }
        throw new AssertionError("no Space next to a Site where a landing is legal");
    }

    /**
     * Turn 2 of a stored plan, as a flight leaf runs it: start the move, step onto the first Site where the move ends (a refused
     * step stops the leg early), end the move. It carries on after a refusal, so it "succeeds" in a dry run.
     */
    private static MacroAction landing() {
        return new MacroAction("fly the Crew to a Site", null, ops -> {
            if (!ops.exec(Cmd.of("movement.start", 0, false, Map.of()))) return false;
            for (Movement.MoveOption o : Movement.options(ops.state())) {
                var n = GameData.get().map.node(o.to);
                if (!o.legal || !Boolean.TRUE.equals(o.endsMove) || n == null || !n.isSite() || n.size <= 0) continue;
                ops.exec(Cmd.of("movement.step", o.to, Map.of()));
                break;
            }
            if (ops.state().move != null) ops.exec(Cmd.of(ops.state().move.path.size() == 1 ? "movement.cancel" : "movement.end"));
            return true;
        }, null, null);
    }

    @Test
    void aStoredFlightBelowTheLiftoffReserveIsDropped() {
        GameState g = lowOnFuelNextToASite();
        Simulator sim = new Simulator(g, 0, PARAMS);
        GoalPlanner.TurnPlan turn2 = new GoalPlanner.TurnPlan(g.year, List.of(new GoalPlanner.Scored(landing(), 1, Map.of())), List.of());
        String why = GoalBot.dryRun(sim, 0, turn2.macroActions());
        assertNotNull(why, "the stored Turn must not validate");
        assertTrue(why.startsWith(GoalBot.INVARIANT + "fuel-for-return"), why);
    }

    @Test
    void aStoredTurnThatKeepsTheRulesValidates() {
        GameState g = lowOnFuelNextToASite();
        MacroAction fundraise = MacroAction.of("fundraise", null, Cmd.of("ops.fundraise", (Object) null));
        assertNull(GoalBot.dryRun(new Simulator(g, 0, PARAMS), 0, List.of(fundraise)));
    }

    /** Seed 7 P0 Y28-Y36: nine stored empty Turns were replayed while auctions changed the Hand. */
    /** A goal that woke up or went away since the plan (the factory network after the Home Bernal) makes the stored plan stale. */
    @Test
    void aChangeOfTheActiveGoalsPlansAnew() {
        assertNull(GoalBot.changedGoals(java.util.Set.of("a", "b"), java.util.Set.of("a", "b")));
        String why = GoalBot.changedGoals(java.util.Set.of("home-bernal", "aquas"), java.util.Set.of("aquas", "factory-network"));
        assertNotNull(why);
        assertTrue(why.contains("factory-network") && why.contains("woke up"), why);
        assertTrue(why.contains("home-bernal") && why.contains("went away"), why);
    }

    /** The Aquas a plan could not pay for arriving make it stale (seed 19 P0: ten Fundraises replayed while the Bernal's tanks were affordable). */
    @Test
    void theAquasAskedForArrivingPlansAnew() {
        assertNull(GoalBot.aquasArrived(1, 0, 20), "nothing asked");
        assertNull(GoalBot.aquasArrived(10, 7, 20), "the plan could pay already");
        assertNull(GoalBot.aquasArrived(1, 7, 6), "still short");
        assertNotNull(GoalBot.aquasArrived(1, 7, 7));
        assertTrue(GoalBot.aquasArrived(1, 7, 9).contains("7 Aquas"));
    }

    /** A strategic goal's stage completed or lost since the last real Turn makes the stored plan stale (game D, P1: seven idle Turns after the Factory). */
    @Test
    void aCompletedStageOfAStrategicGoalPlansAnew() {
        Goal strategic = new Goal() {
            @Override public String id() { return "factory-network"; }
            @Override public int layer() { return STRATEGIC; }
            @Override public boolean active(GameState g, int me) { return true; }
            @Override public double importance(GameState g, int me) { return 0; }
            @Override public double distance(GameState g, int me) { return 0; }
        };
        Goal capability = new Goal() {
            @Override public String id() { return "good-rocket"; }
            @Override public int layer() { return CAPABILITY; }
            @Override public boolean active(GameState g, int me) { return true; }
            @Override public double importance(GameState g, int me) { return 0; }
            @Override public double distance(GameState g, int me) { return 0; }
        };
        assertNull(GoalBot.stageChanged(strategic, null, 2.0), "the first Turn has no previous distance");
        assertNull(GoalBot.stageChanged(strategic, 2.0, 1.5), "a fraction is no stage");
        assertNull(GoalBot.stageChanged(capability, 3.0, 1.0), "a capability goal's distance moves by fractions: never a reason");
        String why = GoalBot.stageChanged(strategic, 2.0, 1.0);
        assertNotNull(why);
        assertTrue(why.contains("factory-network") && why.contains("completed a stage"), why);
        why = GoalBot.stageChanged(strategic, 1.0, 2.0);
        assertNotNull(why);
        assertTrue(why.contains("lost a stage"), why);
    }

    @Test
    void anEmptyStoredTurnOrAnotherHandIsPlannedAnew() {
        GameState g = InvariantsTest.game();
        List<GoalPlanner.Scored> fundraise = List.of(new GoalPlanner.Scored(MacroAction.of("fundraise", null, Cmd.of("ops.fundraise", (Object) null)), 1, Map.of()));
        List<String> hand = GoalPlanner.sortedHand(g, 0);
        assertNull(GoalBot.stale(new GoalPlanner.TurnPlan(g.year, fundraise, List.of(), hand), g, 0), "the Hand as planned: the Turn stays");
        assertNull(GoalBot.stale(new GoalPlanner.TurnPlan(g.year, fundraise, List.of()), g, 0), "no Hand stored: nothing to compare");
        assertNotNull(GoalBot.stale(new GoalPlanner.TurnPlan(g.year, List.of(), List.of(), hand), g, 0), "an empty Turn is looked at again");
        g.players.get(0).hand.add(g.decks.get("robonaut").remove(0));
        assertNotNull(GoalBot.stale(new GoalPlanner.TurnPlan(g.year, fundraise, List.of(), hand), g, 0), "a card the plan did not expect");
    }

    /** Change 176 (economy-01): in the last aquas.fadeYears years a stored Turn that only fundraises is planned anew (replay g24 P1 Y76-Y79). */
    @Test
    void aStoredFundraiseIsPlannedAnewWhileTheAquasFade() {
        GameState g = InvariantsTest.game();
        List<GoalPlanner.Scored> fundraise = List.of(new GoalPlanner.Scored(MacroAction.of("fundraise", null, Cmd.of("ops.fundraise", (Object) null)), 1, Map.of()));
        List<String> hand = GoalPlanner.sortedHand(g, 0);
        int fade = BotParams.defaults().aquas.fadeYears;
        g.year = g.config.cycles * 12 - fade - 1;
        assertNull(GoalBot.stale(new GoalPlanner.TurnPlan(g.year, fundraise, List.of(), hand), g, 0, fade), "before the fade: the Fundraise stays");
        g.year = g.config.cycles * 12 - fade + 3;
        String why = GoalBot.stale(new GoalPlanner.TurnPlan(g.year, fundraise, List.of(), hand), g, 0, fade);
        assertNotNull(why, "in the fade: a Fundraise Turn is looked at again");
        assertTrue(why.contains("fundraises"), why);
    }

    @Test
    void aRememberedLegOverTheVenusFlybyHoldsOnlyInBlue() {
        // Change 137 (seed 131 fix130 P1 Y63-Y67): the remembered rest over the Venus flyby out of season stopped short in every trial; the kit
        // stood 5 years one Space out of LEO.
        GameMap map = GameData.get().map;
        String venus = map.nodes().values().stream().filter(n -> "venus".equals(n.t)).findFirst().orElseThrow().id;
        var rules = GameData.get().rules;
        int blue = -1, other = -1;
        for (int p = 0; p < 12; p++) { if ("blue".equals(rules.seasonAt(p))) { if (blue < 0) blue = p; } else if (other < 0) other = p; }
        assertTrue(blue >= 0 && other >= 0, "the cycle has a blue season and another");
        GoalContext ctx = new GoalPlanner(BotParams.defaults(), null, null, null).context();
        RoutePlan rest = TestRoutes.oneLeg("7", List.of(venus), 0);
        ctx.remember("rocket", "7", 5, blue, rest);
        assertNotNull(ctx.remembered("rocket", "7", 5, blue, null), "the flyby is open in blue");
        ctx.remember("rocket", "7", 5, other, rest);
        assertNull(ctx.remembered("rocket", "7", 5, other, null), "out of season the remembered leg is no route");
    }
}
