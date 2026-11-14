package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * CT-03: a contract auction opens only at the end of a Fundraise (4B3), and the bot does not fundraise when it pays nothing (the
 * Paleoconservative Directive without glory chits): the standing leaf {@code contract-open} - "fundraise to open the auction of X" - worth the
 * value of the best top card's plan ({@code GoalBot.contractValue}, valued once at the start of the real Turn and handed over by
 * {@link #offer}). The auction itself is opened at the end of the Turn's actions ({@code GoalBot.openContractAuction}).
 * <pre>
 *   distance = the offer's value (VP) until we fundraised this Turn, 0 after it (and with no offer)
 * </pre>
 */
public final class ContractOpenLeaf extends Leaf {

    public static final String NAME = "contract-open";

    /** The best top card worth opening this year: its deck, card, side and value (VP). */
    public record Offer(int year, String deck, String card, String side, String name, double value) {}

    private Offer offer;

    public ContractOpenLeaf(BotParams params) { super(NAME, Map.of(), params); }

    /** The real Turn's offer (null: none). */
    public void offer(Offer o) { this.offer = o; }

    public Offer offer() { return offer; }

    @Override public boolean active(GameState g, int me) {
        if (offer == null || g.year != offer.year() || g.contracts == null || g.players.get(me).contract != null || g.anarchy || g.war != null) return false;
        List<String> d = g.contracts.decks.get(offer.deck());
        return d != null && !d.isEmpty() && offer.card().equals(d.get(0));
    }

    @Override public double importance(GameState g, int me) { return 1.0; }

    private static boolean fundraised(GameState g) { return "fundraise".equals(g.turn.op) || Boolean.TRUE.equals(g.turn.contractDone); }

    @Override public double distance(GameState g, int me) { return !active(g, me) || fundraised(g) ? 0 : offer.value(); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!active(g, me) || !opFree(g, me)) return out;
        String label = "fundraise to open the contract auction of " + offer.name();
        out.add(MacroAction.of(label, this, Cmd.of("ops.fundraise", (Object) null).labeled(label)));
        return out;
    }

    @Override public String status(GameState g, int me) {
        return active(g, me) ? String.format(java.util.Locale.ROOT, "contract offer %s (%s deck) worth %.2f VP", offer.name(), offer.deck(), offer.value()) : null;
    }
}
