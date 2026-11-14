package com.hf4all.game.engine;

import com.google.gson.JsonObject;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.GameService;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Enterprise;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.store.GameStore;
import com.hf4all.game.store.GameTrace;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Module 4 option "Promotions without implants" ({@code config.noPromotionImplants}): 4C7e asks for no augmentations; its other conditions stay. */
class PromotionNoImplantsTest {

    private static final String CYCLER = "91", SIREN = "M2C181";

    @TempDir Path dir;

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(boolean noImplants, boolean noIsobank) {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY", "CP"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g = StateOps.newGame(11, 4, ps, List.of("m0", "m1", "m2", "m4"), false, true, null, false, noIsobank, noImplants);
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.firstPlayer = 0;
        g.current = 0;
        Player p = g.players.get(0);
        Stack s = Stack.at(CYCLER);
        s.cards.add(card(g, "M2B170", "w"));
        s.anchored = Operations.newUid(g);
        p.stacks.set("kalpana", s);
        return g;
    }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    @Test
    void noAugmentationIsNeededButTheGwStillNeedsTheContract() {
        for (boolean noIsobank : new boolean[] {false, true}) {
            GameState g = game(true, noIsobank);
            Player p = g.players.get(0);
            CardInst colonist = card(g, SIREN, "w");
            p.stacks.kalpana.cards.add(colonist);
            CardInst freighter = card(g, "M1F163", "b"), bernal = p.stacks.kalpana.cards.get(0), gw = card(g, "M1W156", "b");
            for (CardInst c : List.of(colonist, freighter, bernal)) {
                Augmentations.PromoReq r = Augmentations.promotionReq(g, p, c, CYCLER);
                assertNotNull(r);
                assertEquals(0, r.need(), c.id + ": no augmentations needed");
                assertNull(r.block(), c.id);
            }
            assertEquals("Promoting a GW thruster needs a completed gold-side or Exodus contract (4C7e).", Augmentations.promotionReq(g, p, gw, CYCLER).block());
            if (p.enterprises == null) p.enterprises = new ArrayList<>();
            p.enterprises.add(new Enterprise("M4N217", "r"));
            assertNull(Augmentations.promotionReq(g, p, gw, CYCLER).block());
        }
    }

    @Test
    void theOrdinaryModuleFourGameStillNeedsTheImplants() {
        GameState g = game(false, false);
        Player p = g.players.get(0);
        CardInst colonist = card(g, SIREN, "w");
        p.stacks.kalpana.cards.add(colonist);
        assertNull(g.config.noPromotionImplants);
        assertEquals("A Colonist needs at least 1 augmentation chit to be Promoted (4C7e).", Augmentations.promotionReq(g, p, colonist, CYCLER).block());
        assertEquals(3, Augmentations.promotionReq(g, p, p.stacks.kalpana.cards.get(0), CYCLER).need());
        assertEquals(2, Augmentations.promotionReq(g, p, card(g, "M1F163", "b"), CYCLER).need());
    }

    @Test
    void theOptionNeedsModuleFourAndTravelsThroughTheApiAndTheTrace() {
        List<StateOps.PlayerConfig> ps = List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0));
        assertThrows(RuleError.class, () -> StateOps.newGame(1, 4, ps, List.of("m0", "m1", "m2"), false, false, null, false, false, true));
        GameService svc = new GameService(new GameStore(dir));
        JsonObject cfg = Json.parse("{\"seed\":5,\"cycles\":4,\"modules\":[\"m0\",\"m4\"],\"noPromotionImplants\":true,\"players\":[{\"crew\":\"CW\"},{\"crew\":\"CY\"}]}").getAsJsonObject();
        JsonObject res = svc.create(cfg);
        assertTrue(res.getAsJsonObject("state").getAsJsonObject("config").get("noPromotionImplants").getAsBoolean());
        assertEquals(Boolean.TRUE, GameTrace.newGame(cfg).config.noPromotionImplants);
        assertNull(GameTrace.newGame(cfg).config.noIsobank, "independent of the variant without the isobank");
    }
}
