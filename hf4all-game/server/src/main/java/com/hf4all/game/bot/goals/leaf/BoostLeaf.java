package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cards into space, the leaf {@code boost[cards=ID,ID,..., to=leo|home|bernal, into=STACK]} (BOT-KONCEPCJA-3, section 3): the
 * Hand cards boosted (I4) to LEO, to the Home Bernal ({@code home}) or as a new Bernal Stack on a free figure ({@code bernal}),
 * then, with {@code into}, transferred into that stack of ours standing there (a support for a Bernal). Proposed when the
 * Aquas pay for it with {@code reserve} (a boost parameter: the money the booster keeps for what follows, a flight's fuel) to
 * spare. The booster's {@link Plan} (the payload) may veto the boost.
 * <pre>
 *   distance = aquas(quote) + turns(1) while the cards are in the Hand, 0 once boosted
 * </pre>
 */
public final class BoostLeaf extends Leaf {

    public static final String NAME = "boost";

    /**
     * The booster's plan (the boost's payload): {@code check} - why the boost is no longer what the booster wants (null = it
     * is), e.g. the Bernal bundle changed with the season.
     */
    public record Plan(MacroAction.Validity check) {}

    public BoostLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    /** The instance is named by the cards, the destination and the stack they go into; the reserve is the booster's. */
    public static GoalFactory factory(BotParams params) {
        return factory(NAME, p -> {
            Map<String, String> id = new LinkedHashMap<>();
            for (String k : List.of("cards", "to", "into")) if (p.containsKey(k)) id.put(k, p.get(k));
            return id;
        }, p -> new BoostLeaf(p, params));
    }

    /** The boost parameters of these Hand cards (by card id). */
    public static Map<String, String> args(List<String> cardIds, String to, String into) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("cards", String.join(",", cardIds));
        m.put("to", to);
        if (into != null) m.put("into", into);
        return m;
    }

    private List<String> cards() { return Arrays.asList(arg("cards", "").split(",")); }

    /** The Hand indices of the cards (each card once), or null when one is not in the Hand. */
    static List<Integer> handIdxs(Player p, List<String> ids) {
        List<Integer> out = new ArrayList<>();
        for (String id : ids) {
            int at = -1;
            for (int i = 0; i < p.hand.size(); i++) if (p.hand.get(i).equals(id) && !out.contains(i)) { at = i; break; }
            if (at < 0) return null;
            out.add(at);
        }
        return out;
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        for (String id : p.getOrDefault("cards", "").split(",")) if (g.players.get(me).hand.contains(id)) return false;
        return true;
    }

    @Override public double distance(GameState g, int me) {
        List<Integer> idxs = handIdxs(g.players.get(me), cards());
        return idxs == null ? 0 : cur.aquas(quote(g, me, idxs)) + cur.turns(1);
    }

    /**
     * DP-06: what a boost leaf of these parameters ({@code cards}, {@code to}, {@code reserve}) would need in the purse now - the
     * quote and its reserve; a huge number when a card is not in the Hand or the quote fails.
     */
    public static int need(GameState g, int me, Map<String, String> params) {
        List<Integer> idxs = handIdxs(g.players.get(me), Arrays.asList(params.getOrDefault("cards", "").split(",")));
        if (idxs == null) return Integer.MAX_VALUE / 2;
        try {
            GameState c = Sim.asCurrent(g, me);
            List<Operations.BoostItem> items = new ArrayList<>();
            for (int i : idxs) items.add(new Operations.BoostItem(i, null));
            return Operations.boostQuote(c, items, "home".equals(params.getOrDefault("to", "leo")), null) + Integer.parseInt(params.getOrDefault("reserve", "0"));
        } catch (RuntimeException e) {
            return Integer.MAX_VALUE / 2;
        }
    }

    /** What boosting the Hand cards costs now (memoised by the cards). */
    private int quote(GameState g, int me, List<Integer> idxs) {
        boolean home = "home".equals(arg("to", "leo"));
        return memo(List.of("boostQuote", me, cards(), home, g.year), (gg, pi) -> {
            try {
                GameState c = Sim.asCurrent(gg, pi);
                List<Operations.BoostItem> items = new ArrayList<>();
                for (int i : idxs) items.add(new Operations.BoostItem(i, null));
                return Operations.boostQuote(c, items, home, null);
            } catch (RuntimeException e) {
                return Integer.MAX_VALUE / 2;
            }
        }, g, me);
    }

    @Override public String status(GameState g, int me) { return "boost " + cards() + " to " + arg("to", "leo") + (arg("into", null) == null ? "" : " into " + arg("into", null)); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        Player p = g.players.get(me);
        List<Integer> idxs = handIdxs(p, cards());
        if (!opFree(g, me) || idxs == null) return out;
        String to = arg("to", "leo");
        if ("bernal".equals(to) && BernalStack.freeFigures(p).isEmpty()) return out;
        if ("home".equals(to) && BernalStack.homeKey(p) == null) return out;
        int reserve = intArg("reserve", 0);
        int need = quote(g, me, idxs) + reserve;
        if (p.aquas < need) return out;
        Plan plan = payload(Plan.class);
        if (plan != null && plan.check() != null && plan.check().check(g, me) != null) return out;
        String label = label("boost " + cards() + " to " + to);
        out.add(new MacroAction(label, this, ops -> boost(ops, label), (gg, pi) -> {
            if (gg.turn.op != null) return "the Operation is used";
            List<Integer> now = handIdxs(gg.players.get(pi), cards());
            if (now == null) return "the cards left the Hand";
            if (plan != null && plan.check() != null) {
                String why = plan.check().check(gg, pi);
                if (why != null) return why;
            }
            return gg.players.get(pi).aquas < quote(gg, pi, now) + reserve ? "the boost and its reserve cost more than the Aquas held" : null;
        }, Map.of(com.hf4all.game.bot.GoalPlanner.EV_BOOSTS, List.copyOf(cards()))));
        return tagAll(out);
    }

    /** The boost, then the transfer of the boosted cards into {@code into} when it stands where they arrived. */
    private boolean boost(GameOps ops, String label) {
        int me = ops.me();
        Player p = ops.state().players.get(me);
        List<Integer> idxs = handIdxs(p, cards());
        if (idxs == null) return false;
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : idxs) items.add(Map.of("handIdx", i));
        String to = arg("to", "leo");
        String dest;
        Cmd boost;
        switch (to) {
            case "home" -> { dest = BernalStack.homeKey(p); boost = Cmd.of("ops.boost", items, null, true); }
            case "bernal" -> { dest = BernalStack.freeFigures(p).get(0); boost = Cmd.of("ops.boost", items, dest); }
            default -> { dest = "leo"; boost = Cmd.of("ops.boost", items); }
        }
        if (!ops.exec(boost.labeled(label))) return false;
        String into = arg("into", null);
        if (into == null || dest == null) return true;
        Player q = ops.state().players.get(me);
        Stack from = q.stacks.get(dest), target = q.stacks.get(into);
        if (from == null || target == null || !StateOps.stackNode(q, dest).equals(StateOps.stackNode(q, into))) return true;
        List<Integer> at = new ArrayList<>();
        for (String id : cards()) for (int k = from.cards.size() - 1; k >= 0; k--) if (id.equals(from.cards.get(k).id) && !at.contains(k)) { at.add(k); break; }
        if (!at.isEmpty()) ops.exec(Cmd.of("actions.transfer", dest, into, at, 0, 0).labeled("the boosted cards into the " + into));
        return true;
    }
}
