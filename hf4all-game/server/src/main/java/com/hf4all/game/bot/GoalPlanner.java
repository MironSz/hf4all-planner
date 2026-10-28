package com.hf4all.game.bot;

import com.hf4all.game.api.Pendings;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.SimHooks;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * The greedy goal planner (BOT-KONCEPCJA-2, section 2). On a {@link Simulator} copy of the game, Turn after Turn up to
 * {@code params.planner.horizon}: every active goal proposes macro-actions, each is tried on the simulation and scored,
 * the best is kept and the Turn goes on until "nothing" wins; then the simulation ends the Turn (rivals frozen) and the
 * next Turn is planned. The real game executes the first Turn of the plan.
 *
 * <p>The score of a macro-action {@code a} in the position {@code s} (the result {@code s'}):
 * <pre>
 *   score(a) = Σ_g imp_g × (dist_g(s) − dist_g(s'))            the distance each active goal gained
 *            + Σ_g imp_g × manual_g(s, s', a)                  hand scores of goals without a distance
 *            − riskWeight × (P(s) − P(s')) × stake              P = Π(1 − pFail) of the simulated rolls so far
 *   stake    = Σ imp_g × dist_g(s) over the goals whose distance dropped (what the risky path is worth, weighted like the gains)
 *   imp_g    = importance_g(s) + Σ boosts of the other active goals for g
 *            + continuationBonus for the goal the last real Turn served, on the first planned Turn only
 * </pre>
 * An infinite distance counts as {@link Currency#UNREACHABLE}; an action that does nothing or throws scores −∞. The
 * candidate "nothing" scores 0, so the Turn ends when no action improves the goals - with one exception, "a player never
 * waits while they can buy cards" ({@code planner.neverWait}): when "nothing" wins with the Operation free and at least
 * {@code aquas.reserveForResearch} Aquas, the best research candidate ({@link #EV_RESEARCH}) scored above
 * {@code planner.neverWaitFloor} is taken instead (contribution {@link #NEVER_WAIT}).
 */
public final class GoalPlanner {

    /** The evidence key that marks a research macro-action (the never-wait rule looks for it). */
    public static final String EV_RESEARCH = "research";

    /** The contribution that marks a research the never-wait rule took although it scored no more than "nothing". */
    public static final String NEVER_WAIT = "no better move: research instead of waiting";

    /** Actions one planned Turn may take before the Turn is ended anyway (a guard against an action that keeps scoring). */
    static final int MAX_ACTIONS_PER_TURN = 8;

    /** One scored candidate: the action, its score, the contribution of every goal (and "risk"). */
    public record Scored(MacroAction action, double score, Map<String, Double> contributions) {}

    /** One decision inside a planned Turn: every candidate, best first, and the chosen one. */
    public record Decision(List<Scored> candidates, Scored chosen) {}

    /** One planned Turn: the year, the actions chosen in order and the decisions behind them. */
    public record TurnPlan(int year, List<Scored> actions, List<Decision> decisions) {
        public List<MacroAction> macroActions() {
            List<MacroAction> out = new ArrayList<>();
            for (Scored s : actions) out.add(s.action());
            return out;
        }
    }

    /** A plan: the Turns, the goals' distances at the start and at the end, the risks taken and the time it took. */
    /**
     * {@code visibleTops}: the deck tops the plan was made with; {@code usedDecks}: the decks its actions research (with the support
     * decks their bonus cards come from) - a new top on one of them makes the plan stale.
     */
    public record Plan(List<TurnPlan> turns, Map<String, Double> initialDistances, Map<String, Double> finalDistances,
                       List<SimHooks.RiskEntry> risks, long millis, String stopped, java.util.Set<String> visibleTops,
                       java.util.Set<String> usedDecks) {}

    private final BotParams params;
    private final Currency currency;
    private final GoalContext ctx;
    private final DecisionLog log;
    private BiFunction<GameState, Pendings.View, Cmd> decider;

    public GoalPlanner(BotParams params, RoutePlanner routes, ContractEvaluator evaluator, DecisionLog log) {
        this.params = params;
        this.currency = new Currency(params);
        this.log = log;
        this.ctx = new GoalContext(this, params, currency, routes, evaluator, log);
    }

    public GoalContext context() { return ctx; }

    /** The ids of the goals whose write-off macro-actions get {@code writeOff.stuckBonus}. */
    private final java.util.Set<String> stuck = new java.util.HashSet<>();
    /** The ids of the goals the bot found stuck ({@code planner.stuckTurns} Turns): they may propose their escapes. */
    private final java.util.Set<String> stuckGoals = new java.util.HashSet<>();

    public void setStuck(java.util.Set<String> bonus) { setStuck(bonus, bonus); }

    public void setStuck(java.util.Set<String> stuckIds, java.util.Set<String> bonus) {
        stuckGoals.clear();
        stuckGoals.addAll(stuckIds);
        stuck.clear();
        stuck.addAll(bonus);
    }

    /** Is goal {@code id} stuck (its distance unchanged with proposals that all scored no more than "nothing")? */
    public boolean isStuck(String id) { return stuckGoals.contains(id); }

    /** A fresh memo, the goals known to the context and every goal bound to it. */
    public void begin(List<Goal> goals) {
        ctx.memo().clear();
        ctx.setGoals(goals);
        for (Goal g : goals) g.begin(ctx);
    }

    /** Who answers our own decisions inside the simulation (the bot's decision tables); null = the Simulator's default. */
    public void setDecider(BiFunction<GameState, Pendings.View, Cmd> decider) { this.decider = decider; }

    public Currency currency() { return currency; }

    /** Plan {@code params.planner.horizon} Turns for seat {@code me} from the real position (never changed). */
    public Plan plan(GameState real, int me, List<Goal> goals, Goal lastGoal) {
        long t0 = System.currentTimeMillis();
        begin(goals);
        Simulator sim = new Simulator(real, me, params);
        if (decider != null) sim.setDecider(pv -> decider.apply(sim.state(), pv));
        Map<String, Double> initial = distances(sim.state(), me, goals);
        List<TurnPlan> turns = new ArrayList<>();
        String stopped = null;
        java.util.Set<String> used = new java.util.TreeSet<>();
        for (int t = 0; t < params.planner.horizon && stopped == null; t++) {
            GameState start = sim.state();
            if (start.gameOver != null) { stopped = "game over"; break; }
            List<Scored> chosen = new ArrayList<>();
            List<Decision> decisions = new ArrayList<>();
            int year = start.year;
            FreeActions.glitchRepairs(sim); // free and always taken, as in the real Turn
            for (int k = 0; k < MAX_ACTIONS_PER_TURN; k++) {
                Decision d = decide(sim, me, goals, t == 0 ? lastGoal : null);
                decisions.add(d);
                if (d.chosen().action().isNothing() || (d.chosen().score() <= 0 && !forced(d.chosen()))) break;
                int mark = sim.executed().size();
                if (!apply(sim, d.chosen().action())) { stopped = "the chosen action " + d.chosen().action().label() + " failed on its re-run"; break; }
                for (java.util.Set<String> ds : sim.executed().subList(mark, sim.executed().size())) used.addAll(ds);
                chosen.add(d.chosen());
            }
            turns.add(new TurnPlan(year, chosen, decisions));
            if (stopped != null) break;
            try {
                sim.endTurn();
            } catch (IllegalStateException e) {
                stopped = "the simulation cannot end the Turn: " + e.getMessage();
            }
            if (sim.state().gameOver != null) stopped = "game over";
        }
        Plan plan = new Plan(turns, initial, distances(sim.state(), me, goals), new ArrayList<>(sim.risks()), System.currentTimeMillis() - t0, stopped, Simulator.visibleTops(real), used);
        if (log != null) log.plan(real, me, plan, params.planner.logCandidates);
        return plan;
    }

    /** Score every proposal of the active goals (and "nothing") in the simulation's position; the best first. */
    Decision decide(Simulator sim, int me, List<Goal> goals, Goal lastGoal) {
        GameState before = sim.state();
        List<Goal> active = new ArrayList<>();
        for (Goal g : goals) if (g.active(before, me)) active.add(g);
        Map<String, Double> imp = importances(before, me, active, lastGoal);
        Map<String, Double> distBefore = distances(before, me, active);
        double pBefore = sim.pSuccess();
        List<MacroAction> proposals = new ArrayList<>();
        for (Goal g : active) {
            List<MacroAction> mine = g.propose(before, me, ctx);
            for (int i = 0; i < mine.size() && i < params.goals.maxProposals; i++) proposals.add(mine.get(i));
        }
        List<Scored> scored = new ArrayList<>();
        scored.add(new Scored(MacroAction.NOTHING, 0, Map.of()));
        // Read before the trials: a trial changes the live copy.
        boolean mayResearch = params.planner.neverWait && before.turn.op == null && before.players.get(me).aquas >= params.aquas.reserveForResearch;
        String snap = sim.snapshot();
        GameState frozen = Sim.copy(before); // a trial changes the live copy: the goals' hand scores compare with this one
        for (MacroAction a : proposals) {
            if (!apply(sim, a)) {
                scored.add(new Scored(a, Double.NEGATIVE_INFINITY, Map.of("refused", 0.0)));
            } else {
                scored.add(score(a, frozen, sim.state(), me, active, imp, distBefore, pBefore, sim.pSuccess()));
            }
            sim.restore(snap);
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        Scored best = scored.get(0);
        if (mayResearch && (best.action().isNothing() || best.score() <= 0)) {
            for (Scored s : scored) {
                if (!isResearch(s.action()) || !(s.score() > params.planner.neverWaitFloor)) continue;
                Map<String, Double> c = new LinkedHashMap<>(s.contributions());
                c.put(NEVER_WAIT, 0.0);
                Scored forced = new Scored(s.action(), s.score(), c);
                scored.set(scored.indexOf(s), forced);
                return new Decision(scored, forced);
            }
        }
        return new Decision(scored, best);
    }

    /** A research macro-action (marked with {@link #EV_RESEARCH}). */
    static boolean isResearch(MacroAction a) { return a.evidence() != null && Boolean.TRUE.equals(a.evidence().get(EV_RESEARCH)); }

    /** Taken by the never-wait rule. */
    static boolean forced(Scored s) { return s.contributions().containsKey(NEVER_WAIT); }

    /** Run the action on the simulation and answer the decisions it opened; false when it did nothing or failed. */
    private static boolean apply(Simulator sim, MacroAction a) {
        try {
            if (!a.run(sim)) return false;
            sim.resolvePending();
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    private Scored score(MacroAction a, GameState before, GameState after, int me, List<Goal> active, Map<String, Double> imp,
                         Map<String, Double> distBefore, double pBefore, double pAfter) {
        Map<String, Double> contrib = new LinkedHashMap<>();
        double total = 0, stake = 0;
        for (Goal g : active) {
            double b = Currency.capped(distBefore.get(g.id()));
            double af = Currency.capped(g.distance(after, me));
            double i = imp.get(g.id());
            double c = i * (b - af) + i * g.manualScore(before, after, a, me);
            if (af < b) stake += i * b; // what the risky path is worth to the goals it serves, weighted as their gains are
            if (c != 0) contrib.put(g.id(), c);
            total += c;
        }
        double risk = params.planner.riskWeight * Math.max(0, pBefore - pAfter) * stake;
        if (risk != 0) contrib.put("risk", -risk);
        // A stuck goal's write-off: the bonus that frees the asset instead of freezing it.
        if (a.evidence() != null && a.evidence().containsKey(com.hf4all.game.bot.goals.WriteOff.EVIDENCE) && a.source() != null && stuck.contains(a.source().id())) {
            contrib.put("stuck", params.writeOff.stuckBonus);
            total += params.writeOff.stuckBonus;
        }
        return new Scored(a, total - risk, contrib);
    }

    /** importance + the boosts of the other active goals + the continuation bonus for {@code lastGoal}. */
    Map<String, Double> importances(GameState g, int me, List<Goal> active, Goal lastGoal) {
        Map<String, Double> imp = new LinkedHashMap<>();
        for (Goal goal : active) imp.put(goal.id(), Math.max(0, goal.importance(g, me)));
        for (Goal goal : active) {
            for (Map.Entry<String, Double> e : goal.boosts(g, me).entrySet()) {
                if (!e.getKey().equals(goal.id()) && imp.containsKey(e.getKey())) imp.put(e.getKey(), imp.get(e.getKey()) + e.getValue());
            }
        }
        if (lastGoal != null && params.planner.continuationBonus > 0 && imp.containsKey(lastGoal.id())) imp.put(lastGoal.id(), imp.get(lastGoal.id()) + params.planner.continuationBonus);
        return imp;
    }

    private static Map<String, Double> distances(GameState g, int me, List<Goal> goals) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (Goal goal : goals) out.put(goal.id(), goal.distance(g, me));
        return out;
    }
}
