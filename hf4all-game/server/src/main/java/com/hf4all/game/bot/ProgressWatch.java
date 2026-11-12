package com.hf4all.game.bot;

import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The progress watchdog of one seat (HUB-05, the progress class; the user, 2026-11-11: "the bot only buys water - it should do
 * anything that moves toward a better Rocket or more Factories"). It keeps a ledger of the seat's real Turns. A Turn made progress
 * when one of its actions served mainly goals outside {@link #NOT_PROGRESS} ({@link #servesProgress}) and either changed a
 * marker ({@link Marks}: a stack of ours moved, got, lost or turned a card, a Factory, Claim or Colony of ours came or went); a Turn of a
 * research (and no water) is neither progress nor maintenance (change 254); else it is maintenance: water (a refuel, FTs turned into Fuel), a Fundraise, a sale, a research to sell, a boost of spare
 * cards for room in the Hand. A maintenance Turn that also filled a stack's tank or FTs is a water Turn.
 * <pre>
 *   stalled = years left &gt; progress.minYearsLeft, the Home Bernal ours, no Aquas short of what the last plan asked for (no saving),
 *             and in the run of maintenance Turns since the last progress (W water Turns of L):
 *             W &gt;= progress.waterTurns and the last Turn bought no water   (the tank was filled and the ship did not go: g59, g36, g42)
 *          or L &gt;= progress.stallTurns                                     (water, Fundraise and sales for years: g32, g45, g59 Y70-Y84)
 * </pre>
 * A stalled seat's planner ({@link GoalPlanner#setStall}) adds, on the first planned Turn and until an action of that Turn made progress,
 * {@code min(progress.bonusCap, progress.bonus x k) x} the decision's largest importance to every candidate that would make progress (as
 * above) - in full when it moves or changes a stack whose tank the run filled, {@code progress.otherShare} of it otherwise; {@code k}
 * counts the stalled Turns, so the push grows until something moves. A tank filled for a flight that follows (g58 P0 Y47-Y49: three
 * refuels, then the trip) is progress by the flight and never stalls. The fuel credit itself is kept: the refuels of g59 and g36 were
 * needed for the trip home (the hub's sketch 1, a refuel scored only with the flight in the plan, would have left the Crew at the Factory
 * with an empty tank); what was missing was the trip.
 */
public final class ProgressWatch {

    /** The progress markers of a seat in a position, and the water in its stacks. */
    public record Marks(Map<String, String> stacks, Map<String, Integer> water, Set<String> sites) {

        public static Marks of(GameState g, int me) {
            Player p = g.players.get(me);
            Map<String, String> stacks = new TreeMap<>();
            Map<String, Integer> water = new TreeMap<>();
            for (String k : StateOps.STACKS) {
                Stack s = p.stacks.get(k);
                if (s == null) continue;
                List<String> cards = new ArrayList<>();
                for (CardInst c : s.cards) cards.add(c.crew != null ? "crew:" + c.crew : c.id + ":" + c.side);
                java.util.Collections.sort(cards);
                stacks.put(k, s.node + " " + cards);
                water.put(k, (s.fuel == null ? 0 : s.fuel.wet) + s.allFts());
            }
            Set<String> sites = new TreeSet<>();
            for (Map.Entry<String, Site> e : g.sites.entrySet()) {
                Site s = e.getValue();
                if (s.claim == null || s.claim != me) continue;
                sites.add(e.getKey() + (s.factory ? "F" : "") + (s.colony ? "C" : ""));
            }
            return new Marks(stacks, water, sites);
        }

        /** The stacks whose node or cards differ from {@code before} (gone or new ones too). */
        public Set<String> changedStacks(Marks before) {
            Set<String> out = new TreeSet<>();
            Set<String> keys = new TreeSet<>(stacks.keySet());
            keys.addAll(before.stacks.keySet());
            for (String k : keys) if (!java.util.Objects.equals(stacks.get(k), before.stacks.get(k))) out.add(k);
            return out;
        }

        /** Progress from {@code before} to this: a stack moved or changed, or our Sites changed. */
        public boolean progressedFrom(Marks before) { return !changedStacks(before).isEmpty() || !sites.equals(before.sites); }

        /** The stacks that hold more water (Fuel or FTs) than in {@code before}. */
        public Set<String> wateredFrom(Marks before) {
            Set<String> out = new TreeSet<>();
            for (Map.Entry<String, Integer> e : water.entrySet()) if (e.getValue() > before.water.getOrDefault(e.getKey(), Integer.MAX_VALUE)) out.add(e.getKey());
            return out;
        }
    }

    /**
     * What the planner of a stalled seat gets: the real Turn's start, the stacks the run watered, the bonus share for them and for the rest,
     * and the labels of the progress steps its last plan put off to later Turns ({@link #plannedLater}).
     */
    public record Stall(Marks start, Set<String> watered, double shipShare, double otherShare, Set<String> planned) {
        public Stall(Marks start, Set<String> watered, double shipShare, double otherShare) { this(start, watered, shipShare, otherShare, Set.of()); }
    }

    /** The goals whose gain does not make a candidate progress: the money, the Hand, the politics and the endgame (and the planner's own terms). */
    static final Set<String> NOT_PROGRESS = Set.of("aquas", "hand-hygiene", "cubes", "politics", "endgame", "risk", "route-switch", "stuck");

    private final BotParams.Progress params;
    private Marks start;
    private int run, water, firstYear, stalledTurns;
    private boolean lastWater;
    private final Set<String> watered = new TreeSet<>();

    public ProgressWatch(BotParams.Progress params) { this.params = params; }

    /** The real Turn of the seat begins in {@code g}. */
    public void turnStart(GameState g, int me) { start = Marks.of(g, me); }

    /**
     * Does a scored candidate serve mainly the goals outside {@link #NOT_PROGRESS} - at least half of its positive contributions theirs?
     * A spare card boosted for room in the Hand (hand-hygiene +0.075, good-rocket +0.004: g59 Y69) does not.
     */
    public static boolean servesProgress(GoalPlanner.Scored s) {
        double all = 0, progress = 0;
        for (Map.Entry<String, Double> e : s.contributions().entrySet()) {
            if (e.getValue() <= 0 || STALL_KEY.equals(e.getKey())) continue;
            all += e.getValue();
            if (!NOT_PROGRESS.contains(e.getKey())) progress += e.getValue();
        }
        return progress > 0 && progress >= 0.5 * all;
    }

    /** The planner's contribution key of the push itself (never counted as progress). */
    static final String STALL_KEY = "progress";

    /**
     * Would the candidate, which changed the markers from {@code from} to {@code after}, make progress? A research does not (change 254,
     * g67 P0 Y48: a research for a better rocket took the push and reset the ledger while the Rocket sat at its Factory with no Fuel for
     * eight more years): a card in the Hand moves nothing; it counts once it is boosted.
     */
    public static boolean progress(GoalPlanner.Scored s, Marks from, Marks after) {
        return servesProgress(s) && after.progressedFrom(from);
    }

    /**
     * Change 254 (HUB-05, g67-s73125 P0 Y42-Y56): the labels of the steps that serve progress ({@link #servesProgress}, no research) which
     * the seat's last plan put off to its later Turns - a stalled seat pulls them forward. g67: the Rocket at its isotope Factory, 1 Fuel,
     * refuelled 1 FT a Turn; every plan put the four refuels the trip home needed behind a sale, a Fundraise or a boost for room in the
     * Hand (each refuel alone +0.006, only the last one +0.14), so the trip receded Turn after Turn.
     */
    public static Set<String> plannedLater(GoalPlanner.Plan plan, int from) {
        Set<String> out = new TreeSet<>();
        if (plan == null) return out;
        for (int t = Math.max(0, from); t < plan.turns().size(); t++)
            for (GoalPlanner.Scored s : plan.turns().get(t).actions())
                if (Double.isFinite(s.score()) && !GoalPlanner.isResearch(s.action()) && servesProgress(s)) out.add(s.action().label());
        return out;
    }

    /** The real Turn ends in {@code g} (before the end of the Turn's Event Roll) after the actions {@code taken}: the ledger takes it in. */
    public void turnEnd(GameState g, int me, List<GoalPlanner.Scored> taken) {
        if (start == null) return;
        Marks end = Marks.of(g, me);
        boolean progress = false, research = false;
        for (GoalPlanner.Scored s : taken) {
            if (servesProgress(s) && end.progressedFrom(start)) progress = true;
            if (GoalPlanner.isResearch(s.action())) research = true;
        }
        if (!progress && research && end.wateredFrom(start).isEmpty()) { start = null; return; } // change 254: a research Turn is neither progress nor a stall Turn
        if (progress) {
            run = water = stalledTurns = 0;
            lastWater = false;
            watered.clear();
        } else {
            if (run == 0) firstYear = g.year;
            run++;
            Set<String> w = end.wateredFrom(start);
            lastWater = !w.isEmpty();
            if (lastWater) { water++; watered.addAll(w); }
        }
        start = null;
    }

    /** Is the seat stalled now (at the start of a real Turn in {@code g}; {@code saving}: short of the Aquas the last plan asked for)? */
    public boolean stalled(GameState g, int me, boolean saving) {
        if (Currency.yearsLeft(g) <= params.minYearsLeft || run == 0 || saving || !com.hf4all.game.engine.BernalStack.hasHome(g.players.get(me))) return false;
        return water >= params.waterTurns && !lastWater || run >= params.stallTurns;
    }

    /**
     * At the start of a real Turn: the stall for the planner when the seat is stalled (the stalled Turns counted on), else null; {@code why}
     * receives the decision-log note.
     */
    public Stall check(GameState g, int me, boolean saving, StringBuilder why) { return check(g, me, saving, Set.of(), why); }

    /** {@link #check} with the progress steps the last plan put off ({@link #plannedLater}), pulled forward by the push. */
    public Stall check(GameState g, int me, boolean saving, Set<String> planned, StringBuilder why) {
        if (!stalled(g, me, saving)) { stalledTurns = 0; return null; }
        stalledTurns++;
        double share = Math.min(params.bonusCap, params.bonus * stalledTurns);
        why.append(String.format(java.util.Locale.ROOT, "stalled since Y%d (%d Turns without progress, %d of them buying water%s; stalled Turn %d): progress gets +%.2f x the largest importance%s",
                firstYear, run, water, watered.isEmpty() ? "" : " for " + watered, stalledTurns, share,
                watered.isEmpty() ? "" : String.format(java.util.Locale.ROOT, " (%.2f for the rest)", share * params.otherShare)));
        if (!planned.isEmpty()) {
            List<String> some = new ArrayList<>(planned);
            why.append("; pulled forward from the last plan: ").append(some.size() <= 3 ? some : some.subList(0, 3) + " and " + (some.size() - 3) + " more");
        }
        return new Stall(start != null ? start : Marks.of(g, me), Set.copyOf(watered), share, watered.isEmpty() ? share : share * params.otherShare, Set.copyOf(planned));
    }

    /** The maintenance Turns since the last progress (for tests). */
    int run() { return run; }

    /** The water Turns among them (for tests). */
    int waterTurns() { return water; }
}
