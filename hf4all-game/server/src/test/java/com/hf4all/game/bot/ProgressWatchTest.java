package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The progress watchdog (change 253, HUB-05): the ledger of real Turns and the stall push. */
class ProgressWatchTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** The Crew's Rocket on {@code node} with {@code fuel} steps, at year {@code year}. */
    private static GameState rocketAt(String node, int fuel, int year) {
        GameState g = InvariantsTest.game();
        Player p = g.players.get(0);
        Stack r = Stack.at(node);
        r.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        if (fuel > 0) FuelTrack.addFuel(r.fuel, fuel, "water");
        Stack home = Stack.at(com.hf4all.game.data.GameData.get().rules.homeOrbits.get(0).node()); // the Home Bernal: the watch starts after it
        home.anchored = 1;
        p.stacks.kalpana = home;
        g.year = year;
        return g;
    }

    /** A card boosted to the Home Bernal. */
    private static void boostHome(GameState g) { g.players.get(0).stacks.kalpana.cards.add(com.hf4all.game.model.CardInst.patent("CT048", "w", 900 + g.players.get(0).stacks.kalpana.cards.size())); }

    private static void water(GameState g, int steps) { FuelTrack.addFuel(g.players.get(0).stacks.rocket.fuel, steps, "water"); }

    /** A planned action that served the network (a flight, a boost of the kit). */
    private static final List<GoalPlanner.Scored> SERVED = List.of(new GoalPlanner.Scored(MacroAction.NOTHING, 0.05, Map.of("factory-network", 0.05)));
    /** A planned action that served the Hand only (a boost of spare cards for room in the Hand). */
    private static final List<GoalPlanner.Scored> HAND = List.of(new GoalPlanner.Scored(MacroAction.NOTHING, 0.07, Map.of("hand-hygiene", 0.07)));

    /** One real Turn: {@code act} changes the position between the Turn's start and its end; the plan's actions served the network. */
    private static ProgressWatch.Stall turn(ProgressWatch w, GameState g, java.util.function.Consumer<GameState> act) { return turn(w, g, act, SERVED); }

    private static ProgressWatch.Stall turn(ProgressWatch w, GameState g, java.util.function.Consumer<GameState> act, List<GoalPlanner.Scored> taken) {
        w.turnStart(g, 0);
        ProgressWatch.Stall st = w.check(g, 0, false, new StringBuilder());
        act.accept(g);
        w.turnEnd(g, 0, taken);
        g.year++;
        return st;
    }

    @Test
    void aTankFilledAndNoFlightStallsTheSeat() {
        GameState g = rocketAt("634", 0, 60);
        ProgressWatch w = new ProgressWatch(new BotParams.Progress());
        for (int i = 0; i < 4; i++) assertNull(turn(w, g, s -> water(s, 7)), "filling the tank is no stall yet");
        assertEquals(4, w.waterTurns());
        assertNull(turn(w, g, s -> s.players.get(0).aquas += 3), "the first Turn after the fill (a sale) is not stalled yet");
        ProgressWatch.Stall st = turn(w, g, s -> s.players.get(0).aquas += 3);
        assertNotNull(st, "the tank filled and the ship idle: stalled");
        assertEquals(java.util.Set.of("rocket"), st.watered());
        assertEquals(0.5, st.shipShare(), 1e-9);
        assertEquals(0.25, st.otherShare(), 1e-9);
        assertEquals(1.0, turn(w, g, s -> {}).shipShare(), 1e-9, "the push grows with the stalled Turns");
        turn(w, g, s -> s.players.get(0).stacks.rocket.node = "633"); // the flight: progress
        assertEquals(0, w.run());
        assertNull(turn(w, g, s -> {}), "a flight ends the stall");
    }

    @Test
    void aFillFollowedByTheFlightNeverStalls() {
        GameState g = rocketAt("634", 0, 47); // g58 P0 Y47-Y49: three refuels, then the trip
        ProgressWatch w = new ProgressWatch(new BotParams.Progress());
        for (int i = 0; i < 3; i++) assertNull(turn(w, g, s -> water(s, 7)));
        assertNull(turn(w, g, s -> s.players.get(0).stacks.rocket.node = "633"));
        assertNull(turn(w, g, s -> {}));
    }

    @Test
    void noWatchInTheLastYears() {
        GameState g = rocketAt("634", 0, 0);
        g.year = g.config.cycles * 12 - 10; // the stall would come with 6 years left
        ProgressWatch w = new ProgressWatch(new BotParams.Progress());
        for (int i = 0; i < 3; i++) turn(w, g, s -> water(s, 7));
        turn(w, g, s -> {});
        assertTrue(Currency.yearsLeft(g) <= 6);
        assertFalse(w.stalled(g, 0, false));
    }

    @Test
    void sparesBoostedForRoomInTheHandAreNoProgressAndSavingIsNoStall() {
        GameState g = rocketAt("634", 30, 60);
        ProgressWatch w = new ProgressWatch(new BotParams.Progress());
        for (int i = 0; i < 6; i++) turn(w, g, ProgressWatchTest::boostHome, HAND);
        assertEquals(6, w.run(), "a boost that serves the Hand alone is maintenance");
        assertTrue(w.stalled(g, 0, false), "six Turns without progress");
        assertFalse(w.stalled(g, 0, true), "short of the Aquas the plan asked for: saving, not stalled");
    }

    @Test
    void thePushGoesToProgressThatAGoalGainsFrom() {
        GameState g = rocketAt("634", 20, 60);
        ProgressWatch.Marks from = ProgressWatch.Marks.of(g, 0);
        ProgressWatch.Stall st = new ProgressWatch.Stall(from, java.util.Set.of("rocket"), 1.0, 0.5);
        GameState flown = Sim.copy(g);
        flown.players.get(0).stacks.rocket.node = "633";
        ProgressWatch.Marks after = ProgressWatch.Marks.of(flown, 0);
        GoalPlanner.Scored fly = new GoalPlanner.Scored(MacroAction.NOTHING, -0.05, Map.of("crew-home", 0.01, "gw-rocket", -0.06));
        GoalPlanner.Scored pushed = GoalPlanner.stallPush(fly, from, after, st, 0.1);
        assertEquals(0.05, pushed.score(), 1e-9, "the watered ship's move gets the full push");
        assertEquals(0.1, pushed.contributions().get(GoalPlanner.STALL), 1e-9);
        GoalPlanner.Scored money = new GoalPlanner.Scored(MacroAction.NOTHING, 0.03, Map.of("aquas", 0.03));
        assertEquals(0.03, GoalPlanner.stallPush(money, from, after, st, 0.1).score(), 1e-9, "a gain of the money alone is no progress");
        GoalPlanner.Scored sale = new GoalPlanner.Scored(MacroAction.NOTHING, 0.03, Map.of("factory-network", 0.03));
        assertEquals(0.03, GoalPlanner.stallPush(sale, from, ProgressWatch.Marks.of(g, 0), st, 0.1).score(), 1e-9, "no marker changed: no push");
        GameState boosted = Sim.copy(g);
        boostHome(boosted);
        GoalPlanner.Scored boost = new GoalPlanner.Scored(MacroAction.NOTHING, 0.02, Map.of("good-rocket", 0.02));
        assertEquals(0.07, GoalPlanner.stallPush(boost, from, ProgressWatch.Marks.of(boosted, 0), st, 0.1).score(), 1e-9, "other progress gets the other share");
    }
}
