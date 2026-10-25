package com.hf4all.game.engine;

import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Mobile;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Nanofacture (Modules 1 + 2, 1A7, a new Operation): with a promoted Freighter, an Anchored Bernal that is not a Home Bernal produces its own Mobile
 * Factory - the player decommissions an Operational robonaut, an Operational refinery and their supports (generators, reactors and every radiator)
 * of one of their stacks at the Bernal's Space (the Bernal Stack itself or a stack moved there) and places a small cube there. An Industrialist Colonist
 * Colocated with the Bernal may do it as its once-per-Turn free action (2C1c). Needs a free Factory cube (I7f).
 */
public final class Nanofacture {

    private Nanofacture() {}

    /** One Anchored Bernal and one of the player's stacks at its Space that could produce a Mobile Factory now. */
    public static final class Opt {
        public String bernal;
        public String node;
        public String key;
        public List<Integer> robos = new ArrayList<>();
        public List<Integer> refs = new ArrayList<>();
        /** An Industrialist is Colocated and has its free action left (2C1c). */
        public boolean free;
        public transient Cards.Analysis an;
    }

    /** Why nanofacture is not available to the player at all, or null. */
    public static String problem(GameState g, Player p) {
        if (!StateOps.hasModule(g, "m1") || !StateOps.hasModule(g, "m2")) return "Nanofacture needs both Module 1 and Module 2 (1A7).";
        if (MobileFactory.promotedCard(p) == null) return "Nanofacture needs a promoted Freighter (1A7).";
        if (Politics.cubesInUse(g, p.idx) >= Politics.CUBES) return Politics.active(g) ? "All 7 cubes (Factories, delegates, Sunspot Cube) are in use (I7f)." : "All 7 Factory cubes are in use (I7f).";
        return null;
    }

    public static List<Opt> options(GameState g) {
        Player p = g.players.get(g.current);
        List<Opt> out = new ArrayList<>();
        if (problem(g, p) != null) return out;
        for (String bk : BernalStack.KEYS) {
            Stack b = p.stacks.get(bk);
            if (!BernalStack.isAnchored(b) || BernalStack.isHomeOrbit(b.node)) continue;
            for (String k : StateOps.STACKS) {
                Stack s = p.stacks.get(k);
                if (s == null || k.equals("leo") || k.equals(FreighterStack.KEY) || !b.node.equals(StateOps.stackNode(p, k))) continue;
                Cards.Analysis an = Cards.analyze(Operations.forIndustrialization(s.cards), com.hf4all.game.data.GameData.get().map.zoneOf(b.node));
                Opt o = new Opt();
                o.bernal = bk;
                o.node = b.node;
                o.key = k;
                o.an = an;
                for (int i = 0; i < an.st.size(); i++) {
                    if (!Cards.operational(an, i)) continue;
                    if ("robonaut".equals(an.st.get(i).deck)) o.robos.add(i);
                    if ("refinery".equals(an.st.get(i).deck)) o.refs.add(i);
                }
                if (o.robos.isEmpty() || o.refs.isEmpty()) continue;
                o.free = Colonists.freeUnused(g, p, b.node, "industrialist") != null;
                out.add(o);
            }
        }
        return out;
    }

    /** The Operation (or an Industrialist's free action when {@code free}): decommission {@code robo}, {@code ref} and their supports in stack {@code key}, create a cube at the Bernal. */
    public static void nanofacture(GameState g, String bernalKey, String key, int robo, int ref, boolean free) {
        if (free) Actions.requireFree(g); else Operations.requireOp(g);
        Player p = g.players.get(g.current);
        String why = problem(g, p);
        check(why == null, why);
        Opt opt = null;
        for (Opt o : options(g)) if (o.bernal.equals(bernalKey) && o.key.equals(key)) { opt = o; break; }
        check(opt != null, "Nanofacture needs an Operational robonaut and refinery in your stack at an Anchored Bernal that is not your Home Bernal (1A7).");
        check(opt.robos.contains(robo) && opt.refs.contains(ref), "Pick an Operational robonaut and refinery.");
        Stack s = p.stacks.get(key);
        java.util.Set<Integer> idx = new java.util.TreeSet<>();
        idx.addAll(Cards.chain(opt.an, robo, null));
        idx.addAll(Cards.chain(opt.an, ref, null));
        for (int i = 0; i < opt.an.st.size(); i++) if ("radiator".equals(opt.an.st.get(i).deck)) idx.add(i); // their supports include the radiators
        idx.removeIf(i -> s.cards.get(i).crew != null || BernalStack.isBernalCard(s.cards.get(i)));
        if (free) Colonists.useFree(g, p, opt.node, "industrialist", "nanofacture");
        else Operations.done(g, "nanofacture");
        List<String> names = new ArrayList<>();
        List<Integer> order = new ArrayList<>(idx);
        for (int j = order.size() - 1; j >= 0; j--) {
            names.add(0, opt.an.st.get(order.get(j)).name);
            Actions.decommission(g, p.idx, key, order.get(j), Actions.Decom.of(false, false, "nanofacture"));
        }
        Mobile cube = MobileFactory.newEntry(g, p, opt.node);
        Dice.log(g, p.name + " nanofactures a Mobile Factory at the " + StateOps.STACK_NAME.get(bernalKey) + " Bernal (" + com.hf4all.game.data.GameData.get().map.name(opt.node) + "), decommissioning " + String.join(", ", names) + " (1A7).", p.idx, "good");
        StateOps.cleanupStacks(g, p);
    }
}
