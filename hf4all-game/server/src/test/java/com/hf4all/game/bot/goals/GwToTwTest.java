package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Enterprise;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * gw-to-tw (2026-11-17), rounds m1 and m2 of the merged master (24 seats: 11 Operational GW, no TW): the isotopes as the trip's fuel (GT-02),
 * Module 4's bar on the TW read by the GW model, the tw project and the contract's value (GT-01), the factory kit that leaves the working
 * GW its supports (GT-03).
 */
class GwToTwTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final String GW = "M1W156"; // Salt-water Zubrin: Black-Side S, 5 Therms; dome M (its TW Zubrin-GDM needs a pulsed generator)
    private static final String FOUNTAIN = "CD102"; // Black-Side Thermochemical Heatsink Fountain, 6 Therms

    private static GameState game(boolean m4) {
        List<StateOps.PlayerConfig> ps = List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0));
        GameState g = m4 ? StateOps.newGame(7, 7, ps, List.of("m0", "m1", "m2", "m4"), false, true, null, false, true, true)
                : StateOps.newGame(7, 7, ps, List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        g.year = 40;
        for (String id : List.of(GW, FOUNTAIN)) for (List<String> d : g.decks.values()) d.remove(id);
        return g;
    }

    private static String siteOf(String spec) {
        for (GameMap.Node n : GameData.get().map.sites()) if (spec.equals(n.spec) && n.syn == null && n.size < 6 && !n.atmo) return n.id;
        throw new IllegalStateException(spec);
    }

    private static Site factory(GameState g, String node) {
        Site s = StateOps.site(g, node);
        s.factory = true;
        s.claim = 0;
        return s;
    }

    /** The Rocket with the Crew, the GW on its Black-Side and its radiator (Operational), standing on {@code node}; iso-standard S. */
    private static void gwRocketAt(GameState g, String node) {
        Player p = g.players.get(0);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        StateOps.syncFuelDry(p, loc.key());
        p.stacks.rocket = Stack.at(node);
        p.stacks.rocket.cards.add(crew);
        p.stacks.rocket.cards.add(CardInst.patent(GW, "b", Operations.newUid(g)));
        p.stacks.rocket.cards.add(CardInst.patent(FOUNTAIN, "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        p.isoStd = "S";
        assertTrue(GwRocketGoal.operational(g, 0), "6 Therms aboard");
    }

    private static GoalContext ctx(BotParams params, Goal... goals) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        List<Goal> all = new ArrayList<>(List.of(new HomeBernalGoal(params)));
        all.addAll(List.of(goals));
        planner.begin(all);
        return planner.context();
    }

    /* ---------------------------------------------------------------- GT-02: the isotopes are the trip's fuel */

    @Test
    void awayFromTheIsoFactoryTheGwProjectIsDoneWithIsotopesAboard() {
        GameState g = game(false);
        String s = siteOf("S");
        factory(g, s);
        gwRocketAt(g, s);
        Player p = g.players.get(0);
        Stack r = p.stacks.rocket;
        r.setIsoFts(2);
        assertFalse(ProjectDefs.gwDone(g, 0), "2 of 3 isotope FTs: not done, as before");
        assertFalse(ProjectDefs.gwDone(g, 0, true), "on the iso Factory the target's FTs are still refuelled");
        r.node = StateOps.bankNode(p);
        assertFalse(ProjectDefs.gwDone(g, 0), "the old reading: the flight home reopened the project (m1-s73047 P0, 14 refuels)");
        assertTrue(ProjectDefs.gwDone(g, 0, true), "away from the iso Factory with isotopes aboard: done");
        r.setIsoFts(0);
        assertFalse(ProjectDefs.gwDone(g, 0, true), "burnt out: the refuel is due again");
        r.setIsoFts(3);
        assertTrue(ProjectDefs.gwDone(g, 0) && ProjectDefs.gwDone(g, 0, true), "the target's FTs aboard: done either way");
    }

    @Test
    void flyingOnItsIsotopesTheGoalAsksNoTripBackForMore() {
        BotParams on = BotParams.defaults();
        on.projects.gw.tripFuel = true;
        BotParams off = BotParams.defaults();
        GameState g = game(false);
        String s = siteOf("S");
        factory(g, s);
        gwRocketAt(g, s);
        Player p = g.players.get(0);
        p.stacks.rocket.setIsoFts(2);
        p.stacks.rocket.node = StateOps.bankNode(p);
        GwRocketGoal a = new GwRocketGoal(off), b = new GwRocketGoal(on);
        GoalContext ca = ctx(off, a), cb = ctx(on, b);
        assertTrue(a.distance(g, 0) > b.distance(g, 0) + 1e-9, "the isotope FT short of 3 costs only the old reading: " + a.distance(g, 0) + " vs " + b.distance(g, 0));
        assertEquals(0, b.distance(g, 0), 1e-9, "Operational, flying on isotopes: nothing left");
        assertTrue(b.boosts(g, 0, cb).stream().noneMatch(x -> com.hf4all.game.bot.goals.leaf.FlightLeaf.NAME.equals(x.to()) || com.hf4all.game.bot.goals.leaf.RefuelLeaf.NAME.equals(x.to())),
                "no flight back for isotopes: " + b.boosts(g, 0, cb));
        p.stacks.rocket.node = s; // on the iso Factory the refuel is asked as before
        assertTrue(b.boosts(g, 0, cb).stream().anyMatch(x -> com.hf4all.game.bot.goals.leaf.RefuelLeaf.NAME.equals(x.to())), "the top-up where it stands: " + b.boosts(g, 0, cb));
        assertNotNull(ca);
    }

    /* ---------------------------------------------------------------- GT-01: Module 4's bar on the TW (4C7e) */

    /** The Operational GW in the Rocket on our Colony of its dome (an M Site); Module 4 without the isobank, Promotions without implants. */
    private static GameState onItsColony(boolean m4) {
        GameState g = game(m4);
        String s = siteOf("S"), m = siteOf("M");
        factory(g, s);
        factory(g, m).colony = true;
        gwRocketAt(g, m);
        g.players.get(0).stacks.rocket.setIsoFts(3);
        return g;
    }

    @Test
    void theEnginesBarOnTheTwIsReadByTheModelAndTheTwProject() {
        BotParams on = BotParams.defaults();
        on.projects.enabled = true;
        on.projects.gw.enabled = true;
        on.projects.gw.twContract = true;
        BotParams off = BotParams.defaults();
        off.projects.enabled = true;
        off.projects.gw.enabled = true;
        GameState g = onItsColony(true);
        Player p = g.players.get(0);
        assertNull(GwProject.twBar(g, 0), "Promotions without implants: 4C7e asks for no contract either (user 2026-11-17)");
        // the bar stands in a Module 4 game with implants: Colonists with 4 different augmentations aboard, no gold-side or Exodus contract
        g.config.noPromotionImplants = null;
        CardInst colonist = CardInst.patent("M4B259", "w", Operations.newUid(g));
        colonist.aug = new ArrayList<>(List.of("engine:f", "wardens:f", "jars:f", "goo:f"));
        p.stacks.rocket.cards.add(colonist);
        StateOps.syncRocketDry(p);
        assertEquals("Promoting a GW thruster also needs a completed gold-side or Exodus contract (4C7e).", GwProject.twBar(g, 0));
        assertTrue(com.hf4all.game.engine.Promotion.options(g).stream().anyMatch(o -> GW.equals(o.card) && o.block != null), "the engine offers it blocked");

        GwRocketGoal a = new GwRocketGoal(off), b = new GwRocketGoal(on);
        PromotionsGoal pa = new PromotionsGoal(off), pb = new PromotionsGoal(on);
        ctx(off, a, pa);
        ctx(on, b, pb);
        assertTrue(a.eta(g, 0).open() && a.eta(g, 0).tw(), "the old reading: a Turn from an Operational TW (m2-s73784 P1, 22 years): " + a.eta(g, 0).line());
        assertTrue(b.eta(g, 0).open() && !b.eta(g, 0).tw(), "no TW path while the bar stands: " + b.eta(g, 0).line());
        assertTrue(b.eta(g, 0).line().contains("no TW yet"), b.eta(g, 0).line());
        assertTrue(ProjectDefs.applies("tw", g, 0, List.of(a, pa), off), "the tw project applied (\"no concrete plan\" nine times)");
        assertFalse(ProjectDefs.applies("tw", g, 0, List.of(b, pb), on), "it does not apply while the promotion is barred");
        assertTrue(pb.distance(g, 0) > pa.distance(g, 0) + 1e-9, "standing on the Colony is no step done while the bar stands");
        assertTrue(pb.boosts(g, 0, null).stream().noneMatch(x -> com.hf4all.game.bot.goals.leaf.PromoteLeaf.NAME.equals(x.to())), "no promotion asked: " + pb.boosts(g, 0, null));

        p.enterprises = new ArrayList<>(List.of(new Enterprise("M4N231", "r"))); // a gold-side contract completed
        assertNull(GwProject.twBar(g, 0), "the bar is lifted");
        assertTrue(b.eta(g, 0).tw(), "the TW path is open again: " + b.eta(g, 0).line());
        assertTrue(ProjectDefs.applies("tw", g, 0, List.of(b, pb), on));
        assertEquals(pa.distance(g, 0), pb.distance(g, 0), 1e-9);
    }

    @Test
    void withoutModuleFourNothingChanges() {
        BotParams on = BotParams.defaults();
        on.projects.enabled = true;
        on.projects.gw.enabled = true;
        on.projects.gw.twContract = true;
        on.contractPlans.twUnlockVp = 10;
        GameState g = onItsColony(false);
        assertNull(GwProject.twBar(g, 0));
        GwRocketGoal b = new GwRocketGoal(on);
        PromotionsGoal pb = new PromotionsGoal(on);
        ctx(on, b, pb);
        assertTrue(b.eta(g, 0).tw(), b.eta(g, 0).line());
        assertTrue(ProjectDefs.applies("tw", g, 0, List.of(b, pb), on));
        assertEquals(0, ContractGoal.twUnlock(g, 0, "M4N231", "r", on), 1e-9);
    }

    /** A Module 4 game with implants where the GW's promotion lacks only the contract (Colonists with 4 different augmentations aboard). */
    private static void barredByTheContractOnly(GameState g) {
        Player p = g.players.get(0);
        g.config.noPromotionImplants = null;
        CardInst colonist = CardInst.patent("M4B259", "w", Operations.newUid(g));
        colonist.aug = new ArrayList<>(List.of("engine:f", "wardens:f", "jars:f", "goo:f"));
        p.stacks.rocket.cards.add(colonist);
        StateOps.syncRocketDry(p);
    }

    @Test
    void aGoldSideOrExodusContractIsWorthTheTwItUnlocks() {
        BotParams on = BotParams.defaults();
        on.contractPlans.twUnlockVp = 10;
        GameState g = onItsColony(true);
        Player p = g.players.get(0);
        assertEquals(0, ContractGoal.twUnlock(g, 0, "M4N231", "r", on), 1e-9, "Promotions without implants: no contract is asked, none unlocks anything (0b5ba89a)");
        g.config.noPromotionImplants = null;
        assertEquals(0, ContractGoal.twUnlock(g, 0, "M4N231", "r", on), 1e-9, "with implants and no augmented Colonist the contract alone lifts nothing");
        barredByTheContractOnly(g);
        assertEquals(10, ContractGoal.twUnlock(g, 0, "M4N231", "r", on), 1e-9, "Solar Nebula Mafics, gold-side");
        assertEquals(0, ContractGoal.twUnlock(g, 0, "M4N231", "f", on), 1e-9, "its blue side lifts nothing");
        assertEquals(10, ContractGoal.twUnlock(g, 0, "M4N258", "f", on), 1e-9, "an Exodus contract on either side");
        assertEquals(0, ContractGoal.twUnlock(g, 0, "M4N232", "r", on), 1e-9, "Daedalus Starship Research scraps the GW it would unlock");
        assertEquals(0, ContractGoal.twUnlock(g, 0, "M4N231", "r", BotParams.defaults()), 1e-9, "off by default");
        g.year = 84 - 10;
        assertEquals(0, ContractGoal.twUnlock(g, 0, "M4N231", "r", on), 1e-9, "ten years left: the contract and the promotion no longer fit");
        g.year = 40;
        p.enterprises = new ArrayList<>(List.of(new Enterprise("M4N230", "r")));
        assertEquals(0, ContractGoal.twUnlock(g, 0, "M4N231", "r", on), 1e-9, "one such contract is enough");
        p.enterprises = null;
        p.stacks.rocket.cards.removeIf(c -> GW.equals(c.id));
        assertEquals(0, ContractGoal.twUnlock(g, 0, "M4N231", "r", on), 1e-9, "no GW of ours in space: nothing to unlock");
    }

    /* ---------------------------------------------------------------- GT-03: the kit leaves the working GW its supports */

    private static final String ORION = "M1W162", IN_CORE = "CG108", DD_FUSION = "CX087", KUCK = "CB060", BASALT = "CF073", PEBBLE = "CX080";

    /**
     * m1-s73047 P0: the Mini-Mag Orion (a pulsed generator, 2 Therms) works on the In-core Thermionic and its burst reactor; the Hand's Kuck
     * Mosquito and Basalt Fiber Spinning need a burst reactor too, the reactor deck's top gives none.
     */
    private static GameState sharedReactor() {
        GameState g = Fragment7Test.kitRocketAtHome(Fragment7Test.setup(), 8);
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket.cards.removeIf(c -> c.crew == null);
        p.hand.clear();
        if (p.stacks.leo != null) p.stacks.leo.cards.clear();
        for (String id : List.of(ORION, IN_CORE, DD_FUSION, KUCK, BASALT, PEBBLE, FOUNTAIN)) for (List<String> d : g.decks.values()) d.remove(id);
        p.stacks.rocket.cards.add(CardInst.patent(ORION, "b", 990811));
        p.stacks.rocket.cards.add(CardInst.patent(IN_CORE, "w", 990812));
        p.stacks.rocket.cards.add(CardInst.patent(DD_FUSION, "w", 990813));
        p.stacks.rocket.cards.add(CardInst.patent(FOUNTAIN, "b", 990814));
        StateOps.syncRocketDry(p);
        p.hand.addAll(List.of(KUCK, BASALT));
        g.decks.get("reactor").add(0, PEBBLE);
        return g;
    }

    @Test
    void theKitNeverTakesTheWorkingGwsSupports() {
        GameState g = sharedReactor();
        int me = g.current;
        assertTrue(GwRocketGoal.operational(g, me), "the GW works on the generator and its reactor");
        assertEquals(java.util.Set.of(990812, 990813), FactoryKitGoal.gwChain(g, me));
        BotParams on = BotParams.defaults();
        on.factoryNetwork.kitKeepsGw = true;
        FactoryKitGoal.Kit kit = FactoryKitGoal.kit(g, me, ctx(on));
        assertTrue(kit.cards().stream().noneMatch(o -> o.card().uid != null && FactoryKitGoal.gwChain(g, me).contains(o.card().uid)), "nothing of the GW's chain: " + FactoryKitGoal.names(kit));
        assertFalse(kit.complete(), "its own reactor is still to get: " + FactoryKitGoal.names(kit) + " " + kit.missing());
        assertEquals(List.of("reactor"), kit.missing());
    }

    /**
     * r3-s73047 P1: the Amat-catalyzed Fission-fusion (an exotic reactor, 2 Therms) works on the Penning Trap and the Magnetocaloric
     * Refrigerator - a radiator that itself needs an electric generator. That generator is no card of the GW's own chain, yet without it
     * the GW is 2 Therms short.
     */
    @Test
    void whatTheGwsRadiatorRunsOnIsKeptToo() {
        String amat = "M1W157", penning = "CX086", fridge = "CD099", cascade = "CG106";
        GameState g = Fragment7Test.kitRocketAtHome(Fragment7Test.setup(), 8);
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket.cards.removeIf(c -> c.crew == null);
        for (String id : List.of(amat, penning, fridge, cascade)) for (List<String> d : g.decks.values()) d.remove(id);
        p.stacks.rocket.cards.add(CardInst.patent(amat, "b", 990821));
        p.stacks.rocket.cards.add(CardInst.patent(penning, "w", 990822));
        p.stacks.rocket.cards.add(CardInst.patent(fridge, "w", 990823));
        p.stacks.rocket.cards.add(CardInst.patent(cascade, "w", 990824));
        StateOps.syncRocketDry(p);
        assertTrue(GwRocketGoal.operational(g, me), "the GW works");
        assertEquals(java.util.Set.of(990822), FactoryKitGoal.gwChain(g, me), "its own chain: the reactor");
        assertEquals(java.util.Set.of(990822, 990824), FactoryKitGoal.gwKept(g, me), "and the generator its radiator runs on");
    }

    /* ---------------------------------------------------------------- GT-07, GT-09 */

    @Test
    void aBuiltPlansFlightTakesTheFlareShelterWhenTheLeafOffersOne() {
        BotParams params = BotParams.defaults();
        com.hf4all.game.bot.goals.leaf.AquasLeaf src = new com.hf4all.game.bot.goals.leaf.AquasLeaf(params);
        com.hf4all.game.bot.MacroAction plain = com.hf4all.game.bot.MacroAction.of("fly the rocket to Phoebe", src, com.hf4all.game.bot.Cmd.of("events.endTurn"));
        com.hf4all.game.bot.MacroAction shelter = com.hf4all.game.bot.MacroAction.of("fly the rocket to Phoebe" + GwPlanBuilder.SHELTER + "Hygiea", src, com.hf4all.game.bot.Cmd.of("events.endTurn"));
        assertEquals(shelter, GwPlanBuilder.sheltered(List.of(plain, shelter)), "the leg to the shelter");
        assertEquals(plain, GwPlanBuilder.sheltered(List.of(plain)), "no flare due: the plain leg");
        assertEquals(plain, GwPlanBuilder.leg(List.of(plain, shelter), params), "off by default: the leaf's first proposal, as before");
        params.projects.gw.shelterFirst = true;
        assertEquals(shelter, GwPlanBuilder.leg(List.of(plain, shelter), params));
    }

    /** r5-s73047 P1 Y63: a factory plan sold the Black-Side radiator the Operational GW worked on (5 Aquas at its stock price). */
    @Test
    void theWorkingGwsBlackSideSupportIsNotForSale() {
        BotParams on = BotParams.defaults();
        on.economy.blackSaleKeepsHeld = true;
        GameState g = game(false);
        factory(g, siteOf("S")); // an S Factory of ours: the Black-Side S cards have a stock price
        gwRocketAt(g, StateOps.bankNode(g.players.get(0)));
        GwRocketGoal gw = new GwRocketGoal(on);
        GoalContext c = ctx(on, gw);
        Player p = g.players.get(0);
        CardInst fountain = p.stacks.rocket.cards.stream().filter(x -> FOUNTAIN.equals(x.id)).findFirst().orElseThrow();
        assertTrue(gw.reservedUids(g, 0).contains(fountain.uid), "the radiator the GW works on is held: " + gw.reservedUids(g, 0));
        java.util.function.Function<BotParams, List<String>> sales = prm -> {
            com.hf4all.game.bot.goals.leaf.AquasLeaf leaf = new com.hf4all.game.bot.goals.leaf.AquasLeaf(prm);
            leaf.begin(c);
            return leaf.propose(g, 0, c).stream().map(com.hf4all.game.bot.MacroAction::label).filter(l -> l.startsWith("sell the Black-Side")).toList();
        };
        List<String> held = sales.apply(on), open = sales.apply(BotParams.defaults());
        assertTrue(held.stream().noneMatch(l -> l.contains("Thermochemical Heatsink Fountain")), "not for sale: " + held);
        org.junit.jupiter.api.Assumptions.assumeTrue(com.hf4all.game.engine.Operations.blackSalePrice(g, fountain) != null, "the Free Market buys it here");
        assertTrue(open.stream().anyMatch(l -> l.contains("Thermochemical Heatsink Fountain")), "the old reading offered it: " + open);
    }

    /* ---------------------------------------------------------------- GT-11: the GW's dome type in the type plan */

    /** Round j1: 5 of 7 seats with an Operational GW never built a Factory of its dome type. Salt-water Zubrin's dome is M. */
    @Test
    void theGwsDomeTypeIsPulledWhileNoFactoryOfOursIsOfIt() {
        BotParams off = BotParams.defaults(), on = BotParams.defaults();
        on.factoryNetwork.planGwDomeOp = 6;
        GameState g = game(false);
        String s = siteOf("S");
        factory(g, s);
        gwRocketAt(g, s);
        assertEquals("M", TypePlan.gwDomeNeed(g, 0, on), "the GW in space, its dome M, no M Factory of ours");
        assertNull(TypePlan.gwDomeNeed(g, 0, off), "off by default");
        Double m0 = TypePlan.scores(g, 0, null, off).get("M"), m1 = TypePlan.scores(g, 0, null, on).get("M");
        org.junit.jupiter.api.Assumptions.assumeTrue(m0 != null && m1 != null, "an open M Site");
        assertEquals(m0 + 6, m1, 1e-9, "the term on top of the type's score");
        assertEquals(TypePlan.scores(g, 0, null, off).get("V"), TypePlan.scores(g, 0, null, on).get("V"), 1e-9, "another type unchanged");
        factory(g, siteOf("M"));
        assertNull(TypePlan.gwDomeNeed(g, 0, on), "an M Factory of ours: the dome's place is there");
        g.year = 84 - 10;
        StateOps.site(g, siteOf("M")).factory = false;
        assertNull(TypePlan.gwDomeNeed(g, 0, on), "too late for the Factory, its Colony and the promotion");
    }

    /* ---------------------------------------------------------------- GT-12: the TW project built from the GW model */

    /** j1-s53921 P0 (no contract bar): the GW on its way to its dome Colony, the greedy tw search found nothing for 18 years. */
    @Test
    void theTwBuilderPromotesOnTheColonyAndFliesThereFromElsewhere() {
        BotParams on = BotParams.defaults();
        on.projects.enabled = true;
        on.projects.gw.enabled = true;
        // the Levitated Dipole (1 Therm; its TW Dusty Plasma 3 Therms, dome S) with the 6-Therm radiator on our S Colony: both work there
        String dipole = "M1W158";
        GameState g = game(true); // Promotions without implants: no bar
        for (List<String> d : g.decks.values()) d.remove(dipole);
        String s = siteOf("S");
        factory(g, s).colony = true;
        gwRocketAt(g, s);
        g.players.get(0).stacks.rocket.cards.replaceAll(x -> GW.equals(x.id) ? CardInst.patent(dipole, "b", x.uid) : x);
        StateOps.syncRocketDry(g.players.get(0));
        assertTrue(GwRocketGoal.operational(g, 0));
        GwRocketGoal gw = new GwRocketGoal(on);
        GoalContext c = ctx(on, gw, new PromotionsGoal(on));
        com.hf4all.game.bot.MacroAction a = GwPlanBuilder.nextTw(gw, g, 0, c, on);
        assertNotNull(a, "a step on the Colony of its dome");
        assertTrue(a.label().startsWith("promote"), "the promotion where the engine offers it: " + a.label());
        g.turn.op = "fundraise";
        com.hf4all.game.bot.MacroAction later = GwPlanBuilder.nextTw(gw, g, 0, c, on);
        assertTrue(later == null || !later.label().startsWith("promote"), "the Operation used: no promotion this Turn");
        g.turn.op = null;
        g.players.get(0).stacks.rocket.cards.replaceAll(x -> dipole.equals(x.id) ? CardInst.patent(x.id, "p", x.uid) : x);
        assertTrue(GwRocketGoal.promotedTw(g, 0));
        com.hf4all.game.bot.MacroAction after = GwPlanBuilder.nextTw(gw, g, 0, c, on);
        assertTrue(after == null || !after.label().startsWith("promote"), "promoted: the Purple-Side's supports, no second promotion: " + (after == null ? "-" : after.label()));
    }

    /* ---------------------------------------------------------------- GT-14: the promotion before the mandatory isotope refuel */

    /** nb-s94417-y48 P1: on its D Colony, an iso Factory of ours, with the promotion offered - three refuels Y48-Y50, the promotion Y51. */
    @Test
    void theMandatoryIsotopeRefuelWaitsForTheOfferedPromotion() {
        BotParams on = BotParams.defaults();
        on.projects.gw.promoteFirst = true;
        String flywheel = "CG111"; // a pulsed generator: the Zubrin-GDM works with it
        GameState g = game(true);
        for (List<String> d : g.decks.values()) d.remove(flywheel);
        String m = siteOf("M");
        Site site = factory(g, m);
        site.colony = true;
        gwRocketAt(g, m);
        Player p = g.players.get(0);
        p.stacks.rocket.cards.add(CardInst.patent(flywheel, "w", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        p.isoStd = "M";
        assertEquals(GwRocketGoal.MIN_ISOTOPE_FTS, GwRocketGoal.isotopeTarget(g, p.stacks.rocket), "it burns isotopes, none aboard");
        assertTrue(Operations.isotopeRefuelOn(g, p, m), "our Factory of the iso-standard: the refuel is there");
        assertTrue(com.hf4all.game.bot.goals.leaf.PromoteLeaf.promotable(g, 0, on), "the promotion is offered on our M Colony");

        com.hf4all.game.bot.Simulator first = new com.hf4all.game.bot.Simulator(g, 0, on);
        assertFalse(com.hf4all.game.bot.FreeActions.isotopeRefuel(first, on), "the promotion takes this Turn's Operation");
        assertNull(first.state().turn.op);
        com.hf4all.game.bot.Simulator old = new com.hf4all.game.bot.Simulator(g, 0, BotParams.defaults());
        assertTrue(com.hf4all.game.bot.FreeActions.isotopeRefuel(old, BotParams.defaults()), "off: the refuel first, as before");

        site.colony = false; // no place to promote: the refuel as before
        assertFalse(com.hf4all.game.bot.goals.leaf.PromoteLeaf.promotable(g, 0, on));
        assertTrue(com.hf4all.game.bot.FreeActions.isotopeRefuel(new com.hf4all.game.bot.Simulator(g, 0, on), on));

        site.colony = true; // a TW none of ours works there: no wait for it (change 301)
        p.stacks.rocket.cards.removeIf(x -> flywheel.equals(x.id));
        StateOps.syncRocketDry(p);
        assertFalse(com.hf4all.game.bot.goals.leaf.PromoteLeaf.promotable(g, 0, on), "Zubrin-GDM needs a pulsed generator none of ours gives");
    }
    /* ---------------------------------------------------------------- GT-15: the Belt Roll on what the working GW needs, for the planner */

    /** bg2-s94417-y54 P1 Y54: the plain plan's Belt Roll (p 0.67) could ablate the GW's support; GT-15 reads it from the trial's rolls. */
    @Test
    void aBeltRollOnTheWorkingGwsSupportIsRead() {
        GameState g = game(true);
        gwRocketAt(g, siteOf("M"));
        String support = com.hf4all.game.engine.Cards.stats(CardInst.patent(FOUNTAIN, "b", 0)).name;
        String gw = com.hf4all.game.engine.Cards.stats(CardInst.patent(GW, "b", 0)).name;
        List<com.hf4all.game.model.SimHooks.RiskEntry> r = List.of(new com.hf4all.game.model.SimHooks.RiskEntry("Glitch Roll", 1.0, support),
                new com.hf4all.game.model.SimHooks.RiskEntry("Belt Roll", 0.667, "Vatican Observers, " + support));
        assertEquals("Belt Roll p=0.67: " + support, GwRocketGoal.beltTakes(g, 0, r, 0, 0.34), "the Belt Roll, not the glitch");
        assertNull(GwRocketGoal.beltTakes(g, 0, r, 2, 0.34), "only the trial's own rolls");
        assertNull(GwRocketGoal.beltTakes(g, 0, r, 0, 0.7), "below the guard's probability");
        assertNull(GwRocketGoal.beltTakes(g, 0, List.of(new com.hf4all.game.model.SimHooks.RiskEntry("Belt Roll", 1.0, "Vatican Observers")), 0, 0.34),
                "a card the GW does not need");
        assertNotNull(GwRocketGoal.beltTakes(g, 0, List.of(new com.hf4all.game.model.SimHooks.RiskEntry("Belt Roll", 0.5, gw)), 0, 0.34), "the GW itself");
        assertEquals(java.util.Set.of(gw, support), GwRocketGoal.neededNames(g, 0), "GT-15b: what the working GW needs");
        g.players.get(0).stacks.rocket.cards.removeIf(c -> FOUNTAIN.equals(c.id));
        assertTrue(GwRocketGoal.neededNames(g, 0).isEmpty(), "not Operational: nothing at stake");
        assertNull(GwRocketGoal.beltTakes(g, 0, r, 0, 0.34), "a GW not Operational: nothing to guard");
    }
    /* ---------------------------------------------------------------- GT-16: the GW card we make and promote */

    /** k1-s72261 P0 Y54: Factories S and V, Amat (made S, dome D) on top, Levitated Dipole (made V, dome S) below - the dome preference cycles past Amat. */
    @Test
    void theGwChoicePrefersACardWeMakeAndPromote() {
        BotParams on = BotParams.defaults();
        on.projects.gw.domeFirst = true;
        BotParams off = BotParams.defaults();
        String amat = "M1W157", dipole = "M1W158";
        GameState g = game(true);
        for (List<String> d : g.decks.values()) { d.remove(amat); d.remove(dipole); }
        g.decks.put(com.hf4all.game.engine.Isotope.DECK, new ArrayList<>(List.of(amat, dipole)));
        Site s = factory(g, siteOf("S"));
        factory(g, siteOf("V"));
        GwRocketGoal a = new GwRocketGoal(off), b = new GwRocketGoal(on);
        GoalContext ca = ctx(off, a), cb = ctx(on, b);
        assertTrue(GwRocketGoal.domeOurs(g, 0, dipole), "its dome S: our S Factory");
        assertFalse(GwRocketGoal.domeOurs(g, 0, amat), "its dome D: none of ours");
        assertTrue(GwRocketGoal.madeAndDome(g, 0, cb, dipole));
        assertFalse(GwRocketGoal.madeAndDome(g, 0, cb, amat), "made at our S Factory, promoted nowhere of ours");
        assertTrue(GwRocketGoal.domePref(g, 0, on, cb));
        assertFalse(GwRocketGoal.domePref(g, 0, off, ca), "off");
        assertTrue(GwRocketGoal.domeSkipsTop(g, 0, on, cb), "Amat on top: cycled past");
        assertFalse(GwRocketGoal.domeSkipsTop(g, 0, off, ca));
        String lineOn = b.eta(g, 0).line(), lineOff = a.eta(g, 0).line();
        assertTrue(lineOn.contains("cycle the GW deck"), lineOn);
        assertTrue(lineOff.contains("research Amat-catalyzed Fission-fusion first"), lineOff);
        g.players.get(0).hand.add(amat);
        g.decks.get(com.hf4all.game.engine.Isotope.DECK).remove(amat);
        assertTrue(b.toSell(g, 0, amat), "in the Hand: the cycle's card to sell");
        assertFalse(a.toSell(g, 0, amat), "off: our S Factory makes it, kept");
        s.factory = false; // no S Factory: Levitated Dipole is promoted nowhere of ours either - the preference holds no card
        assertFalse(GwRocketGoal.domePref(g, 0, on, cb));
        assertFalse(b.toSell(g, 0, amat) && !a.toSell(g, 0, amat), "without a card to prefer, on reads as off");
    }
    /* ---------------------------------------------------------------- GT-19: the type plan's pull to a type that makes and promotes a GW */

    /** k3a-s95361: Factories C only, Dense Plasma (D/D) in the GW deck - one D Factory makes the GW and promotes it. */
    @Test
    void theTypePlanPullsToATypeThatMakesAndPromotesAGw() {
        BotParams on = BotParams.defaults();
        on.factoryNetwork.planGwPair = 3;
        BotParams off = BotParams.defaults();
        String plasma = "M1W160", dipole = "M1W158";
        GameState g = game(true);
        for (List<String> d : g.decks.values()) { d.remove(plasma); d.remove(dipole); }
        g.decks.put(com.hf4all.game.engine.Isotope.DECK, new ArrayList<>(List.of(plasma, dipole)));
        for (Player p : g.players) p.hand.removeIf(id -> com.hf4all.game.engine.Isotope.DECK.equals(GameData.get().cards.deckOf(id)));
        java.util.Map<String, Double> a = TypePlan.gwValue(g, 0, off), b = TypePlan.gwValue(g, 0, on);
        assertEquals(off.factoryNetwork.planGwDeck, a.get("D"), 1e-9, "off: a deck card's share");
        assertEquals(off.factoryNetwork.planGwDeck + 3, b.get("D"), 1e-9, "Dense Plasma is made and promoted at D");
        assertEquals(b.get("V"), a.get("V"), 1e-9, "Levitated Dipole's dome S: no Factory of ours");
        factory(g, siteOf("S"));
        assertEquals(off.factoryNetwork.planGwDeck + 3, TypePlan.gwValue(g, 0, on).get("V"), 1e-9, "our S Factory promotes it");
        g.year = 60; // 24 years left: too late for the pair
        assertEquals(TypePlan.gwValue(g, 0, off), TypePlan.gwValue(g, 0, on));
        // GT-19b: no Factory of ours makes any deck card - every maker type pulled (the S Factory makes neither Plasma D nor the Dipole V)
        g.year = 40;
        BotParams need = BotParams.defaults();
        need.factoryNetwork.planGwNeed = 4;
        java.util.Map<String, Double> n = TypePlan.gwValue(g, 0, need);
        assertEquals(off.factoryNetwork.planGwDeck + 4, n.get("D"), 1e-9, "Dense Plasma's maker");
        assertEquals(off.factoryNetwork.planGwDeck + 4, n.get("V"), 1e-9, "the Dipole's maker");
        factory(g, siteOf("V")); // a Factory of ours makes the Dipole: the project is open, no need pull
        assertEquals(off.factoryNetwork.planGwDeck, TypePlan.gwValue(g, 0, need).get("D"), 1e-9);
    }
    /* ---------------------------------------------------------------- GT-20: a deck card our Factory makes before a Hand card only the plan makes */

    /** k3a-s84234 P0 Y62-Y65: our V Factories, Levitated Dipole (V) on top, Spheromak (H, the plan's type) kept in the Hand as the GW. */
    @Test
    void aHandGwOnlyThePlanMakesIsSoldForADeckCardOurFactoryMakes() {
        BotParams on = BotParams.defaults();
        on.projects.gw.ownMakerFirst = true;
        BotParams off = BotParams.defaults();
        String sphero = "M1W161", dipole = "M1W158";
        GameState g = game(true);
        for (List<String> d : g.decks.values()) { d.remove(sphero); d.remove(dipole); }
        g.decks.put(com.hf4all.game.engine.Isotope.DECK, new ArrayList<>(List.of(dipole)));
        g.players.get(0).hand.add(sphero);
        Site v = factory(g, siteOf("V"));
        if (g.players.get(0).stacks.rocket == null) g.players.get(0).stacks.rocket = Stack.at(siteOf("V")); // the goal needs a Rocket
        Site h = StateOps.site(g, siteOf("H"));
        h.claim = 0; // our H Claim: the plan heads for H
        GwRocketGoal a = new GwRocketGoal(off), b = new GwRocketGoal(on);
        ctx(off, a);
        GoalContext cb = ctx(on, b);
        assertTrue(a.planTypes(g, 0).contains("H"), "the plan makes Spheromak");
        assertFalse(a.toSell(g, 0, sphero), "off: the plan's type keeps it");
        assertTrue(b.toSell(g, 0, sphero), "on: our V Factory makes the Dipole of the deck");
        assertTrue(b.sellBlocks(g, 0, sphero), "Spheromak holds the one GW slot (1A4)");
        assertTrue(b.active(g, 0), "the goal stays awake to sell it");
        assertTrue(b.boosts(g, 0, cb).stream().anyMatch(x -> x.note() != null && x.note().startsWith("sell Spheromak")), "its sale is asked");
        BotParams free = BotParams.defaults(); // GT-21: the free discard (G6) instead of the sale
        free.projects.gw.ownMakerFirst = true;
        free.projects.gw.freeDiscard = true;
        GwRocketGoal f = new GwRocketGoal(free);
        GoalContext cf = ctx(free, f);
        assertTrue(f.boosts(g, 0, cf).stream().anyMatch(x -> com.hf4all.game.bot.goals.leaf.DiscardCardLeaf.NAME.equals(x.to()) && "yes".equals(x.params().get("free"))),
                "the discard to the deck's bottom, a free action");
        com.hf4all.game.bot.goals.leaf.DiscardCardLeaf leaf = new com.hf4all.game.bot.goals.leaf.DiscardCardLeaf(java.util.Map.of("card", sphero, "free", "yes"), free);
        g.turn.op = "research"; // with this Turn's Operation spent too
        assertTrue(leaf.propose(g, 0, cf).stream().anyMatch(m -> m.label().startsWith("discard Spheromak")), "G6: a free action");
        g.turn.op = null;
        v.factory = false; // no deck card a Factory of ours makes: the plan's card is kept
        assertFalse(b.toSell(g, 0, sphero));
    }
    /* ---------------------------------------------------------------- GT-22: the card's Turns and the card-free lead side by side */

    /** IP-B01 (j2-s63980 P0): the deck cycled while the Rocket could fly to the maker - the larger of the two, not their sum. */
    @Test
    void theDeckCycleAndTheFlightToTheMakerRunSideBySide() {
        BotParams on = BotParams.defaults();
        on.projects.gw.cardOverlap = true;
        BotParams off = BotParams.defaults();
        String sphero = "M1W161", dipole = "M1W158";
        GameState g = game(true);
        for (List<String> d : g.decks.values()) { d.remove(sphero); d.remove(dipole); }
        g.decks.put(com.hf4all.game.engine.Isotope.DECK, new ArrayList<>(List.of(sphero, dipole)));
        for (Player p : g.players) p.hand.removeIf(id -> com.hf4all.game.engine.Isotope.DECK.equals(GameData.get().cards.deckOf(id)));
        factory(g, siteOf("V"));
        GwRocketGoal a = new GwRocketGoal(off), b = new GwRocketGoal(on);
        ctx(off, a);
        ctx(on, b);
        GwProject.Eta ea = a.eta(g, 0), eb = b.eta(g, 0);
        assertTrue(ea.open() && eb.open(), ea.line() + " | " + eb.line());
        assertTrue(ea.line().contains("cycle the GW deck"), ea.line());
        assertTrue(eb.turns() < ea.turns() - 1e-9, "the flight to the V Factory runs while the deck is cycled: " + ea.turns() + " -> " + eb.turns());
        assertTrue(eb.turns() >= ea.turns() - ea.card() - 1e-9, "the overlap is at most the card's Turns: " + ea.card());
    }
}
