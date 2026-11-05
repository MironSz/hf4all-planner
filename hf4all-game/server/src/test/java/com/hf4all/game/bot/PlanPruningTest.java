package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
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

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PRUNING-PLANERA-2026-11-04: a plan whose only positive proposal undoes its previous Turn ends in "nothing" (mechanism 1 prunes the
 * trial, mechanism 2 skips it before the trial), a legal supply loop (the cargo or the Site changed between the visits) is not skipped.
 */
class PlanPruningTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** Wants card {@code id} boosted to LEO: distance 1 while it is in the Hand. */
    private record Up(String card) implements Goal {
        @Override public String id() { return "up"; }
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return 1; }
        @Override public double distance(GameState g, int me) { return g.players.get(me).hand.contains(card) ? 1 : 0; }
        @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
            int i = g.players.get(me).hand.indexOf(card);
            if (i < 0 || g.turn.op != null) return List.of();
            return List.of(MacroAction.of("boost " + card, this, Cmd.of("ops.boost", List.of(Map.of("handIdx", i))).withEvidence(GoalPlanner.EV_BOOSTS, List.of(card))));
        }
    }

    /** Wants card {@code id} back in the Hand: distance 1 while it stands in LEO. */
    private record Down(String card) implements Goal {
        @Override public String id() { return "down"; }
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return 1; }
        private int idx(GameState g, int me) {
            Stack leo = g.players.get(me).stacks.leo;
            if (leo == null) return -1;
            for (int i = 0; i < leo.cards.size(); i++) if (card.equals(leo.cards.get(i).id)) return i;
            return -1;
        }
        @Override public double distance(GameState g, int me) { return idx(g, me) >= 0 ? 1 : 0; }
        @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
            int i = idx(g, me);
            if (i < 0) return List.of();
            return List.of(MacroAction.of("take back " + card, this, Cmd.of("actions.voluntaryDecommission", "leo", i).withEvidence(GoalPlanner.EV_DISCARDS, List.of(card))));
        }
    }

    private static GameState withARadiatorInHand() {
        GameState g = FeaturesTest.game();
        Player p = g.players.get(g.current);
        String id = g.decks.get("radiator").remove(0);
        p.hand.add(id);
        p.aquas = 20;
        return g;
    }

    private static BotParams params(boolean revisits, boolean skipUndo) {
        BotParams p = BotParams.defaults();
        p.planner.pruneRevisits = revisits;
        p.planner.skipUndo = skipUndo;
        p.planner.pruneFromStart = false;
        return p;
    }

    private static String key(GoalPlanner.Decision d, String labelStart) {
        for (GoalPlanner.Scored s : d.candidates()) if (s.action().label().startsWith(labelStart)) for (String k : s.contributions().keySet()) return k;
        return null;
    }

    @Test
    void withoutPruningThePlanBoostsAndTakesBackInACycle() {
        GameState g = withARadiatorInHand();
        int me = g.current;
        String id = g.players.get(me).hand.get(0);
        GoalPlanner planner = new GoalPlanner(params(false, false), null, null, null);
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(new Up(id), new Down(id)), null);
        // The take-back is a free action: boost and take back in one Turn, and again in the next - the cycle the pruning is for.
        for (int t = 0; t < 3; t++) {
            assertEquals(List.of("boost " + id, "take back " + id), plan.turns().get(t).actions().stream().map(s -> s.action().label()).toList(), "Turn " + (t + 1));
        }
    }

    @Test
    void aTrialNoBetterThanAnEarlierTurnIsPruned() {
        GameState g = withARadiatorInHand();
        int me = g.current;
        String id = g.players.get(me).hand.get(0);
        GoalPlanner planner = new GoalPlanner(params(true, false), null, null, null);
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(new Up(id), new Down(id)), null);
        // Turn 1 is never pruned against its own start: boost and take back. Turn 2: the boost gains (a goal nearer), the take-back
        // returns to the start's state with fewer Aquas: pruned. From Turn 3 the card stands in LEO and the take-back stays pruned.
        assertEquals(List.of("boost " + id, "take back " + id), plan.turns().get(0).actions().stream().map(s -> s.action().label()).toList());
        assertEquals(List.of("boost " + id), plan.turns().get(1).actions().stream().map(s -> s.action().label()).toList(), "the second Turn boosts only");
        String why = key(plan.turns().get(1).decisions().get(1), "take back");
        assertNotNull(why);
        assertTrue(why.startsWith("pruned: no better than the start"), why);
        assertTrue(plan.timing().contains("pruned "), plan.timing());
        for (int t = 2; t < plan.turns().size(); t++) assertTrue(plan.turns().get(t).actions().isEmpty(), "Turn " + (t + 1) + ": " + plan.turns().get(t).actions());
    }

    @Test
    void aProposalThatUndoesAStepOfThePlanIsSkippedBeforeTheTrial() {
        GameState g = withARadiatorInHand();
        int me = g.current;
        String id = g.players.get(me).hand.get(0);
        GoalPlanner planner = new GoalPlanner(params(false, true), null, null, null);
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(new Up(id), new Down(id)), null);
        // The take-back of the card boosted a moment ago is not even tried, in the same Turn and in every later one.
        assertEquals(List.of("boost " + id), plan.turns().get(0).actions().stream().map(s -> s.action().label()).toList());
        String why = key(plan.turns().get(0).decisions().get(1), "take back");
        assertNotNull(why);
        assertTrue(why.startsWith("skipped: undoes Turn 1"), why);
        for (int t = 1; t < plan.turns().size(); t++) assertTrue(plan.turns().get(t).actions().isEmpty(), "Turn " + (t + 1) + ": " + plan.turns().get(t).actions());
        assertTrue(plan.timing().contains("skipped "), plan.timing());
    }

    @Test
    void aFlightBackIsSkippedOnlyWithTheSameCargoNoMoreFuelAndTheSiteUnchanged() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at("482");
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 6, "water");
        BotParams params = params(false, true);
        PlanPruning pr = new PlanPruning(params.planner, me);
        pr.turnStart(g, 1, Map.of()); // the Rocket stood on 482 at the end of Turn 1
        assertTrue(pr.visits().stream().anyMatch(v -> v.key().equals("rocket") && "482".equals(v.node())), "the visit is recorded: " + pr.visits());
        r.node = "523";
        MacroAction back = new MacroAction("fly the rocket to 482", null, ops -> false, null, Map.of(GoalPlanner.EV_FLIGHT_STACK, "rocket", GoalPlanner.EV_FLIGHT_TO, "482"));
        assertNotNull(pr.undoes(back, g), "the same cargo and fuel: back where it stood");
        assertTrue(pr.undoes(back, g).startsWith("skipped: undoes Turn 1"), pr.undoes(back, g));
        int then = FuelTrack.fuelSteps(r.fuel);
        FuelTrack.burn(r.fuel, 2);
        assertNotNull(pr.undoes(back, g), "less fuel: still back where it stood");
        FuelTrack.addFuel(r.fuel, 4, "water"); // tanks, not steps: more steps than then
        assertTrue(FuelTrack.fuelSteps(r.fuel) > then);
        assertNull(pr.undoes(back, g), "more fuel than then (a refuel): a legal loop");
        FuelTrack.burn(r.fuel, FuelTrack.fuelSteps(r.fuel) - then);
        assertNotNull(pr.undoes(back, g), "the same fuel again");
        r.cards.add(CardInst.patent(g.decks.get("radiator").get(0), "w", 900001));
        assertNull(pr.undoes(back, g), "the cargo changed: a legal loop");
        r.cards.remove(r.cards.size() - 1);
        assertNotNull(pr.undoes(back, g));
        Site site = g.sites.computeIfAbsent("482", k -> new Site());
        site.claim = me;
        assertNull(pr.undoes(back, g), "the Site changed (a Claim): a legal loop");
        MacroAction elsewhere = new MacroAction("fly the rocket to 398", null, ops -> false, null, Map.of(GoalPlanner.EV_FLIGHT_STACK, "rocket", GoalPlanner.EV_FLIGHT_TO, "398"));
        assertNull(pr.undoes(elsewhere, g), "a Space it never stood on");
        assertFalse(GameData.get().map.node("482") == null);
    }

    @Test
    void theSummaryOrdersStatesAsTheRulesSay() {
        GameState g = withARadiatorInHand();
        int me = g.current;
        PlanPruning.Summary start = PlanPruning.Summary.of(g, me, Map.of("x", 1.0));
        assertTrue(start.noBetterThan(start), "a state equals itself");
        g.players.get(me).aquas -= 1;
        PlanPruning.Summary poorer = PlanPruning.Summary.of(g, me, Map.of("x", 1.0));
        assertTrue(poorer.noBetterThan(start));
        assertFalse(start.noBetterThan(poorer), "more Aquas is better");
        PlanPruning.Summary nearer = PlanPruning.Summary.of(g, me, Map.of("x", 0.5));
        assertFalse(nearer.noBetterThan(start), "a goal nearer is better");
        assertTrue(poorer.dominatedByStart(start), "poorer, nothing nearer, nothing grown");
        assertFalse(nearer.dominatedByStart(start));
        g.decks.get("radiator").add(0, "shown"); // a new visible top: progress the distances do not see
        PlanPruning.Summary shown = PlanPruning.Summary.of(g, me, Map.of("x", 1.0));
        assertFalse(shown.noBetterThan(start));
        assertFalse(shown.dominatedByStart(start));
    }

    /** A card boosted from the Hand into a stack is progress (game G, P1: the kit's boost was pruned as no better than the start for eleven years). */
    @Test
    void aCardBoostedIntoAStackIsBetterThanTheStart() {
        GameState g = withARadiatorInHand();
        int me = g.current;
        Player p = g.players.get(me);
        PlanPruning.Summary start = PlanPruning.Summary.of(g, me, Map.of("x", 1.0));
        String id = p.hand.remove(0);
        Stack leo = p.stacks.get("leo");
        leo.cards.add(CardInst.patent(id, "w", 955201));
        p.aquas -= 5;
        PlanPruning.Summary boosted = PlanPruning.Summary.of(g, me, Map.of("x", 1.0));
        assertFalse(boosted.noBetterThan(start), "a card in the stack it was not in: better, whatever the Aquas");
        assertFalse(boosted.dominatedByStart(start));
        assertTrue(start.noBetterThan(boosted) || start.aquas() > boosted.aquas(), "the start has more Aquas, so it is not worse either");
        // The card taken back (the undo) with the Aquas gone is no better than the start.
        leo.cards.removeIf(c -> c.uid == 955201);
        p.hand.add(id);
        PlanPruning.Summary undone = PlanPruning.Summary.of(g, me, Map.of("x", 1.0));
        assertTrue(undone.noBetterThan(start));
    }
}
