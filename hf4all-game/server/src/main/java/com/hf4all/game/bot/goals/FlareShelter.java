package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Features;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.List;

/**
 * The Solar Flare shelter (K2d; v2's flare goal, now a filter: a flight-leaf veto, the flight leaf's leg to a shelter when its leg would end
 * exposed, and a soft invariant): a stack is sheltered in
 * LEO, on the cycler Space, on a Site, in a planetary radiation belt or with our Anchored Bernal (the predicate of
 * {@code Events.solarFlare}); elsewhere every card with rad-hardness below {@code flare.safeRad} (and not flare-immune) is at risk
 * when next year's Sunspot space holds a red-season Event Roll.
 */
public final class FlareShelter {

    private FlareShelter() {}

    /** Shielded from a Solar Flare (as in {@code Events.solarFlare}, K2d, 2B3f). */
    public static boolean sheltered(Player p, String node) {
        GameMap map = GameData.get().map;
        GameMap.Node n = map.node(node);
        return node.equals(map.leo) || node.equals(GameData.get().rules.cycler) || (n != null && "site".equals(n.t)) || map.isPlanetBelt(node)
                || BernalStack.anchoredAt(p, node);
    }

    /** The cards of {@code cards} a flare could take on {@code node} (0 when sheltered). */
    public static int exposed(Player p, List<CardInst> cards, String node, int safeRad) {
        if (node == null || sheltered(p, node)) return 0;
        Cards.Analysis an = Cards.analyze(cards, GameData.get().map.zoneOf(node));
        int n = 0;
        for (int i = 0; i < cards.size(); i++) {
            if (cards.get(i).crew != null && cards.get(i).glory == null) continue; // the Crew goes back to the Bank (B6a), only a chit is lost
            CardStats st = Cards.stats(cards.get(i));
            if (st.ab("flareImmune") && Cards.operational(an, i)) continue;
            if (st.radOr0() < safeRad) n++;
        }
        return n;
    }

    /** Could a Solar Flare of any severity take one of {@code cards} on {@code node} (the worst CME Roll, as in {@code Events.solarFlare})? */
    public static boolean canLoseAny(GameState g, Player p, List<CardInst> cards, String node) {
        if (sheltered(p, node) || Futures.has(g, p, "ignoreFlares")) return false;
        GameMap.Node n = GameData.get().map.node(node);
        int worst = 6 + GameData.get().rules.zone(n.z).flare() - Contracts.shieldedBy(g, p);
        Cards.Analysis an = Cards.analyze(cards, n.z);
        for (int i = 0; i < cards.size(); i++) {
            CardStats st = Cards.stats(cards.get(i));
            if (st.ab("flareImmune") && Cards.operational(an, i)) continue;
            if (st.radOr0() < worst) return true;
        }
        return false;
    }

    /** Is a flare a risk for us at the end of this year (a red Event Roll next, no Future that ignores flares)? */
    public static boolean flareComing(GameState g, int me) { return Features.flareNextYear(g) && !Futures.has(g, g.players.get(me), "ignoreFlares"); }
}
