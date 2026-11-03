package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * A leaf of the goal DAG (BOT-KONCEPCJA-3, section 3, layer 3): a parameterized goal that proposes macro-actions of one kind
 * for the goals that boost it. Its own importance is 0 (only boosts raise it), its distance is trivial in its own terms and
 * its proposals carry the ids of the boosting goals ({@link MacroAction#serving}). The boosts of the position arrive through
 * {@link #receive}: the note of a boost is the label of the action it asks for, its payload the plan the booster computed.
 */
public abstract class Leaf implements Goal {

    protected final BotParams params;
    protected final Currency cur;
    private final String name;
    private final Map<String, String> args;
    protected GoalContext ctx;
    /** The boosts accepted in the position being scored. */
    protected List<Boost> incoming = List.of();

    protected Leaf(String name, Map<String, String> args, BotParams params) {
        this.name = name;
        this.args = Map.copyOf(args);
        this.params = params;
        this.cur = new Currency(params);
    }

    /** A factory of a leaf: its name, layer 3, no outgoing edges, the identity and the constructor. */
    static GoalFactory factory(String name, java.util.function.Function<Map<String, String>, Map<String, String>> identity,
                               java.util.function.Function<Map<String, String>, Goal> create) {
        return factory(name, Set.of(), identity, create);
    }

    /** A factory of a leaf with outgoing edges (to another leaf of the layer). */
    static GoalFactory factory(String name, Set<String> edges, java.util.function.Function<Map<String, String>, Map<String, String>> identity,
                               java.util.function.Function<Map<String, String>, Goal> create) {
        return new GoalFactory() {
            @Override public String name() { return name; }
            @Override public int layer() { return LEAF; }
            @Override public Set<String> boostsTo() { return edges; }
            @Override public Map<String, String> identity(Map<String, String> params) { return identity.apply(params); }
            @Override public Goal create(Map<String, String> params) { return create.apply(params); }
        };
    }

    @Override public final String id() { return GoalId.of(name, args).toString(); }
    @Override public final String name() { return name; }
    @Override public final Map<String, String> params() { return args; }
    @Override public final int layer() { return LEAF; }
    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }
    @Override public boolean active(GameState g, int me) { return true; }
    @Override public double importance(GameState g, int me) { return 0; }
    @Override public void receive(GameState g, int me, List<Boost> boosts) { incoming = List.copyOf(boosts); }

    /** An identity parameter, or {@code dflt}. */
    protected String arg(String key, String dflt) { return args.getOrDefault(key, dflt); }

    /** An integer parameter of the identity or, failing that, of the first boost that has it; {@code dflt} otherwise. */
    protected int intArg(String key, int dflt) {
        String v = args.get(key);
        if (v == null) for (Boost b : incoming) if (b.params().containsKey(key)) { v = b.params().get(key); break; }
        return v == null ? dflt : Integer.parseInt(v);
    }

    /** The first payload of this type among the boosts (the first source's plan), or null. */
    protected <T> T payload(Class<T> type) {
        for (Boost b : incoming) if (type.isInstance(b.payload())) return type.cast(b.payload());
        return null;
    }

    /** The label the first boost with a note asks for, else {@code dflt}. */
    protected String label(String dflt) {
        for (Boost b : incoming) if (b.note() != null && !b.note().isEmpty()) return b.note();
        return dflt;
    }

    /** The names of the goals that boosted this leaf in the position (their ids, for the bot's stuck detection). */
    protected Set<String> boosters() {
        Set<String> out = new LinkedHashSet<>();
        for (Boost b : incoming) out.add(b.from().toString());
        return out;
    }

    /** The action tagged with the goals it serves. */
    protected MacroAction tag(MacroAction a) { return a.serving(boosters()); }

    /** The actions tagged, at most {@code goals.maxProposals}. */
    protected List<MacroAction> tagAll(List<MacroAction> as) {
        List<MacroAction> out = new ArrayList<>();
        for (MacroAction a : as) if (out.size() < params.goals.maxProposals) out.add(tag(a));
        return out;
    }

    /** Our Turn with no move or decision open. */
    protected static boolean ourTurn(GameState g, int me) { return g.current == me && g.move == null && g.pending == null; }

    /** Our Turn with the Operation still free. */
    protected static boolean opFree(GameState g, int me) { return ourTurn(g, me) && g.turn.op == null; }

    /** A per-plan memo lookup ({@link GoalContext#memo()}; computed every time without a context). */
    @SuppressWarnings("unchecked")
    protected <T> T memo(Object key, BiFunction<GameState, Integer, T> f, GameState g, int me) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        if (m != null && m.containsKey(key)) return (T) m.get(key);
        T v = f.apply(g, me);
        if (m != null) m.put(key, v);
        return v;
    }

    @Override public String status(GameState g, int me) { return null; }
}
