package dev.vexsoft.core.paper.screenui;

import java.util.Map;
import java.util.Objects;
import net.kyori.adventure.key.Key;

/**
 * Pack-backed text with the Screen UI marked 16×14 glyph cells and a 12-pixel line height.
 * Advances include the trailing bitmap-font spacing.
 */
public record UiTextFont(Key asset, Map<Integer, Integer> advances) {

    public UiTextFont {
        Objects.requireNonNull(asset, "asset");
        advances = Map.copyOf(advances);
        if (!advances.containsKey((int) '?') || !advances.containsKey((int) '.') || !advances.containsKey((int) ' ')
            || advances.entrySet().stream().anyMatch(entry ->
                !Character.isValidCodePoint(entry.getKey()) || entry.getValue() < 0 || entry.getValue() > 17)) {
            throw new IllegalArgumentException("Invalid Screen UI font advances");
        }
    }
}
