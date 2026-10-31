package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.model.GameState;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A capability goal of the DAG (BOT-KONCEPCJA-3, section 3, layer 2): a parameterized goal "this works" - a support chain, a
 * good rocket, a factory kit, a robonaut, a Bernal kit, a transport, the Crew home, a Glitch repair, isotopes. Its importance
 * comes from the boosts of the strategic goals; its distance is the VP-equivalent of what is still missing; it boosts the
 * leaves (and the capability goals below it in the order of section 1); it proposes nothing.
 */
public abstract class Capability implements Goal {

    protected final BotParams params;
    protected final Currency cur;
    private final String name;
    private final Map<String, String> args;
    protected GoalContext ctx;
    /** The boosts accepted in the position being scored. */
    protected List<Boost> incoming = List.of();

    protected Capability(String name, Map<String, String> args, BotParams params) {
        this.name = name;
        this.args = Map.copyOf(args);
        this.params = params;
        this.cur = new Currency(params);
    }

    /** A factory of a capability goal: its name, layer 2, its edges, the identity and the constructor. */
    static GoalFactory factory(String name, java.util.Set<String> to, Function<Map<String, String>, Map<String, String>> identity,
                               Function<Map<String, String>, Goal> create) {
        return new GoalFactory() {
            @Override public String name() { return name; }
            @Override public int layer() { return CAPABILITY; }
            @Override public java.util.Set<String> boostsTo() { return to; }
            @Override public Map<String, String> identity(Map<String, String> params) { return identity.apply(params); }
            @Override public Goal create(Map<String, String> params) { return create.apply(params); }
        };
    }

    @Override public String id() { return GoalId.of(name, args).toString(); }
    @Override public final String name() { return name; }
    @Override public final Map<String, String> params() { return args; }
    @Override public final int layer() { return CAPABILITY; }
    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }
    @Override public boolean active(GameState g, int me) { return true; }
    @Override public double importance(GameState g, int me) { return 0; }
    @Override public void receive(GameState g, int me, List<Boost> boosts) { incoming = List.copyOf(boosts); }

    /** An identity parameter, or {@code dflt}. */
    protected String arg(String key, String dflt) { return args.getOrDefault(key, dflt); }

    /** The first payload of this type among the boosts, or null. */
    protected <T> T payload(Class<T> type) {
        for (Boost b : incoming) if (type.isInstance(b.payload())) return type.cast(b.payload());
        return null;
    }

    /** A boost of {@code to[args]} by this goal: {@code strength} unless {@code dag.edges} names the edge. */
    protected Boost ask(String to, Map<String, String> args, Boost.Strength strength, String note) {
        String s = params.dag.edges == null ? null : params.dag.edges.get(name + "->" + to);
        return Boost.of(GoalId.of(this), to, args, s != null ? Boost.Strength.of(s) : strength, note);
    }

    /** Our Turn with no move or decision open. */
    protected static boolean ourTurn(GameState g, int me) { return g.current == me && g.move == null && g.pending == null; }
}
