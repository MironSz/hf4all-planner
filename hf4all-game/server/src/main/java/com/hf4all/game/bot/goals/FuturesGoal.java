package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.FutureAttemptLeaf;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;

/**
 * Futures (1D): the Purple-Side Future cards in our stacks, attempted by an Epic Hazard Operation (FINAO always) for their VP.
 *
 * <p><b>Ready Futures</b> (unchanged): a Future the engine reports ready ({@code Futures.views}: {@code ok}) is attempted;
 * importance {@code futures.priority x printed VP x} a factor rising from 0 at {@code futures.startYear} to 1 when 12 years are left.
 *
 * <p><b>Planning</b> (Q3, docs/BOT-FUTURES-PLAN.md): only from {@code futures.fromYear} (50) and with an Operational GW / TW of ours
 * ({@code futures.needsGw}; the user's rules of 2026-12-20). Then the goal picks a <b>target</b>: the Future card of ours with a
 * {@link FutureRecipes recipe} worth most whose Lab requirement can still be met - such a Lab exists, a Bernal with the right Dirtside is
 * anchored, or the second Bernal's anchorages ({@link DirtsideBernalGoal#anchorages}) offer one (their order takes the pull,
 * {@link #anchorageWant}). Its distance is {@code vp(VP x the Lab's share still open) + turns(1)} for the attempt; importance
 * {@code futures.priority x VP}. Casus Belli Futures are targets only with {@code futures.casusBelli}.
 */
public final class FuturesGoal implements Goal {

    public static final String ID = "futures";

    private final BotParams params;
    private final Currency cur;

    public FuturesGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 1 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return STRATEGIC; }

    /** The Future views of player {@code me} (the engine's view is for the current player: a copy when needed); empty without Futures. */
    public static List<Futures.View> views(GameState g, int me) {
        if (!Futures.enabled(g)) return List.of();
        GameState c = g.current == me && g.move == null && g.pending == null ? g : Sim.asCurrent(g, me);
        List<Futures.View> v = Futures.views(c);
        return v == null ? List.of() : v;
    }

    /** The user's gates of 2026-12-20: Futures are planned for only from {@code futures.fromYear} and with an Operational GW / TW of ours. */
    public static boolean planning(GameState g, int me, BotParams params) {
        if (!Futures.enabled(g) || g.year < params.futures.fromYear) return false;
        return !params.futures.needsGw || GwRocketGoal.operational(g, me);
    }

    /** A target Future: the held card, its recipe, the Lab's share still open (0..1). */
    public record Target(FutureRecipes.Held held, double labLeft) {
        public int vp() { return held.def().vp(); }
    }

    /** The targetable Futures (recipe, not Casus Belli unless allowed), with the Lab's share still open; empty outside the gates. */
    static List<Target> candidates(GameState g, int me, BotParams params) {
        List<Target> out = new ArrayList<>();
        if (!planning(g, me, params)) return out;
        for (FutureRecipes.Held h : FutureRecipes.held(g, me)) {
            FutureRecipes.Recipe r = h.recipe();
            if (r == null || (r.casus() && !params.futures.casusBelli)) continue;
            if (!labOnly(r)) continue; // Q3: the Lab Futures; the card's trip to the Lab (Freighters, Uplift) comes with Q4
            FutureRecipes.Need lab = r.lab();
            double left = 0;
            if (lab != null) {
                int stage = FutureRecipes.labStage(g, me, lab.dirtside());
                left = stage == 0 ? 0 : stage == 1 ? params.futures.anchoredShare : 1;
            }
            out.add(new Target(h, left));
        }
        return out;
    }

    /** A recipe whose only requirement is the Lab (Protium Fusion, Mass Beam, Aerostat). */
    static boolean labOnly(FutureRecipes.Recipe r) {
        for (FutureRecipes.Need n : r.needs()) if (n.kind() != FutureRecipes.Kind.LAB_DIRTSIDE) return false;
        return r.lab() != null;
    }

    /** The target: the candidate worth most whose Lab can still come (now, or by an anchorage the second Bernal is offered); null. */
    public Target target(GameState g, int me) {
        Target best = null;
        List<Target> cs = candidates(g, me, params);
        if (cs.isEmpty()) return null;
        List<DirtsideBernalGoal.Anchorage> ancs = null;
        java.util.Set<String> ready = null;
        for (Target t : cs) {
            if (t.labLeft() <= 0) {
                // The Lab is there; the engine still says not ready (no Human at the card, the card not Operational): no target until Q4
                // brings a Human to the card - before, the goal stood at turns(1) with nothing to boost (FuturesScenarioTest)
                if (ready == null) {
                    ready = new java.util.HashSet<>();
                    for (Futures.View v : views(g, me)) if (v.ok && !v.done) ready.add(v.key + ":" + v.idx);
                }
                if (!ready.contains(t.held().key() + ":" + t.held().idx())) continue;
            }
            if (t.labLeft() >= 1) {
                if (ancs == null) ancs = new DirtsideBernalGoal(params).anchorages(g, me);
                FutureRecipes.Need lab = t.held().recipe().lab();
                boolean offered = false;
                for (DirtsideBernalGoal.Anchorage a : ancs) if (FutureRecipes.anyMatch(a.dirtsides(), lab.dirtside())) { offered = true; break; }
                if (!offered) continue;
            }
            if (best == null || t.vp() > best.vp() || (t.vp() == best.vp() && t.labLeft() < best.labLeft())) best = t;
        }
        return best;
    }

    /**
     * The anchorage pull: the VP of the {@link #candidates} (inside the gates) whose Lab is still missing and whose Dirtside {@code dirtsides}
     * would give. {@link DirtsideBernalGoal#anchorages} adds {@code futures.anchorageBonus x VP / 10} to the anchorage's hydration in its order.
     */
    public static double anchorageWant(List<Target> candidates, List<String> dirtsides) {
        if (dirtsides.isEmpty()) return 0;
        double vp = 0;
        for (Target t : candidates) {
            if (t.labLeft() <= 0) continue;
            FutureRecipes.Need lab = t.held().recipe().lab();
            if (lab != null && FutureRecipes.anyMatch(dirtsides, lab.dirtside())) vp = Math.max(vp, t.vp());
        }
        return vp;
    }

    @Override public boolean active(GameState g, int me) {
        for (Futures.View v : views(g, me)) if (!v.done) return true;
        return false;
    }

    @Override public double importance(GameState g, int me) {
        int vp = 0;
        for (Futures.View v : views(g, me)) if (!v.done) vp = Math.max(vp, v.vp);
        int last = g.config.cycles * 12 - 12;
        double f = (g.year - params.futures.startYear) / (double) Math.max(1, last - params.futures.startYear);
        double ready = params.futures.priority * vp * Math.max(0, Math.min(1, f));
        Target t = target(g, me);
        return t == null ? ready : Math.max(ready, params.futures.priority * t.vp());
    }

    @Override public double distance(GameState g, int me) {
        boolean pending = false;
        for (Futures.View v : views(g, me)) {
            if (v.done) continue;
            pending = true;
            if (v.ok) return cur.turns(1);
        }
        if (!pending) return 0;
        Target t = target(g, me);
        return t == null ? Currency.UNREACHABLE : cur.vp(t.vp() * t.labLeft()) + cur.turns(1);
    }

    @Override public String status(GameState g, int me) {
        List<String> out = new ArrayList<>();
        for (Futures.View v : views(g, me)) if (!v.done) out.add(v.title + (v.ok ? " (ready)" : ""));
        if (out.isEmpty()) return null;
        Target t = target(g, me);
        return "Futures " + out + (t == null ? "" : String.format(java.util.Locale.ROOT, ", target %s (%d VP, Lab open %.1f)", t.held().def().title(), t.vp(), t.labLeft()));
    }

    /** The Epic Hazard of a ready Future with FINAO, when the Operation is free and the purse pays it. */
    @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(FutureAttemptLeaf.NAME); }

    /** The attempt of every Future the engine reports ready ({@code future-attempt[future=KEY:IDX]}). */
    @Override public List<com.hf4all.game.bot.Boost> boosts(GameState g, int me, GoalContext c) {
        List<com.hf4all.game.bot.Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        for (Futures.View v : views(g, me)) {
            if (v.done || !v.ok || v.units == null || v.units.isEmpty()) continue;
            out.add(Asks.to(this, params, FutureAttemptLeaf.NAME, java.util.Map.of("future", v.key + ":" + v.idx), "attempt the " + v.title + " (Epic Hazard, FINAO)"));
        }
        return out;
    }
}
