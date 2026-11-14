package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.engine.Augmentations;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * CT-02 (the user's rule of 2026-11-14: each new implant kind the seat gains is worth +2 VP, a further one of a kind it has 0): the implant
 * Operation (4C4) of the kinds our portfolio allows (the cybernetics icons of our fulfilled contracts) and no Colonist of ours carries yet, on a
 * Colonist of ours at our own Anchored Bernal. {@code distance = implantVp x the kinds the portfolio allows and we do not carry}. Implants are not
 * needed for Promotions in this variant ({@code config.noPromotionImplants}): the chits are worth only the user's price and their effects.
 */
public final class ImplantGoal implements Goal {

    public static final String ID = "implants";

    private final BotParams params;

    public ImplantGoal(BotParams params) { this.params = params; }

    @Override public String id() { return ID; }

    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) {}

    /** The shapes the portfolio allows that no Colonist of ours carries. */
    static Set<String> missing(GameState g, int me) {
        Player p = g.players.get(me);
        Set<String> out = new LinkedHashSet<>(Contracts.portfolio(g, p));
        out.retainAll(Augmentations.SHAPES);
        out.removeAll(Augmentations.used(p));
        return out;
    }

    @Override public boolean active(GameState g, int me) {
        return params.contractPlans.enabled && params.contractPlans.implants && !params.contractPlans.never && Augmentations.on(g) && !missing(g, me).isEmpty();
    }

    @Override public double importance(GameState g, int me) { return 1.0; }

    @Override public double distance(GameState g, int me) { return params.contractPlans.implantVp * missing(g, me).size(); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null || g.turn.op != null) return out;
        Set<String> want = missing(g, me);
        if (want.isEmpty()) return out;
        Augmentations.View v;
        try {
            v = Augmentations.view(g);
        } catch (RuntimeException e) {
            return out;
        }
        if (!v.ok()) return out;
        for (Augmentations.Place place : v.places()) {
            if (place.why() != null || place.owner() == null || place.owner() != me || place.colonists().isEmpty()) continue;
            Augmentations.ColView col = place.colonists().get(0);
            List<String> chits = new ArrayList<>();
            for (String shape : want) chits.add(col.uid() + ":" + shape + ":f"); // the f faces: never the parenthood side (lifesupport:b)
            String label = "implant " + want + " at " + com.hf4all.game.data.GameData.get().map.name(place.node());
            out.add(MacroAction.of(label, this, Cmd.of("ops.implant", place.node(), null, false, null, List.of(), chits).labeled(label)));
            break;
        }
        return out;
    }

    @Override public String status(GameState g, int me) {
        Set<String> m = missing(g, me);
        return m.isEmpty() ? null : "implant kinds allowed and not carried: " + m;
    }
}
