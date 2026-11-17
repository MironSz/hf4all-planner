package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DP-01 / DP-02 (dirtside-path, the user's order of 2026-11-17): the second Bernal's anchorages by the glossary's Adjacent, its Lab stage in a
 * Module 4 game without promotion implants, the goal's wait for the first Factories, the card as the dirtside project's first step and the
 * site map's pull to a Site of a Bernal's dome - all behind {@code dirtside.pathEnabled}.
 */
class DirtsidePathTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams OFF = BotParams.defaults();
    private static final BotParams ON = on();

    private static BotParams on() {
        BotParams p = BotParams.parse(BotParams.defaults().toJson());
        p.dirtside.pathEnabled = true;
        p.dirtside.pathSiteWant = 1.0;
        return p;
    }

    private static DirtsideBernalGoal goal(BotParams params) {
        DirtsideBernalGoal goal = new DirtsideBernalGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        return goal;
    }

    private static String site(String name) {
        String id = GameData.get().map.idByName(name);
        assertTrue(id != null, name);
        return id;
    }

    private static void factory(GameState g, int me, String site) {
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
    }

    /** A game with our Home Bernal anchored, an empty Hand and the Bernal deck in a known order: {@code top} first. */
    private static GameState game(String top) {
        GameState g = HomeBernalGoalTest.game();
        HomeFixtures.anchorHome(g, g.current);
        g.players.get(g.current).hand.clear();
        if (top != null) {
            List<String> deck = g.decks.get("bernal");
            assertTrue(deck.remove(top), top + " is in the deck");
            deck.add(0, top);
        }
        return g;
    }

    /** A deck Bernal of dome kind {@code k} (not a spectral one). */
    private static String bernalOf(GameState g, String k) {
        for (String id : g.decks.get("bernal")) if (k.equals(Cards.sideStats(id, "w").dome.k)) return id;
        throw new AssertionError("no " + k + " Bernal in the deck");
    }

    @Test
    void anAnchorageIsEverySpaceTheFactoryIsAdjacentTo() {
        GameMap map = GameData.get().map;
        String mars = site("Mars: Arsia Mons caves");
        List<String> spaces = DirtsideBernalGoal.anchorSpaces(mars);
        assertFalse(spaces.isEmpty(), "a Mars Site has an anchorage");
        for (String a : spaces) {
            assertTrue(map.adjacentSites(a).contains(mars), "the engine reads the Site as Adjacent to " + a);
            GameMap.Node n = map.node(a);
            assertTrue(!n.isSite() && n.land == 0 && n.haz == null && !"radhaz".equals(n.t) && !"decorative".equals(n.t) && !BernalStack.isHomeOrbit(a), "a Bernal may anchor at " + a);
        }
        assertTrue(map.adj(mars).stream().noneMatch(spaces::contains), "none of them is the Site's own neighbour (a lander burn lies between)");
        int with = 0, atmo = 0;
        for (GameMap.Node n : map.sites()) {
            if (!DirtsideBernalGoal.anchorSpaces(n.id).isEmpty()) { with++; if (n.atmo) atmo++; }
        }
        assertTrue(with > 150, "nearly every Site has an anchorage: " + with);
        assertTrue(atmo >= 8, "the Atmospheric Sites too: " + atmo);
    }

    @Test
    void aMarsFactoryIsAnAnchorageOnlyWithThePathOn() {
        GameState g = game(null);
        int me = g.current;
        String atmo = bernalOf(g, "atmospheric");
        factory(g, me, site("Mars: Arsia Mons caves"));
        factory(g, me, site("Mars: north pole"));
        assertTrue(goal(OFF).anchorages(g, me).isEmpty(), "off: the Factory's own neighbours only (a lander burn)");
        assertFalse(goal(OFF).active(g, me));
        DirtsideBernalGoal on = goal(ON);
        List<DirtsideBernalGoal.Anchorage> as = on.anchorages(g, me);
        assertFalse(as.isEmpty(), "on: the Space above Mars");
        assertTrue(as.get(0).promotes());
        assertTrue(on.promotable(g, me, atmo), "an Atmospheric Bernal promotes at a Mars Colony");
        assertFalse(on.promotable(g, me, bernalOf(g, "submarine")));
        assertTrue(on.active(g, me), "two Factories of ours: the goal is awake");
        assertEquals("card", on.stagesLeft(g, me).get(0));
    }

    @Test
    void theGoalWaitsForTheFirstFactories() {
        GameState g = game(null);
        int me = g.current;
        factory(g, me, site("Mars: Arsia Mons caves"));
        DirtsideBernalGoal on = goal(ON);
        assertFalse(on.anchorages(g, me).isEmpty());
        assertFalse(on.active(g, me), "one Factory: the second Bernal waits (dirtside.pathMinFactories 2)");
        factory(g, me, site("Vesta"));
        assertTrue(on.active(g, me));
    }

    @Test
    void theLabStageIsPursuedWithoutPromotionImplants() {
        GameState g = game(null);
        assertTrue(StateOps.hasModule(g, "m4"));
        assertFalse(goal(OFF).labStage(g));
        assertFalse(goal(ON).labStage(g), "Module 4 with its augmentations (4C7e): not pursued");
        g.config.noPromotionImplants = true;
        assertFalse(goal(OFF).labStage(g), "off: as before");
        assertTrue(goal(ON).labStage(g));
        int me = g.current;
        factory(g, me, site("Mars: Arsia Mons caves"));
        factory(g, me, site("Mars: north pole"));
        assertTrue(goal(ON).stagesLeft(g, me).contains("promoted"));
        assertFalse(goal(ON).endsAnchored(g));
        g.config.noPromotionImplants = null;
        assertFalse(goal(ON).stagesLeft(g, me).contains("promoted"));
        assertTrue(goal(ON).endsAnchored(g), "the project ends with the anchoring");
        g.config.modules.remove("m4");
        assertTrue(goal(OFF).labStage(g), "no Module 4: the Lab as before");
    }

    @Test
    void theCardStepResearchesCyclesOrSells() {
        GameState g = game(null);
        int me = g.current;
        Player p = g.players.get(me);
        String atmo = bernalOf(g, "atmospheric"), sub = bernalOf(g, "submarine");
        factory(g, me, site("Mars: Arsia Mons caves"));
        factory(g, me, site("Mars: north pole"));
        DirtsideBernalGoal d = goal(ON);
        List<String> deck = g.decks.get("bernal");
        deck.remove(atmo);
        deck.add(0, atmo);
        assertEquals("research", DirtsidePath.want(d, g, me, ON), "the top promotes at our Mars Factory");
        assertTrue(DirtsidePath.cardApplies(d, g, me, ON));
        assertFalse(DirtsidePath.cardApplies(goal(OFF), g, me, OFF), "off: the card is no project step");
        deck.remove(sub);
        deck.add(0, sub);
        double share = DirtsidePath.cycleShare(d, g, me);
        assertTrue(share > 0 && share < 1, "some of the cards under the top promote: " + share);
        assertEquals(share >= ON.dirtside.pathCycleShare ? "cycle" : null, DirtsidePath.want(d, g, me, ON));
        BotParams never = on();
        never.dirtside.pathCycleShare = 1.01;
        assertNull(DirtsidePath.want(d, g, me, never), "too few under the top: no cycle");
        // a Bernal card in the Hand that no Factory of ours promotes bars the research (2A7c): sold when the deck offers one that does
        deck.remove(sub);
        p.hand.add(sub);
        deck.remove(atmo);
        deck.add(0, atmo);
        assertEquals(0, d.uselessHand(g, me));
        assertEquals(-1, d.handIndex(g, me));
        assertEquals("sell", DirtsidePath.want(d, g, me, ON));
        // too late for the rest of the way
        g.year = g.config.cycles * 12 - ON.dirtside.pathCardYearsLeft + 1;
        assertFalse(DirtsidePath.cardApplies(d, g, me, ON));
    }

    @Test
    void aSiteOfABernalsDomeIsWantedForTheNextFactory() {
        GameState g = game(null);
        int me = g.current;
        Player p = g.players.get(me);
        GameMap map = GameData.get().map;
        DirtsideBernalGoal d = goal(ON);
        GameMap.Node mars = map.node(site("Mars: Arsia Mons caves")), vesta = map.node(site("Vesta")), ceres = map.node(site("Ceres"));
        assertEquals(0, DirtsidePath.siteShare(d, g, me, mars, ON), 1e-9, "before our first Factory: it is the Rocket's");
        factory(g, me, vesta.id);
        List<String> deck = g.decks.get("bernal");
        long atmo = deck.stream().filter(id -> Promotion.colonyKind(Cards.sideStats(id, "w").dome, mars) != null).count();
        assertEquals(atmo / (double) deck.size(), DirtsidePath.siteShare(d, g, me, mars, ON), 1e-9, "the share of the deck's Bernals a Mars Colony promotes");
        assertEquals(0, DirtsidePath.siteShare(d, g, me, vesta, ON), 1e-9, "Vesta has no dome of a Bernal");
        assertEquals(0, DirtsidePath.siteShare(d, g, me, mars, OFF), 1e-9, "off");
        // the card we hold: the Factory is picked for it
        String sub = bernalOf(g, "submarine");
        deck.remove(sub);
        p.hand.add(sub);
        assertEquals(1, DirtsidePath.siteShare(d, g, me, ceres, ON), 1e-9, "Ceres is a Submarine Site: the Bernal in our Hand promotes there");
        // with a Factory that gives the deck a way, no pull to another dome
        p.hand.clear();
        deck.add(sub);
        factory(g, me, mars.id);
        String top = new ArrayList<>(deck).stream().filter(id -> "atmospheric".equals(Cards.sideStats(id, "w").dome.k)).findFirst().orElseThrow();
        deck.remove(top);
        deck.add(0, top);
        assertEquals(0, DirtsidePath.siteShare(d, g, me, ceres, ON), 1e-9);
    }
}
