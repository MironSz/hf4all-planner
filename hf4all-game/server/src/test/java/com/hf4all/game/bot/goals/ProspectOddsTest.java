package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The user's formula of 2026-11-04 ({@link ProspectOdds}): the numbers agreed, and only the Sites the engine lets the kit prospect. */
class ProspectOddsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final Currency CUR = new Currency(BotParams.defaults());
    private static final double STAKE = BotParams.defaults().factoryNetwork.prospectStake;

    private static ProspectOdds.Roll site(String id, int size, int mod, int rerolls) {
        return new ProspectOdds.Roll(id, size >= 6 ? 1 : ProspectOdds.chance(size, mod), rerolls, ProspectOdds.sizeWorth(size));
    }

    /** The rank's term: 0 is a sure Size 6. */
    private static double term(ProspectOdds.Roll... rolls) {
        return ProspectOdds.read(List.of(rolls), false, false).price(CUR, STAKE) / CUR.vp(1);
    }

    @Test
    void aSize1AtAnEvenChanceIsAsTemptingAsASize6() {
        assertEquals(0, term(site("six", 6, 0, 0)), 1e-9, "a sure Size 6");
        assertEquals(0, term(site("one", 1, -2, 0)), 1e-9, "Size 1 at 50%");
        assertTrue(term(site("one", 1, -3, 0)) < 0, "Size 1 above 50% beats it");
    }

    @Test
    void theTableAgreedWithTheUser() {
        assertEquals(0, term(site("a", 5, 0, 0)), 1e-9);
        assertEquals(0.133, term(site("a", 4, 0, 0)), 1e-3);
        assertEquals(0.4, term(site("a", 3, 0, 0)), 1e-9);
        assertEquals(0.8, term(site("a", 2, 0, 0)), 1e-9);
        assertEquals(1.333, term(site("a", 1, 0, 0)), 1e-3);
        // A buggy's reroll on the roll.
        assertEquals(-0.333, term(site("a", 5, 0, 1)), 1e-3);
        assertEquals(-0.489, term(site("a", 4, 0, 1)), 1e-3);
        assertEquals(-0.4, term(site("a", 3, 0, 1)), 1e-9);
        assertEquals(0, term(site("a", 2, 0, 1)), 1e-9);
        assertEquals(0.778, term(site("a", 1, 0, 1)), 1e-3);
    }

    @Test
    void manySmallSitesAddUp() {
        assertEquals(0.236, term(site("a", 1, 0, 0), site("b", 1, 0, 0), site("c", 1, 0, 0)), 1e-3, "Karin, three Size 1");
        assertEquals(-0.22, term(site("a", 1, 0, 0), site("b", 1, 0, 0), site("c", 1, 0, 0), site("d", 1, 0, 0)), 1e-2, "four Size 1 beat a Size 6");
    }

    @Test
    void aSiteWeCannotLandOnGivesAClaimButNoValue() {
        ProspectOdds.Roll landable = site("small", 1, 0, 0);
        ProspectOdds.Roll heavy = new ProspectOdds.Roll("big", 1, 0, 0);
        ProspectOdds.Reading r = ProspectOdds.read(List.of(heavy, landable), false, false);
        assertEquals(2.0 / 6, r.q(), 1e-9, "the sure Claim on the heavy Site does not pay the Factory");
        assertEquals(1.0, r.pAny(), 1e-9);
        assertEquals(1.0 / 6, r.pLand(), 1e-9);
        assertEquals("small", r.best());
    }

    @Test
    void theRerollsGoToTheBestTargetThatCanFail() {
        ProspectOdds.Roll six = site("six", 6, 0, 0), one = site("one", 1, 0, 0), three = site("three", 3, 0, 0);
        double p = 1 - Math.pow(5.0 / 6, 2);
        ProspectOdds.Reading nanites = ProspectOdds.read(List.of(six, three, one), true, false);
        assertEquals(2 * p + 1.6 * 0.5 * (1 - p) + 0.5 * (1 - p), nanites.q(), 1e-9, "the reroll on Size 1, then Size 3, then the sure Size 6");
        assertEquals(1, nanites.pAny(), 1e-9);
        assertEquals("one", nanites.best(), "Size 1 has the highest V");
        assertEquals(2 * p, ProspectOdds.read(List.of(one), true, false).q(), 1e-9);
        assertEquals(2 * p, ProspectOdds.read(List.of(one), false, true).q(), 1e-9, "the Blink Telescope on the first Site");
        assertEquals(2 / 6.0, ProspectOdds.read(List.of(one), false, false).q(), 1e-9);
    }

    /** The kit's ISRU decides the targets: the same Space, ten Sites at ISRU 0, Karin alone at ISRU 2, Karin B alone at ISRU 3. */
    @Test
    void onlyTheSitesTheEngineLetsTheKitProspectEnter() {
        assertEquals(10, reading(RaygunClusterTest.KIT, "384").targets().size());
        List<String> atTwo = reading(laser("CB065", "w"), "384").targets();
        assertEquals(3, atTwo.size(), "Karin A, B, C: " + atTwo);
        List<String> atThree = reading(laser("CB067", "w"), "384").targets();
        assertEquals(1, atThree.size(), "Karin B: " + atThree);
        assertTrue(reading(RaygunClusterTest.KIT, "384").q() > reading(laser("CB065", "w"), "384").q(), "ISRU 0: the cluster is worth more");
    }

    /** Divining Nubots aboard: -1 ISRU, one more Site type in reach than the bare card's rating says (the kit's ISRU follows the engine). */
    @Test
    void anAssayCardAboardLowersTheKitsIsru() {
        List<String[]> nubots = new ArrayList<>(laser("CB067", "w"));
        nubots.add(new String[]{"CF073", "b"});
        ProspectOdds.Reading r = reading(nubots, "384");
        assertEquals(3, r.targets().size(), "ISRU 3 - 1 reaches all of Karin: " + r.targets());
    }

    /** A Foamed Nickel (-1 to Colocated Size Rolls) flying along counts before the kit is there. */
    @Test
    void aSizeRollCardAboardCountsBeforeTheFlight() {
        List<String[]> nickel = new ArrayList<>(RaygunClusterTest.KIT);
        nickel.add(new String[]{"CF074", "b"});
        ProspectOdds.Reading with = reading(nickel, "384"), without = reading(RaygunClusterTest.KIT, "384");
        assertEquals(without.targets().size(), with.targets().size());
        assertTrue(with.q() >= without.q());
        assertTrue(with.x() + with.pAny() > without.x() + without.pAny() + 1 - 1e-9, "one more face on each of the ten rolls: " + without + " -> " + with);
    }

    /** The Nanites of the Black Lorentz Microprobe are the engine's flag on the option: the Operation's best target gains the reroll. */
    @Test
    void theNanitesOfTheCardCount() {
        ProspectOdds.Reading nanites = reading(laser("CB067", "b"), "384"), plain = reading(laser("CB067", "w"), "384");
        assertTrue(nanites.q() > plain.q(), plain + " -> " + nanites);
    }

    /** T: a Size 6 of the type we hold most is worth 1; of a type we hold none of, 1 / (1 + most). */
    @Test
    void theCardsOfTheSitesTypeDecide() {
        GameState g = RaygunClusterTest.scenario(RaygunClusterTest.KIT, 10);
        int me = g.current;
        Player p = g.players.get(me);
        Map<String, Integer> types = ProspectOdds.typeCounts(g, me);
        int top = types.values().stream().mapToInt(n -> n).max().orElse(0);
        FactoryKitGoal.Kit kit = FactoryKitGoal.kitIn(g, me, p.stacks.rocket, "earth");
        ProspectOdds odds = ProspectOdds.planned(g, me, kit, p.stacks.rocket.cards);
        int seen = 0;
        for (GameMap.Node n : GameData.get().map.sites()) {
            if (n.size < 6 || Operations.isLuna(n.id)) continue;
            ProspectOdds.Reading r = odds.read(n.id, t -> t.id.equals(n.id));
            if (!r.targets().contains(n.id)) continue;
            assertEquals((1.0 + types.getOrDefault(n.spec, 0)) / (1.0 + top), r.q(), 1e-9, n.id + " " + n.spec);
            seen++;
        }
        assertTrue(seen > 0, "a Size 6 Site for the kit");
    }

    /** The order the leaf sends: the best Claim that can fail first (the Blink Telescope's first Site), the sure ones last. */
    @Test
    void theLeafSendsTheBestTargetThatCanFailFirst() {
        GameState g = RaygunClusterTest.scenario(RaygunClusterTest.KIT, 10);
        int me = g.current;
        GameMap map = GameData.get().map;
        List<String> ids = new ArrayList<>(List.of("383", "382", "381"));
        List<String> order = ProspectOdds.order(g, me, "384", ids, true, t -> true);
        assertEquals(3, order.size());
        for (int i = 1; i < order.size(); i++) {
            GameMap.Node a = map.node(order.get(i - 1)), b = map.node(order.get(i));
            assertFalse(Operations.sureProspect(a) && !Operations.sureProspect(b), order.toString());
        }
    }

    private static ProspectOdds.Reading reading(List<String[]> kit, String node) {
        GameState g = RaygunClusterTest.scenario(kit, 10);
        int me = g.current;
        Player p = g.players.get(me);
        FactoryKitGoal.Kit k = FactoryKitGoal.kitIn(g, me, p.stacks.rocket, GameData.get().map.zoneOf(node));
        assertNotNull(k, "the kit works");
        return ProspectOdds.planned(g, me, k, p.stacks.rocket.cards).read(node, t -> true);
    }

    /** The scenario's kit with another laser instead of the Quantum Cascade. */
    private static List<String[]> laser(String id, String side) {
        List<String[]> out = new ArrayList<>();
        for (String[] c : RaygunClusterTest.KIT) out.add("CB065".equals(c[0]) ? new String[]{id, side} : c);
        return out;
    }
}
