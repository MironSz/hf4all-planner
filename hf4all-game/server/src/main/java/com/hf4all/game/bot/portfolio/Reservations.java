package com.hf4all.game.bot.portfolio;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Layer 3a: Unified Resource Reservation Table shared across the active Portfolio,
 * the Turn Composer's opportunistic filler, and Out-of-Turn decisions (auctions, Budget Cuts, politics).
 * Eliminates resource stealing between projects without scattered ad-hoc guards.
 */
public final class Reservations {

    private final Map<String, String> slotOwner = new HashMap<>();
    private final Set<String> reservedCardIds = new HashSet<>();
    private final Set<Integer> reservedUids = new HashSet<>();
    private int reservedAquas;
    private int reservedCubes;

    public static Reservations empty() { return new Reservations(); }

    public Reservations copy() {
        Reservations r = new Reservations();
        r.slotOwner.putAll(slotOwner);
        r.reservedCardIds.addAll(reservedCardIds);
        r.reservedUids.addAll(reservedUids);
        r.reservedAquas = reservedAquas;
        r.reservedCubes = reservedCubes;
        return r;
    }

    /** True if {@code p} conflicts with any slot already claimed by another project. */
    public boolean conflictsSlots(MpcProject p) {
        for (String slot : p.requiredSlots()) {
            String owner = slotOwner.get(slot);
            if (owner != null && !owner.equals(p.id())) return true;
        }
        return false;
    }

    /** True if {@code p} needs cubes or cards that violate hard exclusivity. */
    public boolean canFit(MpcProject p, int totalFreeCubes) {
        if (conflictsSlots(p)) return false;
        if (p.reservedCubes() > 0 && reservedCubes + p.reservedCubes() > totalFreeCubes) return false;
        return true;
    }

    public void claim(MpcProject p) {
        for (String slot : p.requiredSlots()) slotOwner.put(slot, p.id());
        reservedCardIds.addAll(p.reservedCards());
        reservedUids.addAll(p.reservedUids());
        reservedAquas += Math.max(0, p.reservedAquas());
        reservedCubes += Math.max(0, p.reservedCubes());
    }

    public boolean isSlotClaimed(String slot) { return slotOwner.containsKey(slot); }
    public String slotOwner(String slot) { return slotOwner.get(slot); }
    public boolean isCardReserved(String cardId) { return cardId != null && reservedCardIds.contains(cardId); }
    public boolean isUidReserved(Integer uid) { return uid != null && reservedUids.contains(uid); }
    public int reservedAquas() { return reservedAquas; }
    public int reservedCubes() { return reservedCubes; }
    public int freeAquas(int purseAquas) { return Math.max(0, purseAquas - reservedAquas); }
    public Set<String> reservedCardIds() { return Collections.unmodifiableSet(reservedCardIds); }
    public Set<Integer> reservedUids() { return Collections.unmodifiableSet(reservedUids); }
    public Map<String, String> slots() { return Collections.unmodifiableMap(slotOwner); }

    public String summary() {
        return "slots=" + slotOwner.keySet() + " cards=" + reservedCardIds.size()
                + " aquas=" + reservedAquas + " cubes=" + reservedCubes;
    }
}
