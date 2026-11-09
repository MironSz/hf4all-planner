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
}
