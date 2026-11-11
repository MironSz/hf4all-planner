package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.goals.leaf.IndustrializeLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 262 (HUB-06): the industrialization takes supports that leave the Rocket's thruster working. The Rocket's Monatomic Plug Nozzle runs
 * on the Cermet NERVA Fission (stationary); the kit's Basalt Fiber Spinning takes any reactor, so its automatic provider was the Cermet (the
 * first one aboard) although the Lyman Alpha Trap the Kuck Mosquito uses serves it too. The Crew aboard flies home alone, so before this
 * change the engine was not even looked at.
 */
class IndustrializeKeepsEngineTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final String PLUG = "CT051", CERMET = "CX090", LYMAN = "CX085", KUCK = "CB060", BASALT = "CF073";

    @Test
    void theRefineryTakesTheKitsReactorNotTheEngines() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        String site = null;
        for (var n : GameData.get().map.sites()) if (!com.hf4all.game.engine.Operations.isLuna(n.id) && StateOps.site(g, n.id).claim == null) { site = n.id; break; }
        assertNotNull(site);
        StateOps.site(g, site).claim = me;
        for (String id : List.of(PLUG, CERMET, LYMAN, KUCK, BASALT)) for (List<String> d : g.decks.values()) d.remove(id);
        Stack home = p.stacks.get(StateOps.crewLocation(g, p).key());
        Stack r = Stack.at(site);
        for (int i = home.cards.size() - 1; i >= 0; i--) if (home.cards.get(i).crew != null) r.cards.add(home.cards.remove(i));
        int uid = 990900;
        for (String id : List.of(PLUG, CERMET, LYMAN, KUCK, BASALT)) r.cards.add(CardInst.patent(id, "w", uid++));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        g.turn = Turn.fresh();

        Cmd c = IndustrializeLeaf.industrializeCmd(g, me, site, null);
        assertNotNull(c, "the engine offers the industrialization");
        Rpc.call(g, "ops.industrialize", c.args());
        assertTrue(StateOps.site(g, site).factory, "the Factory stands");
        Stack after = p.stacks.rocket;
        assertTrue(after.cards.stream().anyMatch(x -> CERMET.equals(x.id)), "the Cermet stays aboard: " + after.cards.stream().map(x -> x.id).toList());
        assertTrue(after.cards.stream().noneMatch(x -> LYMAN.equals(x.id)), "the kit's own reactor went into the Factory");
        int plug = -1;
        for (int i = 0; i < after.cards.size(); i++) if (PLUG.equals(after.cards.get(i).id)) plug = i;
        assertTrue(plug >= 0);
        Cards.Analysis an = Cards.analyze(after.cards, GameData.get().map.zoneOf(site));
        assertTrue(an.supported[plug], "the Plug Nozzle still has its reactor");
        assertEquals(4, c.args().size(), "a provider chosen (the choice map): " + c.args());
    }
}
