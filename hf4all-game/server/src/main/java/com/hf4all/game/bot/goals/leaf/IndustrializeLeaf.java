package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Nanofacture;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A Factory, the leaf {@code industrialize[site=NODE]} (BOT-KONCEPCJA-3, section 3; I7): the industrialization at the Site with
 * the first robonaut / refinery pair (and providers) whose support chains leave a thruster of the stack supported (change 262; before,
 * only when the Crew's own engine could not fly it home, v2's choice); the nanofacture of a Mobile Factory where the engine offers it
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
     * The industrialization at {@code node}: the option there and a robonaut / refinery pair (card indices in the stack) whose support chains
     * leave a thruster of the stack supported (change 262, HUB-06): the automatic providers first, then the pair's slots moved off the
     * thrusters' chains onto another provider aboard (J1c, the {@code choice} of {@code ops.industrialize}), read on the stack with the
     * decommissioned cards gone (a radiator stays, I7). Before, the engine's chain was spared only when no Crew aboard could fly home, and
     * only by the pair, never by its providers: expansion's Y54 kit at Himalia took the Rocket's Rubbia Thin Film Fission Hohlraum while
     * another reactor could have served. With no such pair, the first one (the Factory is worth more than the ship that brought it).
     */
    public static Cmd industrializeCmd(GameState g, int me, String node, GoalContext ctx) {
        if (g.move != null || node == null) return null;
        List<Operations.IndustrializeOpt> opts = Operations.industrializeOptions(g);
        for (int i = 0; i < opts.size(); i++) {
            Operations.IndustrializeOpt o = opts.get(i);
            if (!o.node.equals(node) || o.robos.isEmpty() || o.refs.isEmpty()) continue;
            Stack s = g.players.get(me).stacks.get(o.key);
            List<Integer> thrusters = thrusters(o.an, s);
            int gw = supportedGw(o.an, s); // change 311 (HUB-16): a working GW/TW keeps its supports too
            // GT-03: "keeps" by what the GW lacks, its Therms too (a radiator that runs on the generator the pair takes)
            boolean byLack = ctx != null && ctx.params().factoryNetwork.kitKeepsGw;
            if (thrusters.isEmpty() && gw < 0) return Cmd.of("ops.industrialize", i, o.robos.get(0), o.refs.get(0));
            Set<Integer> engine = new HashSet<>();
            for (int t : thrusters) for (int j : Cards.chain(o.an, t, null)) if (j != t) engine.add(j);
            if (gw >= 0) for (int j : Cards.chain(o.an, gw, null)) if (j != gw) engine.add(j);
            if (gw >= 0 && byLack) { // GT-03: and what its radiators run on
                Set<Integer> kept = com.hf4all.game.bot.goals.FactoryKitGoal.gwKept(g, me);
                for (int j = 0; j < s.cards.size(); j++) if (s.cards.get(j).uid != null && kept.contains(s.cards.get(j).uid)) engine.add(j);
            }
            // SQ-06 (ship-upgrade-review-01, p. 9): first a pair that leaves the ship's Black-Sides aboard as well (q5 Y48 P0: the Black-Side
            // Thermo-Photovoltaic, made in Y33, went with the robonaut's chain back to the Hand on its White-Side; 0 Black-Sides aboard from Y54).
            Set<Integer> blacks = new HashSet<>();
            for (int j = 0; j < s.cards.size(); j++) {
                com.hf4all.game.model.CardInst c = s.cards.get(j);
                String deck = c.id == null ? null : GameData.get().cards.deckOf(c.id);
                if (c.crew == null && "b".equals(c.side) && ("thruster".equals(deck) || "generator".equals(deck) || "reactor".equals(deck) || "radiator".equals(deck))) blacks.add(j);
            }
            for (int pass = blacks.isEmpty() ? 1 : 0; pass < 2; pass++)
                for (int r : o.robos) for (int f : o.refs) {
                    Map<String, Integer> choice = new java.util.LinkedHashMap<>();
                    Set<Integer> keep = new HashSet<>(engine);
                    if (pass == 0) keep.addAll(blacks);
                    for (int round = 0; round < 4; round++) {
                        Set<Integer> used = used(o.an, r, f, choice);
                        boolean spared = pass == 1 || java.util.Collections.disjoint(used, blacks);
                        if (spared && (thrusters.isEmpty() || keepsThrust(o, s, used)) && (gw < 0 || (byLack ? keepsGwWorking(o, s, used) : keepsGw(o, s, used)))) return choice.isEmpty() ? Cmd.of("ops.industrialize", i, r, f) : Cmd.of("ops.industrialize", i, r, f, choice);
                        if (!apart(o.an, r, f, keep, choice)) break;
                    }
                }
            return Cmd.of("ops.industrialize", i, o.robos.get(0), o.refs.get(0)); // the Factory is worth more than the ship that brought it
        }
        return null;
    }

    /** The stack's thrusters (no Crew) supported now. */
    private static List<Integer> thrusters(Cards.Analysis an, Stack s) {
        List<Integer> out = new ArrayList<>();
        if (s == null) return out;
        for (int i = 0; i < an.st.size() && i < s.cards.size(); i++)
            if (an.supported[i] && s.cards.get(i).crew == null && "thruster".equals(an.st.get(i).deck)) out.add(i);
        return out;
    }

    /** The cards the industrialization decommissions with {@code choice}: the robonaut's and the refinery's chains, no radiator (I7). */
    private static Set<Integer> used(Cards.Analysis an, int r, int f, Map<String, Integer> choice) {
        Set<Integer> out = new HashSet<>(Cards.chainSlots(an, r, null, choice).chain);
        out.addAll(Cards.chainSlots(an, f, null, choice).chain);
        out.removeIf(j -> "radiator".equals(an.st.get(j).deck));
        return out;
    }

    /** Is a thruster of the stack still supported with the {@code used} cards gone (the stack's zone)? */
    private static boolean keepsThrust(Operations.IndustrializeOpt o, Stack s, Set<Integer> used) {
        List<CardInst> rest = new ArrayList<>();
        for (int j = 0; j < s.cards.size(); j++) if (!used.contains(j) || s.cards.get(j).crew != null) rest.add(s.cards.get(j));
        Stack after = new Stack();
        after.cards = rest;
        return !thrusters(Cards.analyze(rest, GameData.get().map.zoneOf(o.node)), after).isEmpty();
    }

    /** The stack's GW/TW (no Crew) supported now, or -1. */
    private static int supportedGw(Cards.Analysis an, Stack s) {
        if (s == null) return -1;
        for (int i = 0; i < an.st.size() && i < s.cards.size(); i++)
            if (an.supported[i] && s.cards.get(i).crew == null && "gw".equals(an.st.get(i).deck)) return i;
        return -1;
    }

    /**
     * Change 311 (gw-tw-15, HUB-16; the user's rule: a working TW is worth at least 10 VP): is the stack's GW/TW still supported with the {@code used}
     * cards gone? Change 262 kept "a thruster" supported - the thruster deck only. Seed 75837 (loop g98) P0 Y73 at Enceladus #660: the industrialization
     * took the Black-Side Superconducting Adductor, the TW Solem Medusa Tugged Orion's generator, for the robonaut; the TW stood non-Operational to Y84.
     */
    private static boolean keepsGw(Operations.IndustrializeOpt o, Stack s, Set<Integer> used) {
        List<CardInst> rest = new ArrayList<>();
        for (int j = 0; j < s.cards.size(); j++) if (!used.contains(j) || s.cards.get(j).crew != null) rest.add(s.cards.get(j));
        Stack after = new Stack();
        after.cards = rest;
        return supportedGw(Cards.analyze(rest, GameData.get().map.zoneOf(o.node)), after) >= 0;
    }

    /**
     * GT-03: with the {@code used} cards gone the stack's GW/TW lacks no more than now ({@code GwRocketGoal.lack}: its supports and its
     * Therms). {@link #keepsGw} asked only for a supported GW: r3-s73047 P1's plan to Karin C took the Cascade Photovoltaic that runs the
     * Magnetocaloric Refrigerator - the Amat-catalyzed Fission-fusion still "supported", 2 Therms short.
     */
    private static boolean keepsGwWorking(Operations.IndustrializeOpt o, Stack s, Set<Integer> used) {
        String zone = GameData.get().map.zoneOf(o.node);
        List<CardInst> rest = new ArrayList<>();
        for (int j = 0; j < s.cards.size(); j++) if (!used.contains(j) || s.cards.get(j).crew != null) rest.add(s.cards.get(j));
        return com.hf4all.game.bot.goals.GwRocketGoal.lack(rest, zone) <= com.hf4all.game.bot.goals.GwRocketGoal.lack(s.cards, zone);
    }

    /** Moves the first slot of the pair's chains that takes an engine card onto another provider aboard; false when none can move. */
    private static boolean apart(Cards.Analysis an, int r, int f, Set<Integer> engine, Map<String, Integer> choice) {
        for (int k : List.of(r, f))
            for (Cards.Slot sl : Cards.chainSlots(an, k, null, choice).slots) {
                if (sl.pick < 0 || !engine.contains(sl.pick) || choice.containsKey(sl.key)) continue;
                for (int alt : sl.options) if (!engine.contains(alt)) { choice.put(sl.key, alt); return true; }
            }
        return false;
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
