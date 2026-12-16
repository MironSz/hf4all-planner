package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A promotion, the leaf {@code promote[card=UID, at=NODE]} (BOT-KONCEPCJA-3, section 3; 1A5): the card of ours with that uid turns
 * to its Purple-Side at a promotion Colony (or Lab) at {@code NODE}, our own (no opponent's permission is asked). A Colocated
 * Prospector with its free action unused promotes for free (2C1b; proposed with the Operation used too).
 * <pre>
 *   distance = 0 promoted, or at the place with the promotion possible; turns(1) while the card waits for its transport
 * </pre>
 */
public final class PromoteLeaf extends Leaf {

    public static final String NAME = "promote";

    public PromoteLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new PromoteLeaf(p, params)); }

    private int uid() { return Integer.parseInt(arg("card", "-1")); }

    /** The card of ours with this uid in a stack, or null. */
    private static CardInst card(Player p, int uid) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.uid != null && c.uid == uid) return c;
        }
        return null;
    }

    /**
     * GT-14 (gw-to-tw): the engine offers the promotion of our GW (Black-Side, in the Rocket) where the Rocket stands - our own Colony or
     * Lab, nothing blocking - and the TW would not be dead there ({@link #deadTw}).
     */
    public static boolean promotable(GameState g, int me, BotParams params) {
        CardInst c = com.hf4all.game.bot.goals.GwRocketGoal.gwCard(g, me);
        Player p = g.players.get(me);
        if (c == null || c.uid == null || !"b".equals(c.side) || p.stacks.rocket == null || !p.stacks.rocket.cards.contains(c)) return false;
        for (Promotion.Opt o : Promotion.options(g)) {
            if (!"rocket".equals(o.key) || o.block != null || o.owner != null) continue;
            CardInst oc = p.stacks.rocket.cards.get(o.idx);
            if (oc.uid == null || !oc.uid.equals(c.uid)) continue;
            return !new PromoteLeaf(Map.of("card", String.valueOf(c.uid), "at", o.node), params).deadTw(g, me, c);
        }
        return false;
    }

    /** The last years in which an Operational GW is promoted whatever its TW lacks: the promotion's VP before the end (change 301). */
    static final int TW_ANYWAY_YEARS = 3;

    /**
     * Change 301 (gw-tw-14, B054; the user's target: the TW kept Operational): an Operational GW is not promoted into a TW that does not work
     * where it stands and that no support of ours makes work ({@code support-chain[card, side=p]} unmet), unless {@link #TW_ANYWAY_YEARS} or
     * fewer years are left. Seed 79244 (loop g84) P1 Y76: the Operational Salt-water Zubrin was promoted on #429 to Zubrin-GDM, which needs a
     * pulsed generator none of P1's cards gives - the working GW engine became a dead TW, the Rocket never flew again.
     */
    boolean deadTw(GameState g, int me, CardInst c) {
        if (c == null || c.uid == null || !com.hf4all.game.engine.Isotope.isGw(c) || !"b".equals(c.side)) return false;
        boolean strict = params.promotions.twValue >= 12.0;
        if (g.config.cycles * 12 - g.year <= (strict ? 1 : TW_ANYWAY_YEARS)) return false;
        Player p = g.players.get(me);
        Stack s = null;
        for (String k : StateOps.STACKS) { Stack x = p.stacks.get(k); if (x != null && x.cards.contains(c)) s = x; }
        if (s == null) return false;
        String zone = GameData.get().map.zoneOf(s.node);
        List<CardInst> tw = new ArrayList<>(s.cards);
        tw.set(tw.indexOf(c), CardInst.patent(c.id, "p", c.uid));
        if (com.hf4all.game.bot.goals.GwRocketGoal.lack(tw, zone) == 0) return false; // the TW works there
        if (strict) return true; // refuse promoting to a non-operational TW in Hybrid mode until supports are aboard
        if (com.hf4all.game.bot.goals.GwRocketGoal.lack(s.cards, zone) > 0) {
            // Change 321 (gw-tw-17, HUB-17): a GW that does not work yet still has something to lose when a support of ours makes it work
            // (support-chain[card, side=b]); only one no support of ours works either is promoted whatever its TW needs. Seed 98276 (loop g104)
            // P0 Y53: the Salt-water Zubrin, its supports taken by the Factory on #423, promoted by the Prospector at #429 into Zubrin-GDM,
            // which needs a pulsed generator none of ours gives - the Rocket stood there to Y84 with 84 Aquas.
            com.hf4all.game.bot.goals.SupportChainGoal gwSide = new com.hf4all.game.bot.goals.SupportChainGoal(Map.of("card", c.id, "side", "b"), params);
            if (!gwSide.satisfies(g, me, Map.of("card", c.id, "side", "b"))) return false; // nothing of ours works it either: nothing to lose
        }
        com.hf4all.game.bot.goals.SupportChainGoal sc = new com.hf4all.game.bot.goals.SupportChainGoal(Map.of("card", c.id, "side", "p"), params);
        return !sc.satisfies(g, me, Map.of("card", c.id, "side", "p"));
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        CardInst c = card(g.players.get(me), Integer.parseInt(p.getOrDefault("card", "-1")));
        return c != null && "p".equals(c.side);
    }

    /** The engine's promotion option of the card at the place (our own Colony or Lab, nothing blocking), or -1. */
    private int option(GameState g, int me) {
        if (g.current != me) return -1;
        List<Promotion.Opt> opts = Promotion.options(g);
        Player p = g.players.get(me);
        for (int i = 0; i < opts.size(); i++) {
            Promotion.Opt o = opts.get(i);
            CardInst c = p.stacks.get(o.key).cards.get(o.idx);
            if (c.uid != null && c.uid == uid() && o.node.equals(arg("at", null)) && o.block == null && o.owner == null) return i;
        }
        return -1;
    }

    @Override public double distance(GameState g, int me) { return satisfies(g, me, params()) || option(g, me) >= 0 ? 0 : cur.turns(1); }

    @Override public String status(GameState g, int me) { return "promote card " + uid() + " at " + arg("at", "?"); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        int i = ourTurn(g, me) ? option(g, me) : -1;
        if (i < 0) return out;
        boolean free = ColonistUse.freeProspector(g, me, arg("at", null));
        if (!free && g.turn.op != null) return out;
        CardInst c = card(g.players.get(me), uid());
        if (deadTw(g, me, c)) return out; // change 301
        out.add(MacroAction.of(label("promote " + GameData.get().cards.def(c.id).front().name + " at " + GameData.get().map.name(arg("at", null)))
                + (free ? " (the Prospector's free action)" : ""), this, Cmd.of("ops.promote", i, null, free)));
        return tagAll(out);
    }
}
