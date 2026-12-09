package dev.vexsoft.core.paper.screenui.layout;

/** Reference points on the scaled GUI viewport, independent of a bossbar's position. */
public enum ScreenAnchor {
    TOP_LEFT, TOP_CENTER, TOP_RIGHT, CENTER_LEFT, CENTER, CENTER_RIGHT, BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT;

    /** Maximum absolute Y offset, leaving room for the glyph's X offset in the horizontal transport. */
    public static final int MAX_Y_OFFSET = 510;
}
