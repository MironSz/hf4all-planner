package com.hf4all.game.bot;

import java.util.List;

/** A route by hand, for the tests of other packages. */
public final class TestRoutes {

    private TestRoutes() {}

    /** A route of {@code turns} Turns with these numbers and no real legs. */
    public static RoutePlan route(String from, String to, int turns, int hazards, int worstBelt, int fuelSpent) {
        return new RoutePlan(from, to, turns, hazards, worstBelt, fuelSpent, 0, List.of());
    }

    /** Two moving legs: {@code from} to {@code stop} with {@code stopFuel} left, then on to {@code end} with {@code endFuel} left (change 120). */
    public static RoutePlan twoLegs(String from, String stop, int stopFuel, String end, int endFuel) {
        return new RoutePlan(from, end, 2, 0, 0, 1, endFuel, List.of(new RoutePlan.Leg(1, from, 0, false, 0, List.of(stop), stop, stopFuel, 0),
                new RoutePlan.Leg(2, stop, 0, false, 0, List.of(end), end, endFuel, 0)));
    }

    /** {@link #twoLegs} with the route's own totals: {@code fuelSpent} spent in all, {@code endFuel} left (change 135). */
    public static RoutePlan twoLegs(String from, String stop, int stopFuel, String end, int endFuel, int fuelSpent) {
        return new RoutePlan(from, end, 2, 0, 0, fuelSpent, endFuel, List.of(new RoutePlan.Leg(1, from, 0, false, 0, List.of(stop), stop, stopFuel, 0),
                new RoutePlan.Leg(2, stop, 0, false, 0, List.of(end), end, endFuel, 0)));
    }

    /** One moving leg from {@code from} over {@code steps} (the last one its end), priced with the planner's worst Belt Roll {@code worstBelt}. */
    public static RoutePlan oneLeg(String from, List<String> steps, int worstBelt) {
        String to = steps.get(steps.size() - 1);
        return new RoutePlan(from, to, 1, 0, worstBelt, 1, 1, List.of(new RoutePlan.Leg(1, from, 0, false, 0, steps, to, 1, 0)));
    }
}
