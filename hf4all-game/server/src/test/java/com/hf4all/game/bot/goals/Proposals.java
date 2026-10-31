package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.model.GameState;

import java.util.List;

/** The proposals a goal brings about in a position: its own and those of the leaves it boosts (the leaves registered on demand). */
final class Proposals {

    private Proposals() {}

    static List<MacroAction> of(Goal goal, GameState g, int me, GoalContext ctx) {
        GoalPlanner planner = ctx.planner();
        if (!planner.registry().knows(FlightLeaf.NAME)) Goals.registerFactories(planner, ctx.params());
        return planner.proposals(g, me, List.of(goal));
    }
}
