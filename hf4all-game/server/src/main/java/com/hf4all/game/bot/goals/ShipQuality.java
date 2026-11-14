package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.planner.model.FuelStrip;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The ship quality Q (the user's formula of 2026-11-13, goodRocket.qModel): what flying a ship costs over the next {@code goodRocket.qHorizon}
 * years, in VP-equivalents (0 = the ideal ship, more = worse). Per flying Turn, with the cheapest pair of a cruise engine (net n_c, fuel f_c) and
 * a landing engine (n_l, f_l) of the ship:
 * <pre>
 *   time    = turn x (max(1, (B(t) - lam(t)) / n_c) - 1 + refills)        the extra Turns the move takes, the refuel stops
 *   water   = tank x tanks(dry, ceil((B(t) - lam(t)) x f_c + lam(t) x f_l))  from the real fuel strip; a full strip and a Turn per refill
 *   landing = lam(t) x qLandWeight x max(0, L(t) - n_l)                  a landing short of thrust
 *   Q(y)    = sum over t = y .. min(y + H, end) - 1 of fly(t) x (time + water + landing)
 * </pre>
 * B(t) = qBurnsStart + (qBurnsEnd - qBurnsStart) (t/end)^2 burns a flying Turn wants (3 early, 5 by Y42, 11 at the end), lam(t) = max(qLandEnd,
 * 1 - (1 - qLandEnd) t/end) the share of flying Turns that land, L(t) = qLandNetStart to Y{qLandRiseYear} then linear to qLandNetEnd at the end,
 * fly(t) = qFlyShare from Y12 (the first cycle's end), qFlyEarly before. The parts: [0] time + water (the cruise), [1] landing (the lander).
 */
public final class ShipQuality {
    private ShipQuality() {}

    /** One engine of a ship: its net thrust and fuel per Burn. */
    public record Engine(int net, double fuel) {}

    private static final Map<String, double[]> MEMO = new ConcurrentHashMap<>();

    /** Q's two parts for a ship of these engines at Dry Mass {@code dry}, evaluated from year {@code year} of a game of {@code end} years. */
    public static double[] parts(List<Engine> engines, int dry, int year, int end, BotParams.GoodRocket p) {
        if (engines.isEmpty()) engines = List.of(new Engine(1, GoodRocketGoal.NO_ENGINE_FUEL)); // no engine: a crawl
        StringBuilder k = new StringBuilder();
        for (Engine e : engines) k.append(e.net()).append('/').append(e.fuel()).append(',');
        String key = k.append(dry).append('@').append(year).append('/').append(end).append('#').append(System.identityHashCode(p)).toString();
        double[] hit = MEMO.get(key);
        if (hit != null) return hit;
        double cruise = 0, land = 0;
        int d = Math.max(FuelStrip.MIN_DRY_MASS, Math.min(FuelStrip.MAX_DRY_MASS, dry));
        for (int t = Math.max(0, year); t < Math.min(end, year + p.qHorizon); t++) {
            double fly = t >= 12 ? p.qFlyShare : p.qFlyEarly;
            double[] c = turn(engines, d, t, end, p);
            cruise += fly * c[0];
            land += fly * c[1];
        }
        // qPerTurn (the first test games, 2026-11-13): Q per flying Turn of the horizon - the same ranking, on the scale of the goals' other
        // distances and of the cost of getting a card (seed 11485 P1 Y12: the Crew's engine read 58.8 over 18 years against 6.8 before, and
        // cycling a deck six cards deep for the ship beat the kit's robonaut 0.82 to 0.10).
        if (p.qPerTurn) {
            double flying = 0;
            for (int t = Math.max(0, year); t < Math.min(end, year + p.qHorizon); t++) flying += t >= 12 ? p.qFlyShare : p.qFlyEarly;
            if (flying > 0) { cruise /= flying; land /= flying; }
        }
        double[] out = {cruise * p.qScale, land * p.qScale}; // SQ-04: goodRocket.qScale, the rocket goals' weight against the others
        if (MEMO.size() > 200_000) MEMO.clear();
        MEMO.put(key, out);
        return out;
    }

    /** The cheapest flying Turn of year {@code t}: {time + water, landing}. */
    public static double[] turn(List<Engine> engines, int d, int t, int end, BotParams.GoodRocket p) {
        double x = t / (double) Math.max(1, end);
        double burns = p.qBurnsStart + (p.qBurnsEnd - p.qBurnsStart) * x * x;
        double lam = Math.max(p.qLandEnd, 1 - (1 - p.qLandEnd) * x);
        double needNet = t <= p.qLandRiseYear ? p.qLandNetStart
                : p.qLandNetStart + (p.qLandNetEnd - p.qLandNetStart) * (t - p.qLandRiseYear) / (double) Math.max(1, end - p.qLandRiseYear);
        double tank = p.qTankAquas * p.qAqua + p.qTurn / Math.max(1, p.incomePerTurn);
        double[] best = null;
        for (Engine c : engines) {
            if (c.net() < 1) continue;
            for (Engine l : engines) {
                double cruiseBurns = Math.max(0, burns - lam);
                double time = Math.max(1.0, cruiseBurns / c.net()) - 1;
                int steps = (int) Math.ceil(cruiseBurns * c.fuel() + lam * l.fuel() - 1e-9);
                int[] tf = tanks(d, steps);
                double cruise = p.qTurn * (time + tf[1]) + tank * tf[0];
                double landing = lam * p.qLandWeight * Math.max(0, needNet - l.net());
                if (best == null || cruise + landing < best[0] + best[1]) best = new double[]{cruise, landing};
            }
        }
        return best == null ? new double[]{p.qTurn * 10, lam * p.qLandWeight * needNet} : best;
    }

    /** {water tanks, refills} for {@code steps} fuel steps from an empty strip at Dry Mass {@code d}; each refill a full strip. */
    static int[] tanks(int d, int steps) {
        int cap = FuelStrip.stepsBetween(d, FuelStrip.MAX_WET_MASS), t = 0, fills = 0;
        if (cap <= 0) return new int[]{0, steps > 0 ? 99 : 0};
        while (steps > cap) { steps -= cap; t += FuelStrip.MAX_WET_MASS - d; fills++; }
        int m = d;
        while (steps > 0 && m < FuelStrip.MAX_WET_MASS) { steps -= FuelStrip.stepsBetween(m, m + 1); m++; }
        return new int[]{t + (m - d), fills};
    }
}
