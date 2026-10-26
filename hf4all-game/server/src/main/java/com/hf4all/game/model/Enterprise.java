package com.hf4all.game.model;

/** A fulfilled contract next to a player's playmat (4B8): the card and the side it was won on. */
public final class Enterprise {
    public String id;
    public String side;
    public Enterprise() {}
    public Enterprise(String id, String side) { this.id = id; this.side = side; }
}
