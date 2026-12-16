package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.data.Rules;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Site;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Change 102: a Factory of a type we own costs vp(duplicateTypePenalty) more, in full in its zone, falling linearly to none 3 zones away. */
class DuplicateTypeTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    /** A free Site of {@code spec} {@code zones} heliocentric zones from {@code from}, or null. */
    private static String siteAt(GameState g, String from, String spec, int zones) {
        GameMap map = GameData.get().map;
        Rules rules = GameData.get().rules;
        int z = rules.zoneIndex(map.zoneOf(from));
        for (GameMap.Node n : map.sites())
            if (!n.id.equals(from) && spec.equals(n.spec) && Math.abs(rules.zoneIndex(map.zoneOf(n.id)) - z) == zones) return n.id;
        return null;
    }

    @Test
    void thePenaltyFallsWithTheZonesToOurFactoryOfTheType() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        GameMap map = GameData.get().map;
        String icarion = map.sites().stream().filter(n -> "Icarion".equals(map.name(n.id))).map(n -> n.id).findFirst().orElseThrow();
        String spec = map.node(icarion).spec;
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        Currency cur = new Currency(PARAMS);
        String same = siteAt(g, icarion, spec, 0), one = siteAt(g, icarion, spec, 1), three = siteAt(g, icarion, spec, 3);
        assertNotNull(same);
        assertEquals(0, goal.duplicatePenalty(g, me, same), 1e-9, "no Factory of ours yet");
        Site s = StateOps.site(g, icarion);
        s.claim = me;
        s.factory = true;
        assertEquals(cur.vp(PARAMS.factoryNetwork.duplicateTypePenalty), goal.duplicatePenalty(g, me, same), 1e-9, "the same zone: in full");
        if (one != null) assertEquals(cur.vp(PARAMS.factoryNetwork.duplicateTypePenalty * 2 / 3.0), goal.duplicatePenalty(g, me, one), 1e-9, "one zone away");
        if (three != null) assertEquals(0, goal.duplicatePenalty(g, me, three), 1e-9, "three zones away: none");
        String other = map.sites().stream().filter(n -> n.spec != null && !spec.equals(n.spec)).map(n -> n.id).findFirst().orElseThrow();
        assertEquals(0, goal.duplicatePenalty(g, me, other), 1e-9, "another type");
        assertNotNull(one != null ? one : three, "the map has a Site of the type a zone or three away");
    }

    /**
     * OT-16 (the user's rule of 2026-11-19): while our Factories have fewer than fewTypes types, a Site of a type we own costs fewTypesPenalty
     * whatever the zone (x2-s43147 P0: C C C V, "a very bad game"); with fewTypes types the zone rule as before.
     */
    @Test
    void aTypeWeOwnCostsTheBigPenaltyUntilWeOwnFourTypes() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        GameMap map = GameData.get().map;
        String icarion = map.sites().stream().filter(n -> "Icarion".equals(map.name(n.id))).map(n -> n.id).findFirst().orElseThrow();
        String spec = map.node(icarion).spec;
        BotParams on = BotParams.defaults();
        on.factoryNetwork.fewTypesPenalty = 10;
        FactoryNetworkGoal goal = new FactoryNetworkGoal(on);
        Currency cur = new Currency(on);
        String three = siteAt(g, icarion, spec, 3);
        String other = map.sites().stream().filter(n -> n.spec != null && !spec.equals(n.spec)).map(n -> n.id).findFirst().orElseThrow();
        Site s = StateOps.site(g, icarion);
        s.claim = me;
        s.factory = true;
        assertEquals(1, FactoryNetworkGoal.ownedTypes(g, me));
        String one = siteAt(g, icarion, spec, 1);
        if (one != null) assertEquals(cur.vp(10), goal.duplicatePenalty(g, me, one), 1e-9, "one zone away: the big penalty over the zone rule's");
        if (three != null) assertEquals(cur.vp(10), goal.duplicatePenalty(g, me, three), 1e-9, "three zones away: the big penalty all the same");
        assertNotNull(one != null ? one : three, "a Site of the type a zone or three away");
        assertEquals(0, goal.duplicatePenalty(g, me, other), 1e-9, "a type we lack: none");
        // three more types of ours: the zone rule as before
        java.util.Set<String> types = new java.util.HashSet<>(java.util.List.of(spec));
        for (GameMap.Node n : map.sites()) {
            if (types.size() >= 4 || n.spec == null || types.contains(n.spec) || !TypePlan.TYPES.contains(n.spec)) continue;
            Site t = StateOps.site(g, n.id);
            t.claim = me;
            t.factory = true;
            types.add(n.spec);
        }
        assertEquals(4, FactoryNetworkGoal.ownedTypes(g, me));
        if (three != null) assertEquals(0, goal.duplicatePenalty(g, me, three), 1e-9, "four types: three zones away none again");
    }

    /**
     * OT-18 (the hub's ask of 2026-11-19, z1-s57778 P1: a V laser and two D comets at p 0.17 Bust against a sure C): with fewTypesByChance a
     * Site of a type we lack costs (1 - p) of fewTypesPenalty, p = 1 / tries - so it gains only p x the penalty over a type we own.
     */
    @Test
    void aTypeWeLackGainsThePenaltyTimesItsClaimChance() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        GameMap map = GameData.get().map;
        String icarion = map.sites().stream().filter(n -> "Icarion".equals(map.name(n.id))).map(n -> n.id).findFirst().orElseThrow();
        String spec = map.node(icarion).spec;
        String other = map.sites().stream().filter(n -> n.spec != null && !spec.equals(n.spec) && TypePlan.TYPES.contains(n.spec)).map(n -> n.id).findFirst().orElseThrow();
        Site s = StateOps.site(g, icarion);
        s.claim = me;
        s.factory = true;
        BotParams off = BotParams.defaults();
        off.factoryNetwork.fewTypesPenalty = 10;
        assertEquals(0, new FactoryNetworkGoal(off).newTypeRisk(g, me, other, 6), 1e-9, "the switch off: none");
        BotParams on = BotParams.defaults();
        on.factoryNetwork.fewTypesPenalty = 10;
        on.factoryNetwork.fewTypesByChance = true;
        FactoryNetworkGoal goal = new FactoryNetworkGoal(on);
        Currency cur = new Currency(on);
        assertEquals(cur.vp(10) * (1 - 1 / 6.0), goal.newTypeRisk(g, me, other, 6), 1e-9, "p 1/6: five sixths of the penalty");
        assertEquals(0, goal.newTypeRisk(g, me, other, 1), 1e-9, "a sure Site: none - it gains the whole penalty");
        assertEquals(0, goal.newTypeRisk(g, me, other, 0), 1e-9, "our Claim: none");
        assertEquals(0, goal.newTypeRisk(g, me, icarion, 6), 1e-9, "a type we own: the duplicate penalty's, not this");
        // the gain over a duplicate: penalty minus this risk = p x the penalty
        assertEquals(cur.vp(10) / 6.0, goal.duplicatePenalty(g, me, siteAt(g, icarion, spec, 1) != null ? siteAt(g, icarion, spec, 1) : siteAt(g, icarion, spec, 3)) - goal.newTypeRisk(g, me, other, 6), 1e-9);
        BotParams noPen = BotParams.defaults();
        noPen.factoryNetwork.fewTypesByChance = true;
        assertEquals(0, new FactoryNetworkGoal(noPen).newTypeRisk(g, me, other, 6), 1e-9, "no fewTypesPenalty: none");
    }
}
