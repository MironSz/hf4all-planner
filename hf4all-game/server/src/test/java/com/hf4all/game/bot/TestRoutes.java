package com.hf4all.game.bot;

import java.util.List;

/** A route by hand, for the tests of other packages. */
public final class TestRoutes {

    private TestRoutes() {}

    /** One moving leg from {@code from} over {@code steps} (the last one its end), priced with the planner's worst Belt Roll {@code worstBelt}. */
    public static RoutePlan oneLeg(String from, List<String> steps, int worstBelt) {
        String to = steps.get(steps.size() - 1);
        return new RoutePlan(from, to, 1, 0, worstBelt, 1, 1, List.of(new RoutePlan.Leg(1, from, 0, false, 0, steps, to, 1, 0)));
    }
}
