package com.hf4all.game.bot;

/** Builds the bot of one seat for {@link BotGame}: {@code Bot::new} for stage 1, a lambda with the goals for a {@link GoalBot}. */
@FunctionalInterface
public interface BotFactory {

    BotPlayer create(int seat, BotParams params, RoutePlanner routes, DecisionLog log);
}
