package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 261 (HUB-06, the user's rule of 2026-11-11): a Rocket that flies off to found a Factory carries a kit with supports of its own.
 * Expansion's report (Y54): the kit flew to Himalia without the Crew, the industrialization took the Rocket's own reactor (Rubbia Thin Film
 * Fission Hohlraum) and left the Rocket with no engine. Here: the Rocket's De Laval Nozzle runs on its D-D Fusion Magneto-Inertial (burst); the
 * Hand's Kuck Mosquito and Basalt Fiber Spinning need a burst reactor too.
 */
class KitOwnSupportsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final String DE_LAVAL = "CT046", DD_FUSION = "CX087", KUCK = "CB060", BASALT = "CF073", LYMAN = "CX085", PEBBLE = "CX080";

    /** The Crew's Rocket at the Bank with De Laval and the D-D reactor, the Hand's robonaut and refinery, {@code reactorTop} on the reactor deck. */
    private static GameState game(String reactorTop) {
        GameState g = Fragment7Test.kitRocketAtHome(Fragment7Test.setup(), 8);
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket.cards.removeIf(c -> c.crew == null);
        p.hand.clear();
        if (p.stacks.leo != null) p.stacks.leo.cards.clear();
        for (String id : List.of(DE_LAVAL, DD_FUSION, KUCK, BASALT, LYMAN, PEBBLE)) for (List<String> d : g.decks.values()) d.remove(id);
        p.stacks.rocket.cards.add(CardInst.patent(DE_LAVAL, "w", 990801));
        p.stacks.rocket.cards.add(CardInst.patent(DD_FUSION, "w", 990802));
        StateOps.syncRocketDry(p);
        p.hand.addAll(List.of(KUCK, BASALT));
        g.decks.get("reactor").add(0, reactorTop);
        return g;
    }

    private static boolean has(FactoryKitGoal.Kit k, String id) { return k.cards().stream().anyMatch(o -> id.equals(o.card().id)); }

    @Test
    void theKitPlansAReactorOfItsOwnWhenTheDeckTopGivesOne() {
        GameState g = game(LYMAN);
        int me = g.current;
        assertEquals(java.util.Set.of(990802), FactoryKitGoal.engineSupports(g, me), "the D-D reactor is the Rocket's engine");
        FactoryKitGoal.Kit kit = FactoryKitGoal.kit(g, me, null);
        assertFalse(has(kit, DD_FUSION), "the kit leaves the Rocket's reactor: " + FactoryKitGoal.names(kit));
        assertFalse(kit.complete(), "its own reactor is still to research");
        assertEquals(List.of("reactor"), kit.missing());
        assertTrue(has(kit, LYMAN) && has(kit, KUCK) && has(kit, BASALT), "the Lyman Alpha Trap on top of the reactor deck: " + FactoryKitGoal.names(kit));
    }

    @Test
    void withNoReactorOfItsOwnInSightTheKitSharesTheRocketsAsBefore() {
        GameState g = game(PEBBLE); // a stationary reactor: the Kuck Mosquito needs a burst one
        int me = g.current;
        FactoryKitGoal.Kit kit = FactoryKitGoal.kit(g, me, null);
        assertTrue(kit.complete() && has(kit, DD_FUSION), "no separate kit in sight: the shared one, " + FactoryKitGoal.names(kit) + " " + kit.missing());
    }

    @Test
    void aSpareReactorAboardIsTheKitsWhileTheEngineKeepsItsOwn() {
        GameState g = game(LYMAN);
        int me = g.current;
        Player p = g.players.get(me);
        g.decks.get("reactor").remove(LYMAN);
        p.stacks.rocket.cards.add(CardInst.patent(LYMAN, "w", 990803)); // aboard already: the kit's own
        StateOps.syncRocketDry(p);
        FactoryKitGoal.Kit kit = FactoryKitGoal.kit(g, me, null);
        assertTrue(kit.complete(), "complete with the spare reactor: " + FactoryKitGoal.names(kit) + " " + kit.missing());
        assertFalse(kit.cards().stream().anyMatch(o -> FactoryKitGoal.engineSupports(g, me).contains(o.card().uid)), "nothing of the engine's chain: " + FactoryKitGoal.names(kit));
    }

    /** Seed 28137 g62 P0 Y19-Y27: the ship's supports wait in the Home Bernal's stack at the Bank, the Rocket not assembled yet. */
    @Test
    void theShipStillInTheBernalsStackKeepsItsReactorToo() {
        GameState g = game(LYMAN);
        int me = g.current;
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        com.hf4all.game.model.Stack home = null;
        for (String k : StateOps.STACKS) {
            com.hf4all.game.model.Stack s = p.stacks.get(k);
            if (!"rocket".equals(k) && s != null && bank.equals(StateOps.stackNode(p, k))) { home = s; break; }
        }
        org.junit.jupiter.api.Assertions.assertNotNull(home, "a stack at the Bank besides the Rocket");
        List<CardInst> ship = new java.util.ArrayList<>(p.stacks.rocket.cards.stream().filter(c -> c.crew == null).toList());
        p.stacks.rocket.cards.removeAll(ship);
        home.cards.addAll(ship);
        StateOps.syncRocketDry(p);
        assertEquals(java.util.Set.of(990802), FactoryKitGoal.engineSupports(g, me), "the D-D reactor is the engine of the ship to be");
        FactoryKitGoal.Kit kit = FactoryKitGoal.kit(g, me, null);
        assertFalse(has(kit, DD_FUSION), "the kit leaves it: " + FactoryKitGoal.names(kit));
        assertEquals(List.of("reactor"), kit.missing());
    }
}
