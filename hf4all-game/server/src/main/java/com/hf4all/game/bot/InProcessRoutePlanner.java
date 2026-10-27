package com.hf4all.game.bot;

import com.hf4all.game.data.GameData;
import com.hf4all.planner.api.TraverseRequest;
import com.hf4all.planner.api.TraverseResponse;
import com.hf4all.planner.pathfinder.Pathfinder;

/**
 * The planner of this repository called in process ({@link Pathfinder#traverse} on the game's {@code SolarMap}), no
 * HTTP, no JSON. The search depth comes from the bot parameters: {@code planner.search.max.turns} is set once, before the
 * first search, unless the JVM already set it (the Pathfinder reads it in a static initializer).
 */
public final class InProcessRoutePlanner implements RoutePlanner {

    private static volatile boolean configured;

    private final int maxTurns;
    private long searches;
    private long millis;

    public InProcessRoutePlanner(BotParams params) { this.maxTurns = params.planner.maxTurns; }

    private void configure() {
        if (configured) return;
        synchronized (InProcessRoutePlanner.class) {
            if (configured) return;
            if (System.getProperty("planner.search.max.turns") == null) System.setProperty("planner.search.max.turns", String.valueOf(maxTurns));
            configured = true;
        }
    }

    /** The game's cycle position as the planner's year (years 1-4 blue, 5-8 yellow, 9-12 red). */
    static int plannerYear(int cyclePos) { return (((cyclePos % 12) + 12) % 12 + 2) % 12 + 1; }

    @Override public Routes routes(Query q) {
        configure();
        TraverseRequest req = new TraverseRequest(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), true, plannerYear(q.cyclePos()));
        long t0 = System.currentTimeMillis();
        TraverseResponse res = Pathfinder.traverse(GameData.get().map.solar(), req);
        millis += System.currentTimeMillis() - t0;
        searches++;
        return new Routes(q, res);
    }

    public long searches() { return searches; }
    public long millis() { return millis; }
}
