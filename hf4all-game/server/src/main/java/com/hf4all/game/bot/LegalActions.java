package com.hf4all.game.bot;

import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The legal commands of the current player's Turn (layer 6), built on the engine's own validators: the view says what is
 * possible, and every candidate without dice is confirmed by a dry run on a copy of the game ({@link Sim#refusal}). Commands
 * that roll dice (anchoring, a step into a Hazard or a belt) are listed from the view alone, never dry-run, so the bot never
 * learns a die before it is cast. Stage 1 lists the commands its projects use plus the safe Turn.
 */
public final class LegalActions {

    private LegalActions() {}

    /** One legal command with the reason it is offered. */
    public record Action(Cmd cmd, String kind) {}

    public static List<Action> list(GameState g) {
        List<Action> out = new ArrayList<>();
        if (g.gameOver != null || g.pending != null || g.move != null) return out;
        Player p = g.players.get(g.current);
        ViewModel v = ViewModel.of(g);
        CardDb db = GameData.get().cards;
        add(out, g, Cmd.of("events.endTurn"), "turn");
        if (ok(v.ops, "fundraise")) {
            add(out, g, Cmd.of("ops.fundraise", (Object) null), "operation");
            for (String id : v.politics.electable()) if (v.politics.cubesInUse().get(p.idx) < v.politics.limit()) add(out, g, Cmd.of("ops.fundraise", id), "operation");
        }
        if (ok(v.ops, "income")) add(out, g, Cmd.of("ops.income"), "operation");
        if (ok(v.ops, "auction")) {
            Map<String, String> blocks = v.bidBlocks.get(p.idx);
            for (String d : StateOps.patentDecks(g)) if (!blocks.containsKey(d) && g.decks.get(d) != null && !g.decks.get(d).isEmpty()) add(out, g, Cmd.of("ops.startAuction", d), "operation");
        }
        if (ok(v.ops, "freeMarket")) for (ViewModel.HandCard h : v.hand) if (h.sellBlock() == null) add(out, g, Cmd.of("ops.sellHand", h.idx()), "operation");
        if (ok(v.ops, "boost")) {
            List<Map<String, Integer>> bundle = new ArrayList<>();
            boolean bernal = false;
            for (ViewModel.HandCard h : v.hand) {
                if (h.boostBlock() != null) continue;
                add(out, g, Cmd.of("ops.boost", List.of(Map.of("handIdx", h.idx()))), "operation");
                if (BernalStack.hasHome(p) && !"bernal".equals(h.deck())) add(out, g, Cmd.of("ops.boost", List.of(Map.of("handIdx", h.idx())), null, true), "operation");
                if ("bernal".equals(h.deck())) bernal = true;
                if (List.of("bernal", "generator", "reactor", "radiator").contains(h.deck())) bundle.add(Map.of("handIdx", h.idx()));
            }
            if (bernal && bundle.size() > 1) add(out, g, Cmd.of("ops.boost", bundle), "operation");
        }
        if (v.thrustOptions != null) for (Movement.Plan pl : v.thrustOptions) if (pl.ok) add(out, g, Cmd.of("movement.start", pl.idx, false, Map.of()), "movement");
        if (v.bernals != null) for (var e : v.bernals.entrySet()) for (Movement.Plan pl : e.getValue().thrustOptions()) if (pl.ok) add(out, g, Cmd.of("movement.start", pl.idx, false, Map.of(), e.getKey()), "movement");
        if (v.anchorOptions != null) for (BernalStack.AnchorOpt o : v.anchorOptions) if (o.ok && ok(v.ops, "anchor")) out.add(new Action(Cmd.of("ops.anchor", o.key, Map.of(), false, false).labeled("anchor at " + o.place), "operation (dice)"));
        // Fuel from the Bank's Aquas into a fueled stack standing at the Bank.
        if (p.aquas > 0) for (String k : List.of("rocket", BernalStack.KALPANA, BernalStack.STANFORD)) {
            Stack s = p.stacks.get(k);
            if (s != null && !BernalStack.isAnchored(s) && com.hf4all.game.bot.goals.RocketKit.sellsFuel(p, s.node)) add(out, g, Cmd.of("actions.loadFuel", "leo", 1, "water", k), "free");
        }
        // Cargo: the Crew (with the contract card) from the Bank stack into a Rocket.
        Stack bank = StateOps.bankStack(p);
        String bankKey = BernalStack.homeKey(p) != null ? BernalStack.homeKey(p) : "leo";
        List<Integer> idxs = new ArrayList<>();
        for (int i = 0; i < bank.cards.size(); i++) {
            CardInst c = bank.cards.get(i);
            if ((c.crew != null && c.crew.equals(p.crew)) || Contracts.isContractCard(c)) idxs.add(i);
        }
        if (!idxs.isEmpty() && (p.stacks.rocket == null || StateOps.bankNode(p).equals(p.stacks.rocket.node))) add(out, g, Cmd.of("actions.transfer", bankKey, "rocket", idxs, 0, 0), "free");
        if (v.contracts != null) {
            for (Contracts.FulfillOpt f : v.contracts.fulfill()) if (f.ok()) add(out, g, Cmd.of("contracts.fulfill", f.key(), f.idx()), "free");
            Contracts.StepView step = v.contracts.step();
            if (step != null && step.ok()) {
                for (Contracts.DeckView d : step.decks()) if (d.ok() && d.auctionBlock() == null) add(out, g, Cmd.of("contracts.startAuction", d.deck()), "free");
                add(out, g, Cmd.of("contracts.abandon"), "free");
            }
        }
        for (ViewModel.HandCard h : v.hand) if (!h.contract()) add(out, g, Cmd.of("actions.discardHand", h.idx()), "free");
        return out;
    }

    private static boolean ok(Map<String, ViewModel.Avail> ops, String k) { return ops.containsKey(k) && ops.get(k).ok(); }

    private static void add(List<Action> out, GameState g, Cmd c, String kind) {
        if (Sim.refusal(g, c) == null) out.add(new Action(c, kind));
    }

    /** The simplest legal commands by name, for callers that only need to know whether one is possible now. */
    public static boolean possible(GameState g, String cmd) {
        for (Action a : list(g)) if (a.cmd().cmd().equals(cmd)) return true;
        return false;
    }

    public static boolean solitaireIncome(GameState g) { return Operations.solitaire(g); }
}
