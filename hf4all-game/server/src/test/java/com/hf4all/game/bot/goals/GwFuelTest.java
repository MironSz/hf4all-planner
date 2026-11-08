package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GW thrusters as ordinary engines (the user's rule of 2026-11-08, change 78): a GW triangle burns only isotopes (F4, 1C1), so it is no engine
 * on a tank of water; an empty tank of a GW ship is previewed with isotopes when a Factory of ours of the card's type makes them (1C1a); and
 * no water is loaded into a GW ship's isotope tank (it would mix down, F4d).
 */
class GwFuelTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final String GW = "M1W156"; // Salt-water Zubrin, S type, thrust 14 at 1/2 fuel per Burn

    /** The Crew and the GW (its Black-Side) in a Rocket at the Bank with radiators from the deck until the GW is Operational. */
    private static GameState gwRocket() {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        Player p = g.players.get(0);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(StateOps.bankNode(p));
        r.cards.add(crew);
        for (List<String> d : g.decks.values()) d.remove(GW);
        r.cards.add(CardInst.patent(GW, "b", Operations.newUid(g)));
        String zone = GameData.get().map.zoneOf(r.node);
        for (String deck : List.of("radiator", "generator", "reactor"))
            for (String id : new ArrayList<>(g.decks.get(deck))) {
                if (Cards.operational(Cards.analyze(r.cards, zone), 1)) break;
                List<CardInst> with = new ArrayList<>(r.cards);
                with.add(CardInst.patent(id, "w", 0));
                if (Cards.analyze(with, zone).supported[1] || better(r.cards, with, zone)) {
                    g.decks.get(deck).remove(id);
                    r.cards.add(CardInst.patent(id, "w", Operations.newUid(g)));
                }
            }
        assertTrue(Cards.operational(Cards.analyze(r.cards, zone), 1), "the GW is Operational: " + Cards.analyze(r.cards, zone).reasons.get(1));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        return g;
    }

    /** Does adding a card shorten the GW's list of reasons it does not work? */
    private static boolean better(List<CardInst> before, List<CardInst> after, String zone) {
        return Cards.analyze(after, zone).reasons.get(1).size() < Cards.analyze(before, zone).reasons.get(1).size();
    }

    private static boolean gwEngine(GameState g) {
        for (Engines.Handle h : Engines.of(Sim.asCurrent(g, 0), "rocket")) if (Isotope.isGw(g.players.get(0).stacks.rocket.cards.get(h.idx()))) return true;
        return false;
    }

    private static void fuel(GameState g, String grade) {
        Stack r = g.players.get(0).stacks.rocket;
        if (r.fuel == null) r.fuel = FuelTrack.preview(Math.max(1, StateOps.cargoMass(g.players.get(0), "rocket")));
        FuelTrack.addFuel(r.fuel, 2, grade);
    }

    /** A Factory of ours of the GW's type (S). */
    private static void sFactory(GameState g) {
        GameMap map = GameData.get().map;
        for (GameMap.Node n : map.sites()) if ("S".equals(n.spec) && n.syn == null) {
            Site s = StateOps.site(g, n.id);
            s.factory = true;
            s.claim = 0;
            return;
        }
        throw new IllegalStateException("no S Site");
    }

    @Test
    void aGwTriangleIsNoEngineOnWaterButIsOnIsotopes() {
        GameState water = gwRocket();
        fuel(water, "water");
        assertFalse(gwEngine(water), "the GW cannot burn water");
        GameState iso = gwRocket();
        fuel(iso, "isotope");
        assertTrue(gwEngine(iso), "the GW burns isotopes");
        assertTrue(RocketKit.isotopeTank(iso.players.get(0).stacks.rocket));
        assertFalse(RocketKit.isotopeTank(water.players.get(0).stacks.rocket));
    }

    @Test
    void anEmptyTankIsPreviewedWithIsotopesOnlyWithAnIsotopeSource() {
        GameState g = gwRocket();
        Player p = g.players.get(0);
        List<CardInst> cards = new ArrayList<>(p.stacks.rocket.cards);
        cards.removeIf(c -> c.crew != null);
        boolean none = RocketKit.enginesOf(g, 0, cards).stream().anyMatch(e -> e.engine().name().equals(Cards.stats(cards.get(0)).name));
        assertFalse(none, "no S Factory: no isotopes, the GW does not fly the hypothetical ship");
        sFactory(g);
        assertTrue(RocketKit.isotopeFor(g, 0, cards));
        RocketKit.EngineInfo best = RocketKit.bestEngineOf(g, 0, cards);
        assertNotNull(best);
        assertTrue(RocketKit.enginesOf(g, 0, cards).stream().anyMatch(e -> e.engine().name().equals(Cards.stats(cards.get(0)).name)),
                "an S Factory makes its isotopes: the GW flies it " + RocketKit.enginesOf(g, 0, cards));
    }
}
