package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A Colony on our Factory, the leaf {@code colony[site=NODE, homestead=yes]} (BOT-KONCEPCJA-3, section 3; G3, 2A7b, 2A4): our Crew standing on
 * the Factory founds it (never with a glory chit aboard: the parade first, WNIOSKI 6), or a Human Colonist of ours there; with
 * {@code homestead=yes} the Homesteading Operation (a Black-Side card from the Bank and a Colonist given up, a loss only the
 * booster can price) when the engine offers it for this Site - as the free action of a Future when one of ours grants it (the
 * Aerostat / TNO Futures' {@code actions.futureHomestead}, the Seti Future's {@code actions.seti}: an Inspiration first, 1D), else as
 * the Operation.
 * <pre>
 *   distance = 0 with the Colony, or with a founder there (or Homesteading possible); turns(1) while it waits for transport
 * </pre>
 */
public final class ColonyLeaf extends Leaf {

    public static final String NAME = "colony";

    public ColonyLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new ColonyLeaf(p, params)); }

    private String site() { return arg("site", null); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        Site s = g.sites.get(p.get("site"));
        return s != null && s.colony;
    }

    /** Our Factory without a Colony on the Site. */
    private boolean bare(GameState g, int me) {
        Site s = g.sites.get(site());
        return s != null && s.factory && s.claim != null && s.claim == me && !s.colony;
    }

    /** Our Crew on the Site without a glory chit. */
    private boolean crewThere(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        CardInst crew = RocketKit.crewCard(g.players.get(me));
        return loc != null && site().equals(loc.node()) && crew != null && crew.glory == null;
    }

    /** A Human Colonist of ours on the Site (its uid), or null. */
    private Integer colonistThere(GameState g, int me) {
        Player p = g.players.get(me);
        for (Colonists.Held h : Colonists.inPlay(p)) if (Colonists.isHuman(g, h.card()) && site().equals(StateOps.stackNode(p, h.key()))) return h.card().uid;
        return null;
    }

    /** The Homesteading of the Site (a card from the Bank, a Colonist given up), or null. */
    private Cmd homestead(GameState g, int me) {
        if (!"yes".equals(arg("homestead", null))) return null;
        Colonists.HomesteadInfo h = Colonists.homesteadInfo(g, g.players.get(me));
        if (h.cards.isEmpty() || h.colonists.isEmpty() || h.sites.stream().noneMatch(s -> s.site().equals(site()))) return null;
        return Cmd.of("ops.homestead", h.cards.get(0).key(), h.cards.get(0).idx(), site(), h.colonists.get(0).uid());
    }

    @Override public double distance(GameState g, int me) {
        if (satisfies(g, me, params())) return 0;
        return bare(g, me) && (crewThere(g, me) || colonistThere(g, me) != null || homestead(g, me) != null) ? 0 : cur.turns(1);
    }

    @Override public String status(GameState g, int me) { return "a Colony on " + site() + (bare(g, me) ? "" : ": no bare Factory of ours"); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!ourTurn(g, me) || !bare(g, me)) return out;
        String name = GameData.get().map.name(site());
        if (crewThere(g, me)) out.add(MacroAction.of(label("build a Colony at " + name), this, Cmd.of("actions.buildColony")));
        Integer uid = colonistThere(g, me);
        if (uid != null) out.add(MacroAction.of("build a Colony at " + name + " with a Colonist", this, Cmd.of("actions.buildColony", uid)));
        Cmd h = homestead(g, me);
        if (h != null) {
            if (Futures.freeHomesteadBlock(g) == null) out.add(MacroAction.of("homestead " + name + " (the Future's free action)", this, new Cmd("actions.futureHomestead", h.args(), null, null)));
            else if (Futures.setiBlock(g) == null) out.add(MacroAction.of("Inspiration and homestead " + name + " (the Seti Future's free action)", this, new Cmd("actions.seti", h.args(), null, null)));
            else if (g.turn.op == null) out.add(MacroAction.of("homestead " + name, this, h));
        }
        return tagAll(out);
    }
}
