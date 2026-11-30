package dev.vexsoft.core.paper.vexui.element;

import java.util.Objects;
import net.kyori.adventure.text.Component;

/** Resolved localized text, clipped to its box while retaining component styles. */
public record VexUIText(VexUISize size, Component text, boolean centered, boolean compact) implements VexUIElement {

    /** Requires a resolved component and its sizing policy. */
    public VexUIText {
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(text, "text");
    }

    /** Creates a label with the regular dialog font. */
    public VexUIText(final VexUISize size, final Component text, final boolean centered) {
        this(size, text, centered, false);
    }

    /** Creates left-aligned text with natural dimensions. */
    public VexUIText(final Component text) {
        this(VexUISize.content(), text, false);
    }
}
