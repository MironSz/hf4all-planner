package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A card out of the Hand, the leaf {@code discard[card=ID|spare, discard=yes]} (BOT-KONCEPCJA-3, section 3): card {@code ID}, or
 * the first spare card ({@link AquasLeaf#spareCards}: sellable, no goal values it, never a Bernal card). The sale on the Free
 * Market (I3: 3 Aquas; with the Free Trade Act in force a second card of the same kind in the same Operation, O5a) while the
 * Operation is free, any number of them in one Operation with the Artificial Consciousness Future ({@code ops.sellMany}); a
 * discard for nothing only with {@code discard=yes} and the Operation used (a sale beats a discard: Budget Cuts take a card of our
 * choice anyway). {@code n} (a boost parameter, 1 by default): how many such cards are to go.
 * <pre>
 *   distance = turns(1) x min(n, the cards of the kind still in the Hand)
 * </pre>
 */
public final class DiscardCardLeaf extends Leaf {

    public static final String NAME = "discard";
    /** The {@code card} of a spare card. */
    public static final String SPARE = "spare";

    public DiscardCardLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    /** The instance is named by the card and the discard switch; {@code n} is the booster's. */
    public static GoalFactory factory(BotParams params) {
        return factory(NAME, p -> {
            Map<String, String> id = new java.util.LinkedHashMap<>();
            for (String k : List.of("card", "discard", "free")) if (p.containsKey(k)) id.put(k, p.get(k)); // GT-21: free=yes, the G6 discard
            return id;
        }, p -> new DiscardCardLeaf(p, params));
    }

    /** The Hand indices of the cards this leaf takes, the first to go first. */
    List<Integer> candidates(GameState g, int me) {
        String card = arg("card", SPARE);
        if (SPARE.equals(card)) return AquasLeaf.spareCards(g, me, ctx);
        List<Integer> out = new ArrayList<>();
        Player p = g.players.get(me);
        for (int i = 0; i < p.hand.size(); i++) if (p.hand.get(i).equals(card)) out.add(i);
        return out;
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        String card = p.get("card");
        return card != null && !SPARE.equals(card) && !g.players.get(me).hand.contains(card);
    }

    @Override public double distance(GameState g, int me) { return cur.turns(1) * Math.min(intArg("n", 1), candidates(g, me).size()); }

    @Override public String status(GameState g, int me) { return candidates(g, me).size() + " card(s) to go (" + arg("card", SPARE) + ")"; }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!ourTurn(g, me)) return out;
        Player p = g.players.get(me);
        // GT-21 (gw-to-tw): free=yes - the card goes to the bottom of its deck as a free action (G6), with or without this Turn's Operation,
        // so the research it bars (1A4, I2a) comes in the same Turn.
        if ("yes".equals(arg("free", null)) && !candidates(g, me).isEmpty()) {
            int i = candidates(g, me).get(0);
            out.add(MacroAction.of("discard " + GameData.get().cards.def(p.hand.get(i)).front().name + " (G6, free)" + (label(null) == null ? "" : " (" + label(null) + ")"), this,
                    Cmd.of("actions.discardHand", i).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(p.hand.get(i)))));
            return tagAll(out);
        }
        List<Integer> sellable = new ArrayList<>();
        for (int i : candidates(g, me)) if (Operations.freeMarketBlock(GameData.get().cards.def(p.hand.get(i))) == null) sellable.add(i);
        if (g.turn.op == null && !sellable.isEmpty()) {
            int i = sellable.get(0);
            String name = GameData.get().cards.def(p.hand.get(i)).front().name;
            String why = label(null);
            out.add(MacroAction.of("sell " + name + (why == null ? "" : " (" + why + ")"), this, Cmd.of("ops.sellHand", i).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(p.hand.get(i)))));
            int n = Math.min(intArg("n", 1), sellable.size());
            if (n >= 2 && Futures.has(g, p, "freeMarketAny")) // the Artificial Consciousness Future: every card to go in one Operation (I3)
                out.add(MacroAction.of("sell " + n + " cards (Artificial Consciousness)", this, Cmd.of("ops.sellMany", List.copyOf(sellable.subList(0, n))).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, sellable.subList(0, n).stream().map(p.hand::get).toList())));
            if (sellable.size() >= 2 && intArg("n", 1) >= 2 && Politics.lawInForce(g, me, "freedom")) {
                int j = sellable.get(1);
                out.add(MacroAction.of("sell " + name + " and " + GameData.get().cards.def(p.hand.get(j)).front().name + " (Free Trade Act)", this, Cmd.of("ops.sellHand", i, j).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(p.hand.get(i), p.hand.get(j)))));
            }
        } else if (g.turn.op != null && "yes".equals(arg("discard", null)) && !candidates(g, me).isEmpty()) {
            int i = candidates(g, me).get(0);
            out.add(MacroAction.of("discard " + GameData.get().cards.def(p.hand.get(i)).front().name, this, Cmd.of("actions.discardHand", i).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(p.hand.get(i)))));
        }
        return tagAll(out);
    }
}
