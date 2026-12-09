package dev.vexsoft.core.paper.screenui.layout;

import dev.vexsoft.core.paper.screenui.UiTextFont;
import dev.vexsoft.core.paper.screenui.animation.UiAnimation;
import dev.vexsoft.core.paper.screenui.animation.UiTransition;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/** GUI pixels relative to the center of the bossbar title; positive Y points down. */
@Builder
public record TextBlockLayout(int x, int y, int maxWidth, int lineSpacing, HorizontalAlignment horizontalAlignment,
                              VerticalAlignment verticalAlignment, TextOverflow overflow, int layer,
                              ScreenAnchor anchor, UiAnimation animation, boolean compact, double scale,
                              UiTransition transition, @Nullable UiTextFont font) {

    /** Preserves the constructor using the standard Screen UI font. */
    public TextBlockLayout(
        int x, int y, int maxWidth, int lineSpacing, HorizontalAlignment horizontalAlignment,
        VerticalAlignment verticalAlignment, TextOverflow overflow, int layer, ScreenAnchor anchor,
        UiAnimation animation, boolean compact, double scale, UiTransition transition
    ) {
        this(x, y, maxWidth, lineSpacing, horizontalAlignment, verticalAlignment, overflow, layer,
            anchor, animation, compact, scale, transition, null);
    }

    /** Preserves the existing scale-aware constructor without a short transition. */
    public TextBlockLayout(
        int x, int y, int maxWidth, int lineSpacing, HorizontalAlignment horizontalAlignment,
        VerticalAlignment verticalAlignment, TextOverflow overflow, int layer, ScreenAnchor anchor,
        UiAnimation animation, boolean compact, double scale
    ) {
        this(x, y, maxWidth, lineSpacing, horizontalAlignment, verticalAlignment, overflow, layer,
            anchor, animation, compact, scale, null);
    }

    /** Creates the layout using the supplied options and defaults for omitted settings. */
    public TextBlockLayout(
        int x,
        int y,
        int maxWidth,
        int lineSpacing,
        HorizontalAlignment horizontalAlignment,
        VerticalAlignment verticalAlignment,
        TextOverflow overflow,
        int layer,
        ScreenAnchor anchor,
        UiAnimation animation
    ) {
        this(
            x,
            y,
            maxWidth,
            lineSpacing,
            horizontalAlignment,
            verticalAlignment,
            overflow,
            layer,
            anchor,
            animation,
            false
        );
    }

    /** Creates the layout using the supplied options and defaults for omitted settings. */
    public TextBlockLayout(
        int x,
        int y,
        int maxWidth,
        int lineSpacing,
        HorizontalAlignment horizontalAlignment,
        VerticalAlignment verticalAlignment,
        TextOverflow overflow,
        int layer,
        ScreenAnchor anchor
    ) {
        this(x, y, maxWidth, lineSpacing, horizontalAlignment, verticalAlignment, overflow, layer, anchor, null);
    }

    /** Preserves the original bossbar-relative constructor. Null anchor selects that mode. */
    public TextBlockLayout(
        int x,
        int y,
        int maxWidth,
        int lineSpacing,
        HorizontalAlignment horizontalAlignment,
        VerticalAlignment verticalAlignment,
        TextOverflow overflow,
        int layer
    ) {
        this(x, y, maxWidth, lineSpacing, horizontalAlignment, verticalAlignment, overflow, layer, null);
    }

    /** Creates the layout using the supplied options and defaults for omitted settings. */
    public TextBlockLayout(
        int x,
        int y,
        int maxWidth,
        int lineSpacing,
        HorizontalAlignment horizontalAlignment,
        VerticalAlignment verticalAlignment,
        TextOverflow overflow,
        int layer,
        ScreenAnchor anchor,
        UiAnimation animation,
        boolean compact
    ) {
        this(
            x,
            y,
            maxWidth,
            lineSpacing,
            horizontalAlignment,
            verticalAlignment,
            overflow,
            layer,
            anchor,
            animation,
            compact,
            0
        );
    }

    /** Normalizes defaults and validates the configured layout values. */
    public TextBlockLayout {
        scale = UiScale.resolve(scale, compact);

        if ((animation != null || transition != null || compact || scale != 1.0) && anchor == null) {
            throw new IllegalArgumentException("Animations/compact UI require a screen anchor");
        }

        if (animation != null && transition != null) {
            throw new IllegalArgumentException("Toast and short transition cannot share an element");
        }

        if (font != null && (anchor == null || animation != null || transition != null)) {
            throw new IllegalArgumentException("Contributed text fonts require a static screen anchor");
        }

        if (Math.abs((long) x) > 512
            || (anchor == null ? y < 0 || y > 240 : Math.abs((long) y) > ScreenAnchor.MAX_Y_OFFSET)) {
            throw new IllegalArgumentException("Anchor outside supported UI range");
        }

        if (maxWidth == 0) {
            maxWidth = 240;
        }

        if (maxWidth < 8 || maxWidth > 512 || lineSpacing < 0 || lineSpacing > 32) {
            throw new IllegalArgumentException("Invalid text width or line spacing");
        }

        if (horizontalAlignment == null) {
            horizontalAlignment = HorizontalAlignment.LEFT;
        }

        if (verticalAlignment == null) {
            verticalAlignment = VerticalAlignment.TOP;
        }

        if (overflow == null) {
            overflow = TextOverflow.WRAP;
        }
    }
}
