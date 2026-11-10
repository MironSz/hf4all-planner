package com.hf4all.game.bot;

/**
 * The one unit every goal measures in (BOT-KONCEPCJA-2, section 1): the VP-equivalent. A goal's {@link Goal#distance} is the
 * VP-equivalent still between the position and the goal done; the planner compares goals and actions only in this unit.
 * The exchange rates are {@code params.weights}:
 * <ul>
 *   <li>1 VP = {@code weights.vp};</li>
 *   <li>1 Turn (of ours) = {@code weights.turn};</li>
 *   <li>1 Aqua = {@code weights.aqua} while the purse is thin, less the fuller it is ({@link #aquas});</li>
 *   <li>a missing card = what getting it costs: the Turns it takes plus the Aquas it costs ({@link #card}).</li>
 * </ul>
 * Infinity stands for "unreachable"; the planner caps it at {@link #UNREACHABLE} when it subtracts distances.
 * <p>
 * An Aqua is worth less the more of them are free. At a free purse x (the Aquas less what the goals ask for) the next Aqua is worth
 * <pre>
 *   m(x) = 1                            x at most L
 *   m(x) = 1 - (1 - f) (x - L) / (H - L)    between
 *   m(x) = f                            x at least H
 * </pre>
 * ({@code aquas.low}, {@code aquas.high}, {@code aquas.floor}; L and H fall once the Home Bernal is anchored and income is steady),
 * and n Aquas are worth the integral of m over them ({@link #worth}). The floor stays above 0 so that a tie still goes to the cheaper way.
 * <p>
 * Change 176 (economy-01): money scores nothing at the end of the game, so over the last {@code aquas.fadeYears} years the free Aquas fade -
 * the integral above 0 is multiplied by
 * <pre>
 *   fade = endShare + (1 - endShare) x clamp(yearsLeft / fadeYears, 0, 1)
 * </pre>
 * ({@code aquas.endShare}), frozen with the purse of the Turn. A shortfall (a free purse below 0: the goals asked for more than is held) keeps its
 * full price, so the money a goal still waits for is raised as before. Loop games (26, bot-loop 8ac4803): 41 Aquas unspent per seat at Y84, 20 at Y72.
 */
public final class Currency {

    /** The VP-equivalent the planner uses for an infinite distance when it compares two positions. */
    public static final double UNREACHABLE = 1000;

    /** The free purse the prices of a Turn are read from, frozen so that spending inside a trial does not move them. */
    public record Purse(double free, double low, double high, double floor, double fade) {
        public Purse(double free, double low, double high, double floor) { this(free, low, high, floor, 1); }

        /** What {@code n} Aquas out of this purse are worth, in Aquas at full price. */
        double cost(double n) { return faded(free, low, high, floor, fade) - faded(free - n, low, high, floor, fade); }
    }

    /** Per thread (the tests run bots in parallel). Null outside a Turn: every Aqua at full price. */
    private static final ThreadLocal<Purse> PURSE = new ThreadLocal<>();

    private final BotParams.Weights w;
    private final BotParams.Aquas a;

    public Currency(BotParams params) {
        this.w = params.weights;
        this.a = params.aquas;
    }

    /** The purse of a seat with {@code free} Aquas free, its Home Bernal anchored or not (no endgame fade). */
    public static Purse purse(BotParams params, double free, boolean home) {
        return new Purse(free, params.aquas.low(home), params.aquas.high(home), params.aquas.floor);
    }

    /** The purse of a seat with {@code free} Aquas free and {@code yearsLeft} years of the game left (change 176: the endgame fade, {@link #fade}). */
    public static Purse purse(BotParams params, double free, boolean home, int yearsLeft) {
        return new Purse(free, params.aquas.low(home), params.aquas.high(home), params.aquas.floor, fade(params, yearsLeft));
    }

    /** Change 176: the share of its price a free Aqua keeps with {@code yearsLeft} years left. */
    public static double fade(BotParams params, int yearsLeft) {
        BotParams.Aquas a = params.aquas;
        if (a.fadeYears <= 0) return 1;
        double t = Math.max(0, Math.min(1, yearsLeft / (double) a.fadeYears));
        return a.endShare + (1 - a.endShare) * t;
    }

    /** The years of the game left in {@code g}. */
    public static int yearsLeft(com.hf4all.game.model.GameState g) { return g.config.cycles * 12 - g.year; }

    /** The prices read from {@code purse} from now on, in this thread; null thaws them. */
    public static void freeze(Purse purse) { PURSE.set(purse); }

    public static Purse frozen() { return PURSE.get(); }

    /** What {@code n} Aquas out of the frozen purse cost, as a share of their full price (for prices kept in Turns). */
    public static double frozenShare(double n) {
        Purse p = PURSE.get();
        return p == null || n <= 0 ? 1 : p.cost(n) / n;
    }

    public double vp(double n) { return n * w.vp; }

    public double turns(double n) { return n * w.turn; }

    /** A price: {@code n} Aquas spent out of the frozen purse. */
    public double aquas(double n) {
        Purse p = PURSE.get();
        return w.aqua * (p == null ? n : p.cost(n));
    }

    /** {@code n} Aquas at full price: what is short of a purse, whatever the purse holds, or a count that is not money at all. */
    public double fullAquas(double n) { return n * w.aqua; }

    /** The worth of a free purse of {@code x} Aquas: the integral of m from 0 (a debt below 0 counts in full), faded as the frozen purse is (change 176). */
    public double worth(double x, boolean home) {
        Purse p = PURSE.get();
        return w.aqua * faded(x, a.low(home), a.high(home), a.floor, p == null ? 1 : p.fade());
    }

    /** The integral with the endgame fade on the free part (above 0); a debt (below 0) at full price. */
    private static double faded(double x, double low, double high, double floor, double fade) {
        return x <= 0 ? x : fade * integral(x, low, high, floor);
    }

    private static double integral(double x, double low, double high, double floor) {
        if (x <= low) return x;
        double over = Math.min(x, high) - low;
        return low + over - (1 - floor) * over * over / (2 * Math.max(1, high - low)) + floor * Math.max(0, x - high);
    }

    /** A card still to get: the Turns and the Aquas it costs. */
    public double card(double turns, double aquas) { return turns(turns) + aquas(aquas); }

    /** A distance as the planner subtracts it: infinity becomes {@link #UNREACHABLE}. */
    public static double capped(double d) { return Double.isInfinite(d) || Double.isNaN(d) ? UNREACHABLE : Math.min(d, UNREACHABLE); }
}
