package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Promotion;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DP-01 / DP-02 (dirtside-path, the user's order of 2026-11-17): the second Bernal's anchorages by the glossary's Adjacent, its Lab stage in a
 * Module 4 game without promotion implants, the goal's wait for the first Factories, the card as the dirtside project's first step and the
 * site map's pull to a Site of a Bernal's dome - all behind {@code dirtside.pathEnabled}. DP-03 ({@code dirtside.pathBuilt}): the way after the
 * card built from the goal's asks, the project's end at the anchoring, the lacking support researched by the second Bernal's own count.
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

    private static final BotParams BUILT = built();

    private static BotParams built() {
        BotParams p = on();
        p.dirtside.pathBuilt = true;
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

    /** The second Bernal's stack at the Home Bernal with Bernal card {@code id} alone. */
    private static Stack second(GameState g, int me, String id) {
        Player p = g.players.get(me);
        for (List<String> d : g.decks.values()) d.remove(id);
        p.hand.remove(id);
        Stack bs = Stack.at(BernalStack.homeNode(p));
        bs.cards.add(CardInst.patent(id, "w", Operations.newUid(g)));
        p.stacks.set(BernalStack.freeFigures(p).get(0), bs);
        return bs;
    }

    @Test
    void withTheBuiltWayTheProjectEndsWithTheAnchoring() {
        GameState g = game(null);
        g.config.noPromotionImplants = true;
        assertTrue(goal(BUILT).labStage(g), "the Lab stage is pursued (dirtside-up's)");
        assertFalse(goal(ON).endsAnchored(g), "without pathBuilt: the project runs to the promotion");
        assertTrue(goal(BUILT).endsAnchored(g));
        assertFalse(goal(OFF).endsAnchored(g));
    }

    @Test
    void aLackingSupportIsResearchedByTheSecondBernalsOwnCount() {
        GameState g = game(null);
        int me = g.current;
        factory(g, me, site("Mars: Arsia Mons caves"));
        factory(g, me, site("Mars: north pole"));
        second(g, me, bernalOf(g, "atmospheric"));
        DirtsideBernalGoal on = goal(ON), built = goal(BUILT);
        assertEquals("supported", built.stagesLeft(g, me).get(0), "the card alone is not Operational on its anchorage");
        java.util.function.Predicate<Boost> research = b -> AcquireCardLeaf.NAME.equals(b.to());
        assertTrue(on.boosts(g, me, null).stream().noneMatch(research), "without pathBuilt: the support chain alone");
        assertTrue(on.boosts(g, me, null).stream().anyMatch(b -> SupportChainGoal.NAME.equals(b.to())));
        List<Boost> asks = built.boosts(g, me, null);
        Boost own = asks.stream().filter(research).findFirst().orElseThrow();
        assertTrue(SupportChainGoal.SUPPORTS.contains(own.params().get("deck")), "a support deck: " + own.params());
        assertEquals("yes", own.params().get(AcquireCardLeaf.CLEAR), "the useless Hand cards go with it where the academia limit bars it");
        assertTrue(asks.stream().anyMatch(b -> SupportChainGoal.NAME.equals(b.to())), "the support chain is still asked");
    }

    @Test
    void theProposalsForTheSecondBernalAreItsAsksLeaves() {
        GameState g = game(null);
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 40;
        factory(g, me, site("Mars: Arsia Mons caves"));
        factory(g, me, site("Mars: north pole"));
        String atmo = bernalOf(g, "atmospheric");
        g.decks.get("bernal").remove(atmo);
        p.hand.add(atmo);
        GoalPlanner planner = new GoalPlanner(BUILT, new InProcessRoutePlanner(BUILT), null, null);
        Goals.registerFactories(planner, BUILT);
        List<Goal> goals = Goals.standard(BUILT);
        planner.begin(goals);
        List<MacroAction> mine = planner.proposalsFor(g, me, goals, DirtsideBernalGoal.ID);
        assertTrue(mine.stream().anyMatch(a -> a.label().startsWith("construct the second Bernal")), "the construction: " + mine.stream().map(MacroAction::label).toList());
        assertTrue(mine.stream().allMatch(a -> GoalPlanner.fundraise(a) || !(a.source() instanceof AquasLeaf)), "of the money leaf only its Fundraise");
        assertTrue(planner.proposalsFor(g, me, goals, "no-such-goal").stream().allMatch(GoalPlanner::fundraise), "nothing works for a goal that is not there");
    }

    @Test
    void theBuiltWayTakesTheFirstStepThatPlaysThenAFundraise() {
        GameState g = game(null);
        int me = g.current;
        Simulator real = new Simulator(g, me, BUILT);
        List<String> ran = new ArrayList<>();
        int[] turn = {0};
        GwPlanBuilder.Sim sim = new GwPlanBuilder.Sim() {
            public GameOps ops() { return real; }
            public String run(MacroAction a) {
                if (a.label().startsWith("refused")) return "no";
                ran.add(turn[0] + ":" + a.label());
                return null;
            }
            public boolean nextTurn() { turn[0]++; return true; }
        };
        AquasLeaf money = new AquasLeaf(BUILT);
        MacroAction refused = new MacroAction("refused step", null, ops -> false, null, null);
        MacroAction step = new MacroAction("a step of the way", null, ops -> true, null, null);
        MacroAction fund = new MacroAction(AquasLeaf.FUNDRAISE, money, ops -> true, null, null);
        MacroAction sale = new MacroAction("sell hand 0 (X, spare)", money, ops -> true, null, null);
        MacroAction forMoney = new MacroAction("research X to sell (2 cards)", money, ops -> true, null, null);
        java.util.function.Function<GameState, List<MacroAction>> served = s -> List.of(forMoney, sale, fund, refused, step);
        List<List<MacroAction>> plan = DirtsidePath.build(me, sim, served, s -> turn[0] >= 1 && ran.size() >= 4, 6);
        assertEquals(2, plan.size(), "done in the second Turn");
        assertEquals(List.of("0:a step of the way", "0:fundraise", "1:a step of the way", "1:fundraise"), ran,
                "each Turn: the step that plays (the refused one skipped), then the Fundraise; no sale while the auction is open to us, never a research for money");
        assertEquals(List.of("a step of the way", "fundraise"), plan.get(0).stream().map(MacroAction::label).toList());
        ran.clear();
        turn[0] = 0;
        assertNull(DirtsidePath.build(me, sim, served, s -> false, 3), "no plan when the end is not reached within the horizon");
        assertEquals(3, turn[0]);
        assertTrue(DirtsidePath.isStep(step));
        assertFalse(DirtsidePath.isStep(fund) || DirtsidePath.isStep(sale) || DirtsidePath.isStep(forMoney) || DirtsidePath.isStep(MacroAction.NOTHING), "no money action is a step of the way");
        assertTrue(DirtsidePath.beforeTrip(List.of("built", "supported", "aboard")) && DirtsidePath.beforeTrip(List.of("supported", "aboard")));
        assertFalse(DirtsidePath.beforeTrip(List.of("aboard", "atAnchorage", "anchored")) || DirtsidePath.beforeTrip(List.of()), "the trip is the Rocket's");
    }

    @Test
    void theHandSupportTheSecondBernalTakesNextIsHeldAndTheSupportsWaitForACarrier() {
        GameState g = game(null);
        int me = g.current;
        Player p = g.players.get(me);
        factory(g, me, site("Mars: Arsia Mons caves"));
        factory(g, me, site("Mars: north pole"));
        second(g, me, bernalOf(g, "atmospheric"));
        DirtsideBernalGoal built = goal(BUILT);
        assertTrue(built.reservedCards(g, me).isEmpty(), "an empty Hand: nothing to hold");
        String held = null;
        for (String deck : SupportChainGoal.SUPPORTS) {
            for (String id : new ArrayList<>(g.decks.get(deck))) {
                p.hand.add(id);
                if (built.boosts(g, me, null).stream().anyMatch(b -> b.note() != null && b.note().startsWith("boost a "))) { held = id; break; }
                p.hand.remove(id);
            }
            if (held != null) break;
        }
        assertTrue(held != null, "some support of the decks lowers what the second Bernal lacks");
        assertEquals(java.util.Set.of(held), built.reservedCards(g, me), "the support boosted next is no spare card");
        assertTrue(goal(ON).reservedCards(g, me).isEmpty(), "without pathBuilt: as before");
        // no Rocket, or the Crew alone (its engine burns far more than 2 fuel per Burn): no carrier in sight
        p.stacks.rocket = null;
        assertFalse(built.carrierInSight(g, me));
        Stack r = Stack.at(BernalStack.homeNode(p));
        com.hf4all.game.engine.StateOps.CrewLoc loc = com.hf4all.game.engine.StateOps.crewLocation(g, p);
        r.cards.add(p.stacks.get(loc.key()).cards.remove(loc.idx()));
        p.stacks.rocket = r;
        com.hf4all.game.engine.StateOps.syncRocketDry(p);
        assertFalse(built.carrierInSight(g, me), "the Crew's engine is no carrier's");
    }

    @Test
    void theCarrierIsLookedForInTheHomeBernalsCardsToo() {
        GameState g = game(null);
        int me = g.current;
        Player p = g.players.get(me);
        factory(g, me, site("Mars: Arsia Mons caves"));
        factory(g, me, site("Mars: north pole"));
        Stack bs = second(g, me, bernalOf(g, "atmospheric"));
        // the Crew alone in the Rocket at home
        Stack r = Stack.at(BernalStack.homeNode(p));
        com.hf4all.game.engine.StateOps.CrewLoc loc = com.hf4all.game.engine.StateOps.crewLocation(g, p);
        r.cards.add(p.stacks.get(loc.key()).cards.remove(loc.idx()));
        p.stacks.rocket = r;
        com.hf4all.game.engine.StateOps.syncRocketDry(p);
        // probe d4-s99457 Y66 / d4-s79951 Y54: thrusters and supports parked at the Home Bernal
        Stack home = p.stacks.get(BernalStack.homeKey(p));
        java.util.Set<Integer> homeUids = new java.util.HashSet<>();
        for (String id : List.of("CT046", "CD092", "CX084", "CT047", "CG112", "CG117")) {
            for (List<String> d : g.decks.values()) d.remove(id);
            p.hand.remove(id);
            CardInst c = CardInst.patent(id, "w", Operations.newUid(g));
            home.cards.add(c);
            homeUids.add(c.uid);
        }
        DirtsideBernalGoal built = goal(BUILT);
        assertFalse(built.carrierInSight(g, me), "without pathHomeCarrier: the Rocket's own cards only, as before");
        assertNull(built.homeCarrier(g, me, bs.cards, bs.node));
        assertNull(built.homeFetch(g, me, bs.cards, bs.node));
        BotParams hp = BotParams.parse(BUILT.toJson());
        hp.dirtside.pathHomeCarrier = true;
        DirtsideBernalGoal withHome = goal(hp);
        List<CardInst> set = withHome.homeCarrier(g, me, bs.cards, bs.node);
        assertTrue(set != null, "a carrier of the Crew and the Home Bernal's cards");
        assertTrue(set.stream().anyMatch(c -> c.crew != null), "the Crew flies it");
        assertTrue(set.size() <= 2 + DirtsideBernalGoal.HOME_CARRIER_SUPPORTS, "one thruster and a few supports: " + set.size());
        assertTrue(withHome.carrierInSight(g, me), "the carrier is in sight now");
        List<Integer> fetch = withHome.homeFetch(g, me, bs.cards, bs.node);
        assertTrue(fetch != null && !fetch.isEmpty() && homeUids.containsAll(fetch), "only Home Bernal cards go into the Rocket: " + fetch);
        // the Home Bernal elsewhere than the second Bernal: no carrier from it
        assertNull(withHome.homeCarrier(g, me, bs.cards, "LEO-not-home"));
    }
}
