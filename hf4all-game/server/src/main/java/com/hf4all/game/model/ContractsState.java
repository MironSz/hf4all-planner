package com.hf4all.game.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Module 4 (Exodus): the contract decks, the default chit and the isobank state that belongs to them ({@code GameState.contracts}); null unless
 * Module 4 is in play, so no other game carries it.
 */
public final class ContractsState {
    /** The contract decks, top card first: one per ideology pair ("authority-equality", "honor-unity", "individuality-freedom") and "exodus". */
    public Map<String, List<String>> decks = new LinkedHashMap<>();
    /** True once the three ordinary decks were flipped to their gold-side (the first isostandard was established); null before. */
    public Boolean gold;
    /** True once the Exodus deck is unlocked (the isobank was founded, Part 5); null while the starship chit still covers it. */
    public Boolean exodusOpen;
    /** The side ("f" light purple front / "r" back) each Exodus contract was set up face up with. */
    public Map<String, String> exodusSides;
    /** The player who holds the default chit (4B6), null while it is not claimed. */
    public Integer defaultHolder;
    /** Its face: "f" blue (-3 VP) or "r" gold (-6 VP). */
    public String defaultSide;
}
