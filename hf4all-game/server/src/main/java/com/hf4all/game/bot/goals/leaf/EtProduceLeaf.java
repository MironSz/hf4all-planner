package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A card made at a Factory, the leaf {@code et-produce[site=NODE, card=ID | deck=DECK]} (BOT-KONCEPCJA-3, section 3; I8): the ET
 * production at our Factory on {@code NODE} of Hand card {@code ID} (or the first Hand card of {@code DECK} its spectral type
 * allows) on its Black-Side into a new Outpost, with one extra card of the type per Engineer of ours there or at its Bernal
 * (2C1d: the other matching Hand cards). Without Module 1, the Delivery Operation of that card from a stack at a Factory to LEO
 * where the engine allows it (1A8).
 * <pre>
 *   distance = 0 produced (the card left the Hand), or with the production possible; turns(1) otherwise
 * </pre>
 */
public final class EtProduceLeaf extends Leaf {

    public static final String NAME = "et-produce";

    public EtProduceLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new EtProduceLeaf(p, params)); }

    private String site() { return arg("site", null); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        String card = p.get("card");
        return card != null && !g.players.get(me).hand.contains(card);
    }

    /** Our Factory's option at the Site, or null. */
    private Operations.EtOpt option(GameState g, int me) {
        if (g.current != me) return null;
        for (Operations.EtOpt o : Operations.etOptions(g)) if (o.node.equals(site()) && o.owner == null) return o;
        return null;
    }

    /** The Hand index of the card to make: {@code card}, else the first of {@code deck} the Factory's type allows; -1 when none. */
    private int pick(GameState g, int me, Operations.EtOpt o) {
        String card = arg("card", null), deck = arg("deck", null);
        for (Operations.EtCard c : o.cards) {
            if (card != null ? card.equals(c.cid) : deck == null || deck.equals(GameData.get().cards.deckOf(c.cid))) return c.i;
        }
        return -1;
    }

    /** The Delivery of the card from a stack at the Site to LEO (no Module 1), or -1. */
    private int delivery(GameState g, int me) {
        if (g.current != me || arg("card", null) == null) return -1;
        Player p = g.players.get(me);
        List<Operations.DeliveryOpt> opts = Operations.deliveryOptions(g);
        for (int i = 0; i < opts.size(); i++) {
            Operations.DeliveryOpt o = opts.get(i);
            CardInst c = p.stacks.get(o.key).cards.get(o.idx);
            if (o.node.equals(site()) && o.affordable && arg("card", null).equals(c.id)) return i;
        }
        return -1;
    }

    @Override public double distance(GameState g, int me) {
        if (satisfies(g, me, params())) return 0;
        Operations.EtOpt o = option(g, me);
        return (o != null && pick(g, me, o) >= 0) || delivery(g, me) >= 0 ? 0 : cur.turns(1);
    }

    @Override public String status(GameState g, int me) { return "make " + (arg("card", null) != null ? arg("card", null) : "a " + arg("deck", "card")) + " at " + site(); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!opFree(g, me) || satisfies(g, me, params())) return out;
        Player p = g.players.get(me);
        Operations.EtOpt o = option(g, me);
        int hi = o == null ? -1 : pick(g, me, o);
        if (hi >= 0) {
            List<Integer> extra = new ArrayList<>();
            int engineers = ColonistUse.engineersAt(g, me, site());
            for (Operations.EtCard c : o.cards) if (extra.size() < engineers && c.i != hi) extra.add(c.i);
            String name = GameData.get().cards.def(p.hand.get(hi)).front().name;
            out.add(MacroAction.of(label("ET-produce " + name + " at " + GameData.get().map.name(site())) + (extra.isEmpty() ? "" : " (+" + extra.size() + " by the Engineers)"), this,
                    Cmd.of("ops.etProduce", site(), hi, "new", null, null, extra)));
        }
        int d = delivery(g, me);
        if (d >= 0) out.add(MacroAction.of("deliver " + arg("card", null) + " to LEO", this, Cmd.of("ops.deliver", d)));
        return tagAll(out);
    }
}
