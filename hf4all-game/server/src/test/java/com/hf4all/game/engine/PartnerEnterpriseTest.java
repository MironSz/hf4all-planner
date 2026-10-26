package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Enterprise;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 4 - Exodus, part 3: partner enterprises (4B8a-d) - a Fundraise delegate on an opponent's enterprise. */
class PartnerEnterpriseTest {

    // a blue contract with the "jars" cybernetics icon and one with "goo"+"wardens"
    private static final String JARS = "M4N217", GOO = null;

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game() {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY", "CP"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g = StateOps.newGame(11, 4, ps, List.of("m0", "m1", "m2", "m4"));
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.firstPlayer = 0;
        g.current = 0;
        return g;
    }

    /** A fulfilled contract (the first contract in the data with cybernetics) joins the enterprises of player {@code pi}. */
    private static Enterprise enterprise(GameState g, int pi, String id, String side) {
        Player p = g.players.get(pi);
        if (p.enterprises == null) p.enterprises = new ArrayList<>();
        Enterprise e = new Enterprise(id, side);
        p.enterprises.add(e);
        return e;
    }

    private static String contractWithIcons(int n) {
        for (var c : com.hf4all.game.data.GameData.get().cards.deck("contract")) {
            var s = c.f;
            if (s != null && s.icons != null && s.icons.size() == n) return c.id;
        }
        throw new IllegalStateException();
    }

    @Test
    void aFundraiseDelegateGoesOnAnOpponentEnterpriseWithTheirPermission() {
        GameState g = game();
        String ct = contractWithIcons(2);
        enterprise(g, 1, ct, "f");
        Player me = g.players.get(0);
        int before = Politics.cubesInUse(g, 0);
        // not an own enterprise, never without permission, never together with an election
        enterprise(g, 0, contractWithIcons(1), "f");
        assertThrows(RuleError.class, () -> Politics.fundraise(g, null, null, null, "0:0", true, null, null));
        assertThrows(RuleError.class, () -> Politics.fundraise(g, null, null, null, "1:0", false, null, null));
        assertThrows(RuleError.class, () -> Politics.fundraise(g, Politics.electable(g, 0).get(0), null, null, "1:0", true, null, null));
        assertThrows(RuleError.class, () -> Politics.fundraise(g, null, null, null, "1:7", true, null, null));
        assertTrue(Contracts.portfolio(g, me).size() < 3, "only the own enterprise so far");
        int aquas = me.aquas;
        Politics.fundraise(g, null, null, null, "1:0", true, null, null);
        assertEquals(List.of(0), g.players.get(1).enterprises.get(0).partners);
        assertEquals(aquas + 1, me.aquas, "the Fundraise income is paid as usual");
        assertEquals(before + 1, Politics.cubesInUse(g, 0), "the partner delegate is a cube of the Fundraise player");
        assertEquals(1, Contracts.partnerDelegates(g, 0));
        assertEquals(0, Politics.delegates(g, 1), "the owner has no delegate from it");
        // the portfolio of the partner has the owner's cybernetics
        assertTrue(Contracts.portfolio(g, me).containsAll(com.hf4all.game.engine.Contracts.side(ct, "f").icons));
        assertFalse(Contracts.portfolio(g, g.players.get(2)).containsAll(Contracts.side(ct, "f").icons), "a third player has none of them");
        // not the same enterprise twice
        g.turn.op = null;
        assertThrows(RuleError.class, () -> Politics.fundraise(g, null, null, null, "1:0", true, null, null));
    }

    @Test
    void partnerDelegatesCountAsDelegatesInTheScoreAndTheCubeLimit() {
        GameState g = game();
        enterprise(g, 1, contractWithIcons(1), "f").partners = new ArrayList<>(List.of(0));
        assertEquals(1, Politics.delegates(g, 0));
        Score s = Events.score(g, 0);
        assertEquals(1, s.delegates);
        // all seven cubes in use: a partner delegate needs a free cube
        GameState h = game();
        enterprise(h, 1, contractWithIcons(1), "f");
        for (int i = 0, need = 7 - Politics.cubesInUse(h, 0); i < need; i++) Politics.addDelegate(h, 0, "freedom");
        assertEquals(0, Politics.cubesFree(h, 0));
        assertThrows(RuleError.class, () -> Politics.fundraise(h, null, null, null, "1:0", true, null, null));
        // taking a partner delegate off an enterprise frees the cube
        enterprise(h, 2, contractWithIcons(1), "f").partners = new ArrayList<>(List.of(0));
        int used = Politics.cubesInUse(h, 0);
        Politics.discardPartner(h, "2:0");
        assertEquals(used - 1, Politics.cubesInUse(h, 0));
        assertNull(h.players.get(2).enterprises.get(0).partners);
        assertThrows(RuleError.class, () -> Politics.discardPartner(h, "2:0"));
    }

    @Test
    void aWarEndsTheEnemyPartnerships() {
        GameState g = game();
        Enterprise e = enterprise(g, 1, contractWithIcons(1), "f");
        e.partners = new ArrayList<>(List.of(0, 2));
        // player 1 and 2 go Independent; player 0 is a Loyalist: 0 is an enemy of 1
        g.war = new com.hf4all.game.model.WarState();
        g.war.independents.add(1);
        g.war.independents.add(2);
        Contracts.dissolveEnemyPartners(g);
        assertEquals(List.of(2), e.partners);
    }

    @Test
    void thePresenceAddsASecondMove() {
        GameState none = game();
        Politics.addDelegate(none, 0, "unity");
        Politics.addDelegate(none, 0, "unity");
        assertThrows(RuleError.class, () -> Politics.fundraise(none, null, "unity", "honor", null, false, "unity", "authority"), "a second move needs The Presence in play");
        GameState g = game();
        Player p = g.players.get(0);
        p.stacks.leo.cards.add(CardInst.patent("M4B265", "p", Operations.newUid(g))); // promoted, in play
        Politics.addDelegate(g, 0, "unity");
        Politics.addDelegate(g, 0, "unity");
        Politics.fundraise(g, null, "unity", "honor", null, false, "unity", "authority");
        assertEquals(1, Politics.count(g, "honor", 0));
        assertEquals(1, Politics.count(g, "authority", 0));
        assertEquals(0, Politics.count(g, "unity", 0));
    }

    @Test
    void theViewShowsThePartnersAndThePortfolio() {
        GameState g = game();
        String ct = contractWithIcons(2);
        enterprise(g, 1, ct, "f");
        var v = ViewModel.of(g);
        assertEquals(1, v.contracts.partners().size());
        assertEquals(1, v.contracts.partners().get(0).owner());
        assertFalse(v.contracts.partners().get(0).placed());
        assertEquals(2, v.contracts.players().get(1).portfolio().size());
        assertEquals(0, v.contracts.players().get(0).portfolio().size());
    }

    @Test
    void partnerEnterprisesAreABlueFontRuleOfModulesOneAndTwo() {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g = StateOps.newGame(11, 4, ps, List.of("m0", "m4"));
        enterprise(g, 1, contractWithIcons(1), "f");
        assertTrue(Contracts.partnerOptions(g, 0).isEmpty());
        assertThrows(RuleError.class, () -> Politics.fundraise(g, null, null, null, "1:0", true, null, null));
        GameState full = game();
        enterprise(full, 1, contractWithIcons(1), "f");
        assertEquals(1, Contracts.partnerOptions(full, 0).size());
    }
}
