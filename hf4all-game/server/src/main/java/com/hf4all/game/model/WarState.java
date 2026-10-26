package com.hf4all.game.model;

import java.util.ArrayList;
import java.util.List;

/** A War of Independence in progress: who completed a Casus Belli Future and became an Independent (everybody else is a Loyalist), and the year it began. */
public final class WarState {
    public List<Integer> independents = new ArrayList<>();
    public int since;
}
