package com.hf4all.game.model;

import java.util.ArrayList;
import java.util.List;

/** Ownership state of a Site ({@code G.sites[id]}). */
public final class Site {
    public Integer claim;
    public boolean factory;
    public boolean colony;
    public boolean busted;
    /**
     * Module 1 (1B6c): true when the Factory on this Claim is its owner's big cube (the Freighter Stack's figure, a
     * Mobile Factory standing on the Claim disk) instead of a small cube. Null otherwise, always in a core game.
     */
    public Boolean big;
    /** Players whose Humans have landed here (first landing may take glory). */
    public List<Integer> visited = new ArrayList<>();
}
