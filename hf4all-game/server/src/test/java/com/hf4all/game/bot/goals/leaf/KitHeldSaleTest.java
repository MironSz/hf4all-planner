package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.CruiseEngineGoal;
import com.hf4all.game.bot.goals.FactoryKitGoal;
import com.hf4all.game.bot.goals.FactoryNetworkGoal;
import com.hf4all.game.bot.goals.GoodRocketGoal;
import com.hf4all.game.bot.goals.Goals;
import com.hf4all.game.bot.goals.HomeBernalGoal;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Changes 281-282 (EXP-06): seed 71417 g57 P0 Y28 - the type-S kit stood complete in the Hand, 1 Aqua short of its boost, and the
 * research-barred sale (change 94) took its radiator for a rocket research; the kit went back to stage 1 for six years. The complete kit's
 * Hand cards it cannot do without are held now (282), and the least-valued sale honours the holds (281). Fixture: the replay of g57 from Y24 on bot-loop 6f5e20a,
 * at Y28: the kit [Solar-pumped MHD Exciplex Laser, Fluidized Bed, H2-O2 Fuel Cell, SS / NaK Pumped Loop] complete in the Hand.
 */
class KitHeldSaleTest {

    private static final Set<String> KIT = Set.of("Solar-pumped MHD Exciplex Laser", "Fluidized Bed", "H2-O2 Fuel Cell", "SS / NaK Pumped Loop");

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aCompleteKitsHandCardsAreHeldFromTheLeastValuedSale() {
        BotParams params = BotParams.defaults();
        int me = 0;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g57-s71417-y28.json").toString(), GameState.class), me);
        g.turn = com.hf4all.game.model.Turn.fresh();
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        FactoryNetworkGoal network = new FactoryNetworkGoal(params);
        planner.begin(List.of(new HomeBernalGoal(params), network, new GoodRocketGoal(params), new CruiseEngineGoal(params)));
        var ctx = planner.context();

        assertTrue(network.kit(g, me).complete(), "the kit is complete: " + network.status(g, me));
        List<String> hand = g.players.get(me).hand;
        List<String> handKit = hand.stream().filter(id -> KIT.contains(GameData.get().cards.def(id).front().name)).toList();
        assertEquals(KIT.size(), handKit.size(), "the kit's cards in the Hand: " + hand);
        Set<String> held = ctx.reservedCards(g, me);
        Set<String> kitHeld = FactoryKitGoal.kitHeld(g, me, ctx);
        assertFalse(kitHeld.isEmpty(), "some kit card has no stand-in: " + handKit);
        assertTrue(handKit.containsAll(kitHeld) && held.containsAll(kitHeld), "held " + held + ", kit " + kitHeld + ", kit in the Hand " + handKit);
        for (String id : kitHeld) {
            GameState c = Sim.copy(g);
            c.players.get(me).hand.remove(id);
            assertFalse(network.kit(c, me).complete(), "without " + GameData.get().cards.def(id).front().name + " the kit is not complete");
        }

        int least = AquasLeaf.leastValued(g, me, ctx, false);
        assertTrue(least < 0 || !held.contains(hand.get(least)), "the research-barred sale takes no held card: " + (least < 0 ? "-" : hand.get(least)));
        if (held.containsAll(hand)) {
            assertEquals(-1, least, "every Hand card is held: nothing to sell for room");
            assertTrue(AquasLeaf.leastValued(g, me, ctx, true) >= 0, "with no income at all a held card may still go");
        }
    }
}
