package com.hf4all.game.bot;

import com.hf4all.game.api.Rpc;
import com.hf4all.game.engine.RuleError;
import com.hf4all.game.model.GameState;

import java.util.List;
import java.util.Map;

/**
 * A goal's proposal (BOT-KONCEPCJA-2, section 2): one or more commands that belong together (an Operation, a flight leg,
 * a few free actions), run against a {@link GameOps} - the dry {@link Simulator} while planning, the real channel when the
 * plan is executed. {@code evidence} is merged into every command's evidence for the {@link Invariants} (the routed
 * contract behind a bid).
 */
public final class MacroAction {

    /** Sends the commands; may read the state between them. Returns whether anything was done. */
    @FunctionalInterface
    public interface Executor { boolean run(GameOps ops); }

    /** Is the action still possible in this position? null = yes, else the reason (a stored plan is dropped on it). */
    @FunctionalInterface
    public interface Validity { String check(GameState g, int me); }

    /** The always-present candidate "do nothing more this Turn": score 0, runs nothing. */
    public static final MacroAction NOTHING = new MacroAction("nothing", null, ops -> false, null, null);

    private final String label;
    private final Goal source;
    private final Executor run;
    private final Validity validity;
    private final Map<String, Object> evidence;
    private final java.util.Set<String> serves;

    public MacroAction(String label, Goal source, Executor run, Validity validity, Map<String, Object> evidence) {
        this(label, source, run, validity, evidence, java.util.Set.of());
    }

    private MacroAction(String label, Goal source, Executor run, Validity validity, Map<String, Object> evidence, java.util.Set<String> serves) {
        this.label = label;
        this.source = source;
        this.run = run;
        this.validity = validity;
        this.evidence = evidence;
        this.serves = serves;
    }

    /**
     * The same action proposed by a leaf on behalf of the goals that boosted it ({@code ids}): the bot's stuck detection, the
     * continuation and the stuck write-off bonus count it for them too.
     */
    public MacroAction serving(java.util.Collection<String> ids) {
        java.util.Set<String> s = new java.util.LinkedHashSet<>(serves);
        s.addAll(ids);
        return new MacroAction(label, source, run, validity, evidence, java.util.Collections.unmodifiableSet(s));
    }

    /** The ids of the goals the action works for: its source and the goals it serves ({@link #serving}). */
    public java.util.Set<String> servedIds() {
        java.util.Set<String> s = new java.util.LinkedHashSet<>();
        if (source != null) s.add(source.id());
        s.addAll(serves);
        return s;
    }

    /**
     * The common case: one command. Valid while a dry run accepts it on a simulation copy of the position (simulated dice:
     * the check never reads the real RNG).
     */
    public static MacroAction of(String label, Goal goal, Cmd c) {
        return new MacroAction(label, goal, ops -> ops.exec(c), (g, me) -> dryRefusal(g, me, c), c.evidence());
    }

    /** One command sent by {@code run} (which may set up the simulation around it); valid while a dry run accepts the command. */
    public static MacroAction of(String label, Goal goal, Cmd c, Executor run) {
        return new MacroAction(label, goal, run, (g, me) -> dryRefusal(g, me, c), c.evidence());
    }

    /**
     * Commands run one after another, each built from the position its predecessors left (an index that shifts). Valid while a dry run
     * of the whole sequence passes on a simulation copy.
     */
    public static MacroAction ofSteps(String label, Goal goal, List<java.util.function.Function<GameState, Cmd>> steps) {
        return new MacroAction(label, goal, ops -> {
            for (java.util.function.Function<GameState, Cmd> s : steps) {
                Cmd c = s.apply(ops.state());
                if (c == null || !ops.exec(c)) return false;
            }
            return true;
        }, (g, me) -> {
            GameState cp = Simulator.copyFor(g, me);
            for (java.util.function.Function<GameState, Cmd> s : steps) {
                Cmd c = s.apply(cp);
                if (c == null) return "the step has nothing to act on";
                try {
                    Rpc.call(cp, c.cmd(), c.args());
                } catch (RuleError e) {
                    return e.getMessage();
                } catch (RuntimeException e) {
                    return e.getClass().getSimpleName() + ": " + e.getMessage();
                }
            }
            return null;
        }, null);
    }

    /** Why the engine refuses the command on a simulation copy of the game, or null when it accepts it. */
    static String dryRefusal(GameState g, int me, Cmd c) {
        GameState cp = Simulator.copyFor(g, me);
        try {
            Rpc.call(cp, c.cmd(), c.args());
            return null;
        } catch (RuleError e) {
            return e.getMessage();
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    public String label() { return label; }

    /** The goal that proposed it (null for {@link #NOTHING}). */
    public Goal source() { return source; }

    public Map<String, Object> evidence() { return evidence; }

    public boolean isNothing() { return this == NOTHING; }

    /** Run it: the evidence is attached to every command it sends. */
    public boolean run(GameOps ops) {
        if (evidence == null || evidence.isEmpty()) return run.run(ops);
        return run.run(new GameOps() {
            @Override public com.hf4all.game.model.GameState state() { return ops.state(); }
            @Override public int me() { return ops.me(); }
            @Override public String lastRefusal() { return ops.lastRefusal(); }
            @Override public void refuse(String why) { ops.refuse(why); }
            @Override public boolean exec(Cmd c) {
                Cmd withEv = c;
                for (Map.Entry<String, Object> e : evidence.entrySet()) if (c.evidence() == null || !c.evidence().containsKey(e.getKey())) withEv = withEv.withEvidence(e.getKey(), e.getValue());
                return ops.exec(withEv);
            }
        });
    }

    /** null when the action is possible in {@code g} (no check given: always), else the reason. */
    public String invalid(GameState g, int me) { return validity == null ? null : validity.check(g, me); }

    @Override public String toString() { return label; }
}
