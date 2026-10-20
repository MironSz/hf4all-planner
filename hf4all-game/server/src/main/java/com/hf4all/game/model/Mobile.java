package com.hf4all.game.model;

/**
 * A Mobile Factory cube (Module 1, 1B6) that is not the Factory of a Claim: a small cube in space, or next to a
 * Claim disk (not part of the Claim). It is a Stack with no cards so that the movement code treats it like a
 * Spacecraft; its stack key is {@link #id} ({@code "mf:<uid>"}). Cubes standing on top of their own Claim disk
 * are {@code Site.factory}, not entries here. {@code Player.Stacks.mobile} lists the entries (null in a core game).
 */
public final class Mobile extends Stack {
    /** The stack key, {@code "mf:<uid>"}; the uid is never reused. */
    public String id;
    /**
     * Only while the cube is moving: the Site whose Claim it started the move on top of (it was that Claim's Factory,
     * kept until the first step away abandons it); null otherwise.
     */
    public String origin;

    public Mobile() {}

    public static Mobile at(String id, String node) {
        Mobile m = new Mobile();
        m.id = id;
        m.node = node;
        return m;
    }
}
