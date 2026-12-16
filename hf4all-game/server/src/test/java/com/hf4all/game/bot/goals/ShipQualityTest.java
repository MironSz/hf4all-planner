package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The ship quality Q (ShipQuality): its ordering of ships, the old pair-per-Turn model and SQ-07's one engine per move (rule H2). */
class ShipQualityTest {

    private static double q(List<ShipQuality.Engine> es, int dry, int year, BotParams p) {
        double[] r = ShipQuality.parts(es, dry, year, 84, p.goodRocket);
        return r[0] + r[1];
    }

    private static BotParams params(boolean oneEngine) {
        BotParams p = BotParams.defaults();
        p.goodRocket.qModel = true;
        p.goodRocket.qPerTurn = true;
        p.goodRocket.qOneEngine = oneEngine;
        return p;
    }

    @Test void thriftierAndStrongerIsBetter() {
        BotParams p = params(false);
        assertTrue(q(List.of(new ShipQuality.Engine(5, 1)), 6, 36, p) < q(List.of(new ShipQuality.Engine(5, 2)), 6, 36, p), "fuel 2 -> 1 betters Q");
        assertTrue(q(List.of(new ShipQuality.Engine(8, 1)), 6, 36, p) < q(List.of(new ShipQuality.Engine(5, 1)), 6, 36, p), "net 5 -> 8 betters Q");
        assertTrue(q(List.of(new ShipQuality.Engine(5, 1)), 4, 36, p) <= q(List.of(new ShipQuality.Engine(5, 1)), 6, 36, p), "lighter is no worse");
    }

    /**
     * SQ-07 (r7 Y49-Y51): a 0-fuel sail of net 2 with the Crew's 13/8 read as a 13/0 ship in the old model - the sail cruised and the Crew
     * landed in the same Turn. By rule H2 one engine flies the whole move: one strong thrifty engine (12/1) must beat that pair.
     */
    @Test void oneStrongThriftyEngineBeatsTheSailAndCrewPairByRuleH2() {
        List<ShipQuality.Engine> pair = List.of(new ShipQuality.Engine(2, 0), new ShipQuality.Engine(13, 8));
        List<ShipQuality.Engine> one = List.of(new ShipQuality.Engine(12, 1));
        BotParams h2 = params(true);
        assertTrue(q(one, 8, 48, h2) < q(pair, 8, 48, h2), "H2: one 12/1 engine is the better ship");
        // the pair costs more under H2 than in the old model, the single engine the same or less
        BotParams old = params(false);
        assertTrue(q(pair, 8, 48, h2) > q(pair, 8, 48, old), "H2 prices the pair's landing Turn");
    }
}
