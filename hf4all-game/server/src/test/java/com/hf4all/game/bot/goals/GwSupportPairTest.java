package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 164 (gw-tw-04, seed 95254 loop g14 P1): the GW's supports that work only together - a pulsed generator that needs a reactor, on the Home
 * Bernal - are found as one transfer of the whole chain.
 */
class GwSupportPairTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aGeneratorAndItsReactorOnTheBernalAreTransferredTogether() {
        List<CardInst> rocket = new ArrayList<>(List.of(CardInst.patent("M1W160", "b", 900001), CardInst.patent("CD101", "w", 900002))); // Dense Plasma GW, Steel / Pb-Bi
        Stack bernal = Stack.at("96");
        bernal.cards.add(CardInst.patent("CG108", "w", 900011)); // In-core Thermionic: pulsed, needs a stationary/burst reactor + 2 Therms
        bernal.cards.add(CardInst.patent("CX091", "w", 900012)); // D-T Gun Fusion: burst, needs a pulsed generator
        bernal.cards.add(CardInst.patent("CD097", "w", 900013)); // ETHER Charged Dust: 2 Therms
        String zone = GameData.get().map.zoneOf("96");
        int now = GwRocketGoal.lack(rocket, zone);
        assertTrue(now >= 10, "the GW is unsupported: " + now);
        for (CardInst c : bernal.cards) {
            List<CardInst> with = new ArrayList<>(rocket);
            with.add(c);
            assertEquals(now, GwRocketGoal.lack(with, zone), "no single card helps: " + c.id);
        }
        GwRocketGoal.Fix f = GwRocketGoal.chainFix(rocket, bernal, "kalpana", zone, now, Set.of());
        assertNotNull(f, "the chain is found");
        assertEquals("transfer", f.kind());
        assertTrue(f.uids().containsAll(List.of(900011, 900012)), "generator and reactor: " + f.uids());
        List<CardInst> with = new ArrayList<>(rocket);
        for (CardInst c : bernal.cards) if (f.uids().contains(c.uid)) with.add(c);
        assertEquals(0, GwRocketGoal.lack(with, zone), "Operational after the transfer: " + f.uids());
    }

    /** Change 165 (gw-tw-05, seed 92919 loop g21 P0): a free TW with an afterburn wants isotope Fuel for it; one without does not. */
    @Test
    void aFreeTwWithAnAfterburnStillWantsAnIsotope() {
        Stack r = Stack.at("1149");
        r.cards.add(CardInst.patent("M1W162", "p", 900021)); // Solem Medusa Tugged Orion: thrust 9 at 0 per Burn, +3 afterburn
        assertTrue(com.hf4all.game.bot.FuelPump.freeGw(r), "it burns nothing per Burn");
        assertTrue(GwRocketGoal.afterburns(r), "its afterburn needs isotopes (F4c)");
        Stack plain = Stack.at("1149");
        plain.cards.add(CardInst.patent("CD101", "w", 900022));
        assertTrue(!GwRocketGoal.afterburns(plain), "no GW, no afterburn to fuel");
    }

    @Test
    void anOperationalBernalKeepsItsOwnChain() {
        Stack bernal = Stack.at("96");
        bernal.cards.add(CardInst.patent("CG108", "w", 900011));
        bernal.cards.add(CardInst.patent("CX091", "w", 900012));
        bernal.cards.add(CardInst.patent("CD097", "w", 900013));
        assertTrue(GwRocketGoal.bernalChain(bernal).isEmpty(), "no Bernal card, nothing kept");
    }

    /** Change 195 (seed 95254 loop g25 P0 Y66): the chain of an Operational GW is its own - no kit write-off takes it. */
    @Test
    void theChainOfAnOperationalGwIsItsOwn() {
        Stack r = Stack.at("96");
        r.cards.add(CardInst.patent("M1W160", "b", 900031));
        r.cards.add(CardInst.patent("CD101", "w", 900032));
        r.cards.add(CardInst.patent("CG108", "w", 900033));
        r.cards.add(CardInst.patent("CX091", "w", 900034));
        r.cards.add(CardInst.patent("CD097", "w", 900035));
        r.cards.add(CardInst.patent("CT052", "w", 900036)); // a thruster the GW does not need
        assertEquals(0, GwRocketGoal.lack(r.cards, GameData.get().map.zoneOf("96")), "Operational");
        Set<Integer> chain = GwRocketGoal.gwChain(r);
        assertTrue(chain.containsAll(List.of(900031, 900033, 900034)), "the GW, its generator and its reactor: " + chain);
        assertTrue(!chain.contains(900036), "not a card outside it: " + chain);
        r.cards.remove(2); // the generator gone: not Operational, no chain kept
        assertTrue(GwRocketGoal.gwChain(r).isEmpty(), "no Operational GW, nothing kept");
    }
}
