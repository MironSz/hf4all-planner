package com.hf4all.game.bot;

import java.util.List;

/**
 * The bot kinds a server game may seat ({@code players[i].bot} of {@code POST /api/games}): {@code "goal"} is the current
 * version-2 {@link GoalBot}, {@code "stage1"} the stage-1 {@link Bot}. Every bot plays with {@link BotParams#defaults()} and
 * its own in-process route planner.
 */
public final class BotKinds {

    public static final String GOAL = "goal";
    public static final String STAGE1 = "stage1";
    public static final String HYBRID = "hybrid";
    public static final String PORTFOLIO = "portfolio";

    private BotKinds() {}

    public static List<String> all() { return List.of(PORTFOLIO, GOAL, STAGE1, HYBRID); }

    public static boolean known(String kind) { return kind != null && all().contains(kind); }

    /** The bot of {@code kind} for {@code seat}; IllegalArgumentException for an unknown kind. */
    public static BotPlayer create(String kind, int seat, BotParams params, DecisionLog log) {
        RoutePlanner routes = new InProcessRoutePlanner(params);
        return switch (kind == null ? "" : kind) {
            case PORTFOLIO -> new com.hf4all.game.bot.portfolio.PortfolioBot(seat, params, routes, log);
            case GOAL -> new GoalBot(seat, params, routes, log);
            case STAGE1 -> new Bot(seat, params, routes, log);
            case HYBRID -> new HybridBot(seat, params, routes, log);
            default -> throw new IllegalArgumentException("Unknown bot kind \"" + kind + "\" (known: " + all() + ").");
        };
    }
}
