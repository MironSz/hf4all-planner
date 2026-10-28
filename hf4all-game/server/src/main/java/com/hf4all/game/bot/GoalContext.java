package com.hf4all.game.bot;

/** What a goal may use to propose: the goal planner, the parameters, the currency, the route planner, the contract evaluator and the log. */
public record GoalContext(GoalPlanner planner, BotParams params, Currency currency, RoutePlanner routes, ContractEvaluator evaluator, DecisionLog log) {

    /** At most this many proposals per goal. */
    public int maxProposals() { return params.goals.maxProposals; }
}
