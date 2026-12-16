package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.SimHooks;

import java.util.ArrayList;
import java.util.List;

/**
 * One engine both strong and thrifty ({@code strong-engine}, listed from the start; the user's rule of 2026-11-05): net thrust above 9 at 2 fuel per Burn or less,
 * on the ship as it flies, by the fifth cycle. Its importance rises to {@code goodRocket.strongPriority} by {@code goodRocket.strongByYear}, and counts
 * {@code goodRocket.richFactor} times with a rich purse. It reads the shortfall of the ship's best single engine, so a support whose modifier serves the
 * thruster counts as much as a thruster. With a rich purse and no deck top that helps it cycles the decks, and it asks for a robonaut that makes the factory kit lighter
 * or its ISRU lower. A strong support stays in the Hand while no thruster uses it: the thruster to go with it is what the cycling looks for.
 */
public final class StrongEngineGoal extends GoodRocketGoal {

    public static final String ID = "strong-engine";
    /** What keeps a strong support from being a spare card ({@link #cardValue}). */
    private static final double SUPPORT_VALUE = 1;

    private final BotParams params;

    public StrongEngineGoal(BotParams params) {
        super(params);
        this.params = params;
    }

    @Override public String name() { return ID; }

    @Override protected double own(double cruise, double lander, double single) { return single; }

    @Override protected double stepShare() { return 0.5; }

    @Override protected double priority() { return params.goodRocket.strongPriority; }

    @Override protected boolean ownsGlitch() { return false; }

    @Override public double importance(GameState g, int me) {
        double ramp = Math.min(1, g.year / (double) Math.max(1, params.goodRocket.strongByYear));
        return priority() * ramp * (late(g) ? useShare(g) : 1) * richFactor(g, me) * firstKitFactor(g, me); // SU-03: late, by the years it serves
    }

    @Override public double cardValue(GameState g, int me, String cardId) {
        double v = super.cardValue(g, me, cardId);
        if (kitBeforeShip(g, me)) return 0; // OT-03
        if (v > 0 || Contracts.isContract(cardId) || !active(g, me) || !strongSupport(cardId) || distance(g, me) <= 0) return v;
        return SUPPORT_VALUE;
    }

    /** A support whose modifier makes an engine strong or thrifty: +3 thrust or more, half the fuel or less (the White-Side, as it is boosted). */
    private static boolean strongSupport(String cardId) {
        CardDb.Mod m = Cards.sideStats(cardId, "w").mod;
        return m != null && ((m.thrust != null && m.thrust >= 3) || (m.fuelMul != null && m.fuelMul != 0 && m.fuelMul <= 0.5));
    }

    @Override protected List<Boost> richAsks(GameState g, int me, Kit now, boolean topsUseless) {
        List<Boost> out = new ArrayList<>();
        if (!rich(g, me, params)) return out;
        List<String> robonauts = g.decks.get("robonaut");
        if (robonauts != null && !robonauts.isEmpty() && SimHooks.visible(g, robonauts.get(0)) && AcquireCardLeaf.available(g, me, "robonaut") && !FactoryNetworkGoal.kitAboard(g, me)
                && FactoryKitGoal.betterRobonaut(g, me, robonauts.get(0), context()))
            out.add(Asks.research(this, params, "robonaut", false, "research " + GameData.get().cards.def(robonauts.get(0)).front().name + " for a lighter factory kit"));
        if (!topsUseless || now.single() <= 0) return out;
        for (String deck : List.of("thruster", "reactor", "generator"))
            if (AcquireCardLeaf.available(g, me, deck)) out.add(Asks.research(this, params, deck, true, "cycle the " + deck + " deck for a strong thrifty engine"));
        return out;
    }
}
