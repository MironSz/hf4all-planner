package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * A hand-over between two stacks of ours on one Space, the leaf {@code transfer[from=KEY, to=KEY, cards=UID,UID,...]}
 * (BOT-KONCEPCJA-3, section 3; a free action, G1): the cards with these uids move from stack {@code from} into stack {@code to}
 * - a ferried support handed to its Bernal, the Home Bernal's supports into the second Bernal, the second Bernal loaded into the Rocket
 * and unloaded into a free Bernal Figure at its anchorage (that creates the Bernal Stack, 2B1). Its distance is 0: the booster's
 * distance scores the hand-over.
 */
public final class TransferLeaf extends Leaf {

    public static final String NAME = "transfer";

    public TransferLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new TransferLeaf(p, params)); }

    /** The transfer parameters. */
    public static Map<String, String> args(String from, String to, List<Integer> uids) {
        List<String> s = new ArrayList<>();
        for (Integer u : uids) s.add(String.valueOf(u));
        return Map.of("from", from, "to", to, "cards", String.join(",", s));
    }

    /** Change 170: {@link #args} plus every FT of the stack {@code from}, water and isotope (the lean carrier's parking, DirtsideBernalGoal). */
    public static Map<String, String> argsWithAllFts(String from, String to, List<Integer> uids) {
        Map<String, String> m = new java.util.HashMap<>(args(from, to, uids));
        m.put("fts", "all");
        return Map.copyOf(m);
    }

    private boolean allFts() { return "all".equals(arg("fts", "")); }

    /** The FTs still to move (water, isotope): all of the stack's with {@code fts=all}, else none. */
    private int[] fts(GameState g, int me) {
        Stack s = g.players.get(me).stacks.get(arg("from", null));
        return !allFts() || s == null ? new int[] {0, 0} : new int[] {s.ftsOr0(), s.isoFtsOr0()};
    }

    private List<Integer> uids() {
        List<Integer> out = new ArrayList<>();
        for (String s : Arrays.asList(arg("cards", "").split(","))) if (!s.isEmpty()) out.add(Integer.parseInt(s));
        return out;
    }

    /** The indices in stack {@code from} of the cards still to move. */
    private List<Integer> idxs(GameState g, int me) {
        Stack s = g.players.get(me).stacks.get(arg("from", null));
        List<Integer> out = new ArrayList<>();
        if (s == null) return out;
        List<Integer> want = uids();
        for (int i = 0; i < s.cards.size(); i++) {
            CardInst c = s.cards.get(i);
            if (c.uid != null && want.contains(c.uid)) out.add(i);
        }
        return out;
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        if (p.isEmpty()) return false;
        TransferLeaf t = new TransferLeaf(p, params);
        int[] f = t.fts(g, me);
        return t.idxs(g, me).isEmpty() && f[0] + f[1] == 0;
    }

    @Override public double distance(GameState g, int me) { return 0; }

    @Override public String status(GameState g, int me) { return idxs(g, me).size() + " card(s) from the " + arg("from", "?") + " to the " + arg("to", "?"); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        Player p = g.players.get(me);
        String from = arg("from", null), to = arg("to", null);
        List<Integer> idxs = idxs(g, me);
        Stack src = p.stacks.get(from);
        // 2B1/E2c: a Bernal card into a free Bernal slot or any card into an empty Rocket slot creates that Stack here.
        boolean creates = p.stacks.get(to) == null && src != null && !idxs.isEmpty()
                && ("rocket".equals(to) || (BernalStack.isKey(to) && idxs.stream().anyMatch(i -> BernalStack.isBernalCard(src.cards.get(i)))));
        int[] f = fts(g, me);
        if (!ourTurn(g, me) || idxs.isEmpty() && f[0] + f[1] == 0 || (p.stacks.get(to) == null && !creates)) return out;
        String a = StateOps.stackNode(p, from), b = creates ? a : StateOps.stackNode(p, to);
        if (a == null || !a.equals(b)) return out;
        String fl = f[0] + f[1] == 0 ? "" : " and " + (f[0] + f[1]) + " FT(s)";
        out.add(MacroAction.of(label("transfer " + idxs.size() + " card(s)" + fl + " from the " + from + " to the " + to), this, Cmd.of("actions.transfer", from, to, idxs, f[0], f[1])));
        return tagAll(out);
    }
}
