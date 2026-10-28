package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a goal may use: the goal planner, the parameters, the currency, the route planner, the contract evaluator, the log,
 * the bot's goals (to ask what they value) and a memo for expensive answers (routes, bundles) that the planner clears at
 * the start of every plan.
 */
public final class GoalContext {

    private final GoalPlanner planner;
    private final BotParams params;
    private final Currency currency;
    private final RoutePlanner routes;
    private final ContractEvaluator evaluator;
    private final DecisionLog log;
    private final Map<Object, Object> memo = new HashMap<>();
    private List<Goal> goals = List.of();

    public GoalContext(GoalPlanner planner, BotParams params, Currency currency, RoutePlanner routes, ContractEvaluator evaluator, DecisionLog log) {
        this.planner = planner;
        this.params = params;
        this.currency = currency;
        this.routes = routes;
        this.evaluator = evaluator;
        this.log = log;
    }

    public GoalPlanner planner() { return planner; }
    public BotParams params() { return params; }
    public Currency currency() { return currency; }
    /** The route planner (null in tests that need none). */
    public RoutePlanner routes() { return routes; }
    public ContractEvaluator evaluator() { return evaluator; }
    /** The decision log (may be null). */
    public DecisionLog log() { return log; }

    /** Answers kept for the current plan; keys carry everything the answer depends on. */
    public Map<Object, Object> memo() { return memo; }

    /** At most this many proposals per goal. */
    public int maxProposals() { return params.goals.maxProposals; }

    /** The bot's goals (set by the planner for every plan). */
    public List<Goal> goals() { return goals; }

    public void setGoals(List<Goal> goals) { this.goals = List.copyOf(goals); }

    /** How much any goal of the bot values keeping this card (0 = spare). */
    public double cardValue(GameState g, int me, String cardId) {
        double v = 0;
        for (Goal goal : goals) v = Math.max(v, goal.cardValue(g, me, cardId));
        return v;
    }
}
