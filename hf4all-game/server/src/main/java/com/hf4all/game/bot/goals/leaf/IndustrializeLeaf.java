package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Nanofacture;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Site;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A Factory, the leaf {@code industrialize[site=NODE]} (BOT-KONCEPCJA-3, section 3; I7): the industrialization at the Site with
 * the first robonaut / refinery pair whose support chains do not take the generator or reactor the stack's engine needs when
 * the Crew's own engine could not fly it home (v2's choice); the nanofacture of a Mobile Factory where the engine offers it
 * at the Site (1A7). A Colocated Industrialist (or the jellybots) makes either a free action (2C1c): the engine's option says
 * so, and it is proposed with the Operation used too.
 * <pre>
 *   distance = 0 with our Factory there, or with the industrialization possible; turns(1) while the kit waits for its transport
 * </pre>
 */
public final class IndustrializeLeaf extends Leaf {

    public static final String NAME = "industrialize";

    public IndustrializeLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new IndustrializeLeaf(p, params)); }

    private String site() { return arg("site", null); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        Site s = g.sites.get(p.get("site"));
        return s != null && s.factory && s.claim != null && s.claim == me;
    }

    /** An industrialization or nanofacture at the Site the engine would accept now (the Operation aside). */
    private record Option(Cmd cmd, boolean free, String what) {}

    private List<Option> options(GameState g, int me) {
        List<Option> out = new ArrayList<>();
        if (g.current != me) return out;
        Cmd c = industrializeCmd(g, me, site(), ctx);
        if (c != null) {
            Operations.IndustrializeOpt o = Operations.industrializeOptions(g).get(c.args().get(0).getAsInt());
            out.add(new Option(c, Boolean.TRUE.equals(o.free), "industrialize"));
        }
        for (Nanofacture.Opt o : Nanofacture.options(g)) {
            if (!o.node.equals(site())) continue;
            out.add(new Option(Cmd.of("ops.nanofacture", o.bernal, o.key, o.robos.get(0), o.refs.get(0), o.free), o.free, "nanofacture a Mobile Factory"));
            break;
        }
        return out;
    }

    /**
     * The industrialization at {@code node}: the option there and a robonaut / refinery pair (card indices in the stack) whose
     * support chains do not take the generator or reactor the stack's engine needs when no Crew aboard can fly it home; with no such
     * pair, the first one (the ship then waits for its way home at the Factory).
     */
    public static Cmd industrializeCmd(GameState g, int me, String node, GoalContext ctx) {
        if (g.move != null || node == null) return null;
        List<Operations.IndustrializeOpt> opts = Operations.industrializeOptions(g);
        for (int i = 0; i < opts.size(); i++) {
            Operations.IndustrializeOpt o = opts.get(i);
            if (!o.node.equals(node)) continue;
            Set<Integer> engineChain = new HashSet<>();
            com.hf4all.game.engine.StateOps.CrewLoc crew = RocketKit.crew(g, me);
            boolean crewFlies = crew != null && o.key.equals(crew.key()) && RocketKit.crewOnly(g, me, ctx) != null;
            if (!crewFlies) {
                Engines.Handle e = RocketKit.bestEngine(g, me, o.key, ctx);
                if (e != null) engineChain.addAll(Cards.chain(o.an, e.idx(), null));
            }
            for (int r : o.robos) for (int f : o.refs) {
                Set<Integer> used = new HashSet<>(Cards.chain(o.an, r, null));
                used.addAll(Cards.chain(o.an, f, null));
                boolean clash = false;
                for (int u : used) if (engineChain.contains(u) && !"radiator".equals(o.an.st.get(u).deck)) clash = true;
                if (!clash) return Cmd.of("ops.industrialize", i, r, f);
            }
            if (!crewFlies && !o.robos.isEmpty() && !o.refs.isEmpty()) return Cmd.of("ops.industrialize", i, o.robos.get(0), o.refs.get(0)); // the Factory is worth more than the ship that brought it
        }
        return null;
    }

    @Override public double distance(GameState g, int me) {
        return satisfies(g, me, params()) || !options(g, me).isEmpty() ? 0 : cur.turns(1);
    }

    @Override public String status(GameState g, int me) { return "a Factory on " + site() + (options(g, me).isEmpty() ? ": not possible yet" : ": possible"); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!ourTurn(g, me) || satisfies(g, me, params())) return out;
        String name = GameData.get().map.name(site());
        for (Option o : options(g, me)) {
            if (!o.free() && g.turn.op != null) continue;
            String label = "industrialize".equals(o.what()) ? label(o.what() + " " + name) : o.what() + " at " + name;
            out.add(MacroAction.of(label + (o.free() ? " (a free action)" : ""), this, o.cmd()));
        }
        return tagAll(out);
    }
}
