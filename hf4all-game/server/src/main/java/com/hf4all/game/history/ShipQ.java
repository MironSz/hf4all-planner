package com.hf4all.game.history;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.bot.goals.ShipQuality;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The ship quality Q of a stack of real cards (goals.ShipQuality, the user's formula of 2026-11-13: the cost of flying the ship over the next
 * {@code goodRocket.qHorizon} years, lower is better), as {@code loop-games/qstat/QStat.java} values a year's Rocket - but from the cards
 * themselves, so the Crew counts with its own engine (QStat rebuilt the Rocket from report.txt's names and lost it: {@code CREW[null]}).
 * The engines come from the game's own engine code on a copy of the game ({@link RocketKit#enginesOfExactly}); the live state is never touched.
 */
public final class ShipQ {

    private ShipQ() {}

    /** {@code {engines: [{net, fuel}], dry, q}} of {@code cards} on {@code node} for seat {@code me} in year {@code year}; q null when nothing flies. */
    public static Map<String, Object> of(GameState g, int me, List<CardInst> cards, String node, BotParams params) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<ShipQuality.Engine> engines = new ArrayList<>();
        int dry = 1;
        try {
            if (!cards.isEmpty() && node != null) {
                for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, cards, node)) {
                    engines.add(new ShipQuality.Engine(e.net(), e.fuelPerBurn()));
                    dry = e.dry();
                }
            }
        } catch (RuntimeException e) {
            out.put("error", e.toString());
        }
        List<Map<String, Object>> es = new ArrayList<>();
        for (ShipQuality.Engine e : engines) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("net", e.net());
            m.put("fuel", e.fuel());
            es.add(m);
        }
        out.put("engines", es);
        out.put("dry", dry);
        out.put("q", engines.isEmpty() ? null : round(fixed(engines, dry, g.year, g.config.cycles * 12, params)));
        return out;
    }

    /** Q from year {@code y} over a full qHorizon (QStat.fixed: the years past the game's end read as its last year). */
    public static double fixed(List<ShipQuality.Engine> engines, int dry, int y, int end, BotParams params) {
        double sum = 0;
        for (int t = y; t < y + params.goodRocket.qHorizon; t++) {
            int tt = Math.min(t, end);
            double fly = tt >= 12 ? params.goodRocket.qFlyShare : params.goodRocket.qFlyEarly;
            double[] c = ShipQuality.turn(engines, Math.max(1, Math.min(23, dry)), tt, end, params.goodRocket);
            sum += fly * (c[0] + c[1]);
        }
        return sum;
    }

    static double round(double v) { return Math.round(v * 1000) / 1000.0; }
}
