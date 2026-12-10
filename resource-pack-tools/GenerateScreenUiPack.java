import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import javax.imageio.ImageIO;

/** Generates the prototype's owned font atlas, UI panel and positioning variants. */
public final class GenerateScreenUiPack {

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);

        Path fontDirectory = Path.of(args[1]);
        Path metricsRoot = Path.of(args[2]);
        Path versionPack = Path.of(args[3]);
        Properties protocol = new Properties();

        try (var input = Files.newInputStream(versionPack.resolve("protocol.properties"))) {
            protocol.load(input);
        }

        Font font = Font.createFont(Font.TRUETYPE_FONT, fontDirectory.resolve("m5x7.ttf").toFile()).deriveFont(16f);

        if (!font.getFamily().equals("m5x7")) {
            throw new IllegalStateException("Unexpected UI font");
        }

        write(root, "FONT-LICENSE.txt", Files.readString(fontDirectory.resolve("LICENSE.txt")));
        var musicFile = fontDirectory.resolveSibling("sounds").resolve("upgrader_background.ogg");
        var musicTarget = root.resolve("assets/vexcore/sounds/upgrade/upgrader_background.ogg");
        Files.createDirectories(musicTarget.getParent());
        Files.write(musicTarget, Files.readAllBytes(musicFile));
        write(root, "assets/vexcore/sounds.json",
            "{\"upgrade.background\":{\"sounds\":[{\"name\":\"vexcore:upgrade/upgrader_background\",\"stream\":true}]},"
                + "\"ui.collect\":{\"sounds\":[{\"name\":\"vexcore:ui/collect\",\"stream\":false}]},"
                + "\"ui.pick-up\":{\"sounds\":[{\"name\":\"vexcore:ui/pick-up\",\"stream\":false}]},"
                + "\"ui.level-up\":{\"sounds\":[{\"name\":\"vexcore:ui/level-up\",\"stream\":false}]},"
                + "\"ui.upgrade-success\":{\"sounds\":[{\"name\":\"vexcore:ui/upgrade-success\",\"stream\":false}]},"
                + "\"ui.upgrade-failed\":{\"sounds\":[{\"name\":\"vexcore:ui/upgrade-failed\",\"stream\":false}]}}");
        write(
            root,
            "pack.mcmeta",
            "{\"pack\":{\"description\":\"VexCore Screen UI (" + protocol.getProperty("minecraft")
                + ")\",\"min_format\":[" + protocol.getProperty("packFormat") + "],\"max_format\":["
                + protocol.getProperty("packFormat") + "]}}"
        );
        final int cellWidth = 16;
        final int cellHeight = 12;
        BufferedImage atlas = new BufferedImage(32 * cellWidth, 8 * cellHeight, BufferedImage.TYPE_INT_ARGB);
        var graphics = atlas.createGraphics();

        graphics.setFont(font);
        graphics.setColor(Color.WHITE);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        List<String> rows = new ArrayList<>();
        StringBuilder metrics = new StringBuilder("height=12\n32=5\n160=5\n");

        for (int row = 0; row < 7; row++) {
            StringBuilder chars = new StringBuilder("\"");

            for (int col = 0; col < 32; col++) {
                int point = 32 + row * 32 + col;
                boolean visible = point >= 33 && point <= 126 || point >= 161;

                chars.append(String.format("\\u%04x", visible ? point : 0));

                if (!visible) {
                    continue;
                }

                if (!font.canDisplay(point)) {
                    throw new IllegalStateException("Missing glyph " + point);
                }

                var bounds = font.createGlyphVector(graphics.getFontRenderContext(), Character.toString(point))
                    .getPixelBounds(
                        null,
                        0,
                        10
                    );
                int offsetX = Math.max(0, -bounds.x);
                // Windows rasterization can put accented capitals above the nominal baseline.
                // Fit their complete ink inside the existing cell instead of clipping the accent.
                int offsetY = Math.max(0, -bounds.y);

                if (bounds.y + bounds.height + offsetY > cellHeight) {
                    offsetY = cellHeight - bounds.y - bounds.height;
                }

                if (bounds.y + offsetY < 0 || bounds.x + offsetX + bounds.width > cellWidth
                    || bounds.y + bounds.height + offsetY > cellHeight) {
                    throw new IllegalStateException("Clipped glyph " + point);
                }

                graphics.setClip(col * cellWidth, row * cellHeight, cellWidth, cellHeight);
                graphics.drawString(
                    Character.toString(point),
                    col * cellWidth + offsetX,
                    row * cellHeight + 10 + offsetY
                );
                int inkWidth = 0;

                for (int x = 0; x < cellWidth; x++) {
                    for (int y = 0; y < cellHeight; y++) {
                        if ((atlas.getRGB(col * cellWidth + x, row * cellHeight + y) >>> 24) != 0) {
                            inkWidth = Math.max(inkWidth, x + 1);
                        }
                    }
                }

                metrics.append(point).append('=').append(inkWidth + 1).append('\n');
            }

            rows.add(chars.append('"').toString());
        }

        graphics.setClip(null);
        graphics.fillRect(0, 7 * cellHeight + 2, 8, 8);
        graphics.drawRect(cellWidth, 7 * cellHeight + 2, 7, 7);
        int starX = 2 * cellWidth + 3;
        int starY = 7 * cellHeight + 6;
        graphics.drawLine(starX - 3, starY, starX + 3, starY);
        graphics.drawLine(starX, starY - 3, starX, starY + 3);
        graphics.fillRect(starX - 1, starY - 1, 3, 3);
        rows.add("\"\\u25a0\\u25a1\\u2726" + "\\u0000".repeat(29) + "\"");
        metrics.append("9632=9\n9633=9\n10022=8\n");
        graphics.dispose();
        png(root, "assets/vexcore/textures/ui/text.png", atlas);
        write(metricsRoot, "dev/vexsoft/core/paper/screenui/render/m5x7.properties", metrics.toString());
        // Draw one quarter at the final pixel-art resolution, then reflect it on both axes.
        // This keeps corner brackets and side crystals exactly symmetric without resampling.
        BufferedImage quarter = new BufferedImage(70, 24, BufferedImage.TYPE_INT_ARGB);
        var g = quarter.createGraphics();

        g.setColor(new Color(13, 18, 29, 235));
        g.fillRect(1, 1, 69, 23);
        g.setColor(new Color(40, 68, 97, 240));
        g.drawLine(3, 0, 69, 0);
        g.drawLine(0, 3, 0, 23);
        g.setColor(new Color(75, 108, 151, 255));
        g.drawLine(4, 1, 69, 1);
        g.drawLine(1, 4, 1, 23);
        // Stepped stone corner with an inward-facing luminous bracket.
        g.setColor(new Color(124, 178, 204, 255));
        g.drawLine(3, 0, 7, 0);
        g.drawLine(0, 3, 0, 7);
        g.drawLine(0, 3, 3, 0);
        g.setColor(new Color(70, 119, 156, 255));
        g.drawLine(3, 3, 6, 3);
        g.drawLine(3, 3, 3, 6);
        g.setColor(new Color(157, 210, 226, 255));
        g.fillRect(3, 3, 1, 1);
        // A faceted blue monolith crystal at the middle of each vertical edge.
        g.setColor(new Color(43, 78, 112, 255));
        g.fillPolygon(new int[]{1, 3, 3, 0, 0}, new int[]{17, 20, 23, 23, 20}, 5);
        g.setColor(new Color(106, 168, 200, 255));
        g.drawLine(1, 18, 2, 20);
        g.drawLine(2, 20, 2, 23);
        g.setColor(new Color(183, 230, 236, 255));
        g.drawLine(1, 21, 1, 23);
        g.setColor(new Color(65, 104, 141, 130));
        g.drawLine(7, 11, 69, 11);
        g.setColor(new Color(101, 159, 193, 220));
        g.drawLine(67, 0, 69, 2);
        g.dispose();
        BufferedImage panel = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);

        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 140; x++) {
                panel.setRGB(58 + x, 104 + y, quarter.getRGB(Math.min(x, 139 - x), Math.min(y, 47 - y)));
            }
        }

        png(root, "assets/vexcore/textures/ui/panel.png", panel);
        generateAnchors(root, versionPack, protocol, atlas, panel, rows);
        generateUpgradeRitual(root, protocol, fontDirectory.resolveSibling("artwork"));

        for (int y = 0; y <= 240; y++) {
            write(
                root,
                "assets/vexcore/font/ui/text/y_" + y + ".json",
                "{\"providers\":[{\"type\":\"space\",\"advances\":{\" \":5,\"\\u00a0\":5}},"
                    + "{\"type\":\"bitmap\",\"file\":\"vexcore:ui/text.png\",\"height\":12,\"ascent\":" + (8 - y)
                    + ",\"chars\":[" + String.join(",", rows) + "]}]}"
            );
            write(
                root,
                "assets/vexcore/font/ui/panel/y_" + y + ".json",
                "{\"providers\":[{\"type\":\"bitmap\",\"file\":\"vexcore:ui/panel.png\",\"height\":512," + "\"ascent\":"
                    + (8 - y + 208) + ",\"chars\":[\"\\ue100\"]}]}"
            );
        }

        List<String> advances = new ArrayList<>();

        for (int bit = 0; bit <= 20; bit++) {
            advances.add(String.format("\"\\u%04x\":%d", 0xE000 + bit, 1 << bit));
            advances.add(String.format("\"\\u%04x\":%d", 0xE020 + bit, -(1 << bit)));
        }

        write(
            root,
            "assets/vexcore/font/ui/space.json",
            "{\"providers\":[{\"type\":\"space\",\"advances\":{" + String.join(",", advances) + "}}]}"
        );
        BufferedImage transparent = new BufferedImage(182, 5, BufferedImage.TYPE_INT_ARGB);

        png(root, "assets/minecraft/textures/gui/sprites/boss_bar/purple_background.png", transparent);
        png(root, "assets/minecraft/textures/gui/sprites/boss_bar/purple_progress.png", transparent);
        System.out.println("Generated VexCore Screen UI pack at " + root.toAbsolutePath());
    }

    private static void generateAnchors(
        Path root,
        Path versionPack,
        Properties protocol,
        BufferedImage atlas,
        BufferedImage panel,
        List<String> rows
    ) throws Exception {
        png(root, "assets/vexcore/textures/ui/anchored_text.png", marked(atlas, 32, 8));
        BufferedImage anchoredPanel = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
        var anchoredGraphics = anchoredPanel.createGraphics();

        anchoredGraphics.drawImage(panel, 0, 0, null);
        anchoredGraphics.dispose();
        anchoredPanel.setRGB(0, 0, 0x01565831);
        anchoredPanel.setRGB(0, 1, 0x01434F52);
        png(root, "assets/vexcore/textures/ui/anchored_panel.png", anchoredPanel);
        int minY = Integer.parseInt(protocol.getProperty("minY"));
        int maxY = Integer.parseInt(protocol.getProperty("maxY"));
        int count = maxY - minY + 1;
        int base = Integer.parseInt(protocol.getProperty("base"));
        int stride = Integer.parseInt(protocol.getProperty("stride"));
        int bias = Integer.parseInt(protocol.getProperty("bias"));
        String[] anchors = protocol.getProperty("anchors").split(",");

        for (int kind = 0; kind < 2; kind++) {
            for (int anchor = 0; anchor < anchors.length; anchor++) {
                String name = kind == 0 ? "text" : "panel";

                for (String registered : protocol.getProperty(name + "." + anchors[anchor], "").split(",")) {
                    if (registered.isBlank()) {
                        continue;
                    }

                    int y = Integer.parseInt(registered.trim());

                    if (y < minY || y > maxY) {
                        throw new IllegalArgumentException("Invalid registered UI origin: " + y);
                    }

                    int encoded = base + (kind * anchors.length + anchor) * count + y - minY;
                    int ascent = 8 - (encoded * stride + bias);
                    String spaces = kind == 0 ? "{\"type\":\"space\",\"advances\":{\" \":5,\"\\u00a0\":5}}," : "";

                    write(
                        root,
                        "assets/vexcore/font/ui/" + protocol.getProperty("renderer") + "/" + name + "/"
                            + anchors[anchor] + "/y_" + y + ".json",
                        "{\"providers\":[" + spaces + "{\"type\":\"bitmap\",\"file\":\"vexcore:ui/anchored_" + name
                            + ".png\",\"height\":" + (kind == 0 ? 14 : 512) + ",\"ascent\":" + ascent + ",\"chars\":["
                            + (kind == 0 ? String.join(",", rows) : "\"\\ue100\"") + "]}]}"
                    );
                }
            }
        }

        for (int height : new int[]{20, 48, 64, 80, 96, 128}) {
            int width = height == 20 ? 160 : 240;
            BufferedImage card = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
            var cg = card.createGraphics();

            cg.setColor(new Color(20, 24, 30, 190));
            cg.fillRoundRect(8, 8, width, height, 8, 8);
            cg.setColor(new Color(200, 200, 200, 220));
            cg.drawRoundRect(8, 8, width - 1, height - 1, 8, 8);
            cg.dispose();
            card.setRGB(0, 0, 0x01565831);
            card.setRGB(0, 1, 0x01434F52);
            png(root, "assets/vexcore/textures/ui/card_" + height + ".png", card);

            for (int anchor = 0; anchor < anchors.length; anchor++) {
                extraFont(
                    root,
                    protocol,
                    "card_" + height,
                    anchors[anchor],
                    base + (18 + anchor) * count - minY,
                    "card_" + height,
                    256,
                    "\"\\ue100\"",
                    false
                );
                extraFont(
                    root,
                    protocol,
                    "compact_card_" + height,
                    anchors[anchor],
                    base + (54 + anchor) * count - minY,
                    "card_" + height,
                    256,
                    "\"\\ue100\"",
                    false
                );
            }
        }

        for (int anchor = 0; anchor < anchors.length; anchor++) {
            extraFont(
                root,
                protocol,
                "toast_text",
                anchors[anchor],
                base + (27 + anchor) * count - minY,
                "anchored_text",
                14,
                String.join(",", rows),
                true
            );
            extraFont(
                root,
                protocol,
                "toast_card",
                anchors[anchor],
                base + (36 + anchor) * count - minY,
                "card_20",
                256,
                "\"\\ue100\"",
                false
            );
            extraFont(
                root,
                protocol,
                "compact_text",
                anchors[anchor],
                base + (45 + anchor) * count - minY,
                "anchored_text",
                14,
                String.join(",", rows),
                true
            );
            extraFont(
                root,
                protocol,
                "compact_toast_text",
                anchors[anchor],
                base + (63 + anchor) * count - minY,
                "anchored_text",
                14,
                String.join(",", rows),
                true
            );
            extraFont(
                root,
                protocol,
                "compact_toast_card",
                anchors[anchor],
                base + (72 + anchor) * count - minY,
                "card_20",
                256,
                "\"\\ue100\"",
                false
            );
        }
        // Four additional scale presets reuse the same atlases; no duplicate textures.
        for (int tenth = 6; tenth <= 9; tenth++) {
            int firstKind = 9 + (tenth - 6) * 4;
            String prefix = "scale_" + tenth * 10 + "_";

            for (int anchor = 0; anchor < anchors.length; anchor++) {
                extraFont(
                    root,
                    protocol,
                    prefix + "text",
                    anchors[anchor],
                    base + (firstKind * 9 + anchor) * count - minY,
                    "anchored_text",
                    14,
                    String.join(",", rows),
                    true
                );

                for (int height : new int[]{20, 48, 64, 80, 96, 128}) {
                    extraFont(
                        root,
                        protocol,
                        prefix + "card_" + height,
                        anchors[anchor],
                        base + ((firstKind + 1) * 9 + anchor) * count - minY,
                        "card_" + height,
                        256,
                        "\"\\ue100\"",
                        false
                    );
                }

                extraFont(
                    root,
                    protocol,
                    prefix + "toast_text",
                    anchors[anchor],
                    base + ((firstKind + 2) * 9 + anchor) * count - minY,
                    "anchored_text",
                    14,
                    String.join(",", rows),
                    true
                );
                extraFont(
                    root,
                    protocol,
                    prefix + "toast_card",
                    anchors[anchor],
                    base + ((firstKind + 3) * 9 + anchor) * count - minY,
                    "card_20",
                    256,
                    "\"\\ue100\"",
                    false
                );
            }
        }

        // Bounded motion/fade presets reuse the text atlas, with no extra texture allocation.
        for (int mode = 0; mode < 2; mode++) {
            for (int duration = 0; duration < 4; duration++) {
                for (int tenth = 5; tenth <= 10; tenth++) {
                    int kind = 25 + (mode * 4 + duration) * 6 + tenth - 5;
                    String name = "transition_" + (mode == 0 ? "move" : "fade") + "_" + (2 << duration)
                        + "_" + (tenth * 10);

                    for (int anchor = 0; anchor < anchors.length; anchor++) {
                        extraFont(
                            root, protocol, name, anchors[anchor],
                            base + (kind * 9 + anchor) * count - minY,
                            "anchored_text", 14, String.join(",", rows), true
                        );
                    }
                }
            }
        }

        // Procedural panels carry dimensions and opacity in RGB; each glyph stores its corner radius.
        BufferedImage rounded = new BufferedImage(16 * 9, 14, BufferedImage.TYPE_INT_ARGB);
        for (int radius = 0; radius <= 8; radius++) {
            for (int y = 0; y < 14; y++) {
                for (int x = 0; x < 16; x++) {
                    rounded.setRGB(radius * 16 + x, y, 0xFFFFFFFF);
                }
            }
            rounded.setRGB(radius * 16, 0, 0x01565831);
            rounded.setRGB(radius * 16, 1, 0x01434F52);
            rounded.setRGB(radius * 16 + 1, 0, 0xFF000000 | (radius << 16));
        }
        png(root, "assets/vexcore/textures/ui/rounded.png", rounded);
        BufferedImage pixel = new BufferedImage(3, 5, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 5; y++) {
            for (int x = 0; x < 3; x++) {
                pixel.setRGB(x, y, 0xFFFFFFFF);
            }
        }
        pixel.setRGB(0, 0, 0x01565831);
        pixel.setRGB(0, 1, 0x01434F52);
        png(root, "assets/vexcore/textures/ui/pixel.png", pixel);
        for (int tenth = 5; tenth <= 10; tenth++) {
            for (int anchor = 0; anchor < anchors.length; anchor++) {
                extraFont(
                    root, protocol, "rounded_" + tenth * 10, anchors[anchor],
                    base + ((79 + tenth - 5) * 9 + anchor) * count - minY,
                    "rounded", 14, "\"\\ue100\\ue101\\ue102\\ue103\\ue104\\ue105\\ue106\\ue107\\ue108\"", false
                );
                extraFont(
                    root, protocol, "pixel_" + tenth * 10, anchors[anchor],
                    base + ((85 + tenth - 5) * 9 + anchor) * count - minY,
                    "pixel", 5, "\"\\ue100\"", false
                );
            }
        }

        try (var files = Files.walk(versionPack.resolve("assets"))) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String content = Files.readString(file).replace("@yCount@", Integer.toString(count));

                for (String key : protocol.stringPropertyNames()) {
                    content = content.replace("@" + key + "@", protocol.getProperty(key));
                }

                write(root, versionPack.relativize(file).toString(), content);
            }
        }

        write(root, "vexcore-screen-ui.properties", Files.readString(versionPack.resolve("protocol.properties")));
    }

    private static void extraFont(
        Path root,
        Properties protocol,
        String kind,
        String anchor,
        int encoded,
        String texture,
        int height,
        String chars,
        boolean spaces
    ) throws Exception {
        int ascent =
            8 - (encoded * Integer.parseInt(protocol.getProperty("stride")) + Integer.parseInt(protocol.getProperty(
                "bias")));

        write(
            root,
            "assets/vexcore/font/ui/" + protocol.getProperty("renderer") + "/" + kind + "/" + anchor + "/y_0.json",
            "{\"providers\":[" + (spaces ? "{\"type\":\"space\",\"advances\":{\" \":5,\"\\u00a0\":5}}," : "")
                + "{\"type\":\"bitmap\",\"file\":\"vexcore:ui/" + texture + ".png\",\"height\":" + height
                + ",\"ascent\":" + ascent + ",\"chars\":[" + chars + "]}]}"
        );
    }

    private static BufferedImage marked(BufferedImage source, int columns, int rows) {
        int width = source.getWidth() / columns;
        int height = source.getHeight() / rows;
        BufferedImage output = new BufferedImage(source.getWidth(), (height + 2) * rows, BufferedImage.TYPE_INT_ARGB);

        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                boolean visible = false;

                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        int pixel = source.getRGB(col * width + x, row * height + y);

                        visible |= (pixel >>> 24) != 0;
                        output.setRGB(col * width + x, row * (height + 2) + 2 + y, pixel);
                    }
                }

                if (visible) {
                    output.setRGB(col * width, row * (height + 2), 0x01565831);
                    output.setRGB(col * width, row * (height + 2) + 1, 0x01434F52);
                }
            }
        }

        return output;
    }

    private static void generateUpgradeRitual(Path root, Properties protocol, Path artwork) throws Exception {
        var forge = ImageIO.read(artwork.resolve("upgrade-forge.png").toFile());
        if (forge == null || forge.getWidth() != 72 || forge.getHeight() != 72) {
            throw new IllegalArgumentException("Upgrade forge artwork must use its owned 72x72 pixel canvas");
        }
        upgradeSprite(root, protocol, "frame", upgradeFrame());
        for (int phase = 0; phase < 16; phase++) {
            upgradeSprite(root, protocol, "core_" + phase, upgradeCore(forge, phase, false));
            upgradeSprite(root, protocol, "burst_" + phase, upgradeCore(forge, phase, true));
            upgradeSprite(root, protocol, "success_" + phase, upgradeSuccess(phase));
        }
        for (int rune = 1; rune <= 3; rune++) {
            upgradeSprite(root, protocol, "rune_" + rune, upgradeRune(rune, true));
            upgradeSprite(root, protocol, "rune_" + rune + "_inactive", upgradeRune(rune, false));
        }
        for (int fill = 0; fill <= 180; fill++) {
            BufferedImage bar = new BufferedImage(180, 12, BufferedImage.TYPE_INT_ARGB);
            for (int x = 0; x < fill; x++) {
                for (int y = 0; y < 12; y++) {
                    int color = y == 0 ? 0xFFC9A8DD : y == 1 ? 0xFFAD83C8
                        : y == 11 ? 0xFF70517F : y == 10 ? 0xFF815B96 : 0xFF8D65A3;
                    bar.setRGB(x, y, color);
                }
            }
            upgradeSprite(root, protocol, "bar_" + fill, bar);
        }
    }

    private static BufferedImage upgradeFrame() {
        var image = new BufferedImage(224, 240, BufferedImage.TYPE_INT_ARGB);
        // All four corners have the same one-pixel cut; only the bevel lighting is directional.
        for (int y = 0; y < 240; y++) {
            for (int x = 0; x < 224; x++) {
                int edgeX = Math.min(x, 223 - x);
                int edgeY = Math.min(y, 239 - y);
                if (edgeX == 0 && edgeY == 0) {
                    continue;
                }
                int edge = Math.min(edgeX, edgeY);
                boolean lit = Math.min(x, y) <= Math.min(223 - x, 239 - y);
                int color = switch (edge) {
                    case 0 -> 0xFF101010;
                    case 1 -> lit ? 0xFFFFFFFF : 0xFF555555;
                    case 2 -> lit ? 0xFFDBDBDB : 0xFF8B8B8B;
                    default -> 0xFFC6C6C6;
                };
                image.setRGB(x, y, color);
            }
        }
        var graphics = image.createGraphics();
        graphics.setColor(new Color(0x8B8B8B));
        graphics.fillRect(24, 61, 176, 1);
        graphics.setColor(Color.WHITE);
        graphics.fillRect(24, 62, 176, 1);
        graphics.setColor(new Color(0xBDBDBD));
        graphics.fillRect(20, 177, 184, 14);
        graphics.setColor(new Color(0xDFDBE2));
        graphics.fillRect(20, 177, 184, 1);
        graphics.setColor(new Color(0xE5E5E5));
        graphics.fillRect(20, 178, 1, 13);
        graphics.setColor(new Color(0x99909F));
        graphics.fillRect(20, 190, 184, 1);
        graphics.setColor(new Color(0xAAA1B0));
        graphics.fillRect(203, 178, 1, 13);
        graphics.setColor(new Color(0xA29BA7));
        graphics.fillRect(58, 167, 108, 1);
        graphics.setColor(new Color(0xE2DDE5));
        graphics.fillRect(58, 168, 108, 1);
        for (int center : new int[]{72, 112, 152}) {
            graphics.setColor(new Color(0x83768F));
            graphics.fillRect(center - 2, 166, 4, 1);
            graphics.setColor(new Color(0xA895B8));
            graphics.fillRect(center - 1, 167, 2, 2);
        }
        graphics.dispose();
        return image;
    }

    private static BufferedImage upgradeRune(int rune, boolean active) {
        String[] rows = switch (rune) {
            case 1 -> new String[]{"11111", "00001", "00111", "00100", "00100", "11100"};
            case 2 -> new String[]{"10000", "10000", "10111", "10101", "11101", "00001"};
            default -> new String[]{"00111", "00100", "11110", "10000", "11100", "00100"};
        };
        boolean[][] mask = new boolean[24][28];
        for (int row = 0; row < rows.length; row++) {
            for (int column = 0; column < rows[row].length(); column++) {
                if (rows[row].charAt(column) != '1') {
                    continue;
                }
                // Expand four-pixel letter strokes by one pixel on every side: six-pixel stems.
                for (int y = -1; y <= 4; y++) {
                    for (int x = -1; x <= 4; x++) {
                        mask[2 + column * 4 + x][2 + row * 4 + y] = true;
                    }
                }
            }
        }
        var image = new BufferedImage(22, 26, BufferedImage.TYPE_INT_ARGB);
        for (int y = 1; y <= 26; y++) {
            for (int x = 1; x <= 22; x++) {
                if (!mask[x][y]) {
                    continue;
                }
                boolean lit = !mask[x - 1][y] || !mask[x][y - 1];
                boolean shaded = !mask[x + 1][y] || !mask[x][y + 1];
                int color = active ? 0xFF9560B8 : 0xFF858087;
                if (lit) {
                    color = active ? 0xFFD8B5EE : 0xFFAAA6AC;
                } else if (shaded) {
                    color = active ? 0xFF55306F : 0xFF56515A;
                }
                image.setRGB(x - 1, y - 1, color);
            }
        }
        return image;
    }

    private static BufferedImage upgradeCore(BufferedImage forge, int phase, boolean success) {
        var image = new BufferedImage(72, 72, BufferedImage.TYPE_INT_ARGB);
        int pulse = success ? Math.max(0, 42 - phase * 3) : phase <= 8 ? phase : 16 - phase;
        int lift = success ? (int) Math.round(3 * Math.sin(phase * Math.PI / 15)) : 0;
        for (int y = 0; y < 72; y++) {
            for (int x = 0; x < 72; x++) {
                int color = forge.getRGB(x, y);
                boolean amethyst = false;
                if ((color >>> 24) != 0) {
                    int red = color >> 16 & 255;
                    int green = color >> 8 & 255;
                    int blue = color & 255;
                    // Only amethyst breathes; the approved metal shading stays fixed.
                    amethyst = red - green > 12 && blue - green > 18;
                    int brightness = amethyst ? pulse : 0;
                    color = 0xFF000000 | Math.min(255, red + brightness) << 16
                        | Math.min(255, green + brightness) << 8 | Math.min(255, blue + brightness);
                } else if (success) {
                    int dx = Math.abs(x * 2 - 71);
                    int spread = 25 + phase * 2;
                    int sparkY = 12 - phase / 3;
                    if (Math.abs(dx - spread) <= 1 && Math.abs(y - sparkY) <= 1
                        || Math.abs(dx - spread) <= 3 && y == sparkY) {
                        color = whiteAlpha(Math.max(0, 240 - phase * 16));
                    }
                }
                if ((color >>> 24) != 0) {
                    image.setRGB(x, amethyst && y <= 28 ? y - lift : y, color);
                }
            }
        }
        return image;
    }

    private static BufferedImage upgradeSuccess(int phase) {
        var image = new BufferedImage(184, 104, BufferedImage.TYPE_INT_ARGB);
        // Both angular shockwaves travel behind the forge and runes, inside the existing text gutters.
        for (int wave = 0; wave < 2; wave++) {
            int age = phase - wave * 4;
            if (age < 0 || age > 10) {
                continue;
            }
            int radius = 12 + age * 7;
            int alpha = (10 - age) * (wave == 0 ? 20 : 14);
            for (int y = 3; y < 99; y++) {
                for (int x = 3; x < 92; x++) {
                    double distance = Math.abs(x - 91.5) + Math.abs(y - 37) * 2.5;
                    if (Math.abs(distance - radius) <= 0.75) {
                        successPixel(image, x, y, alpha << 24 | 0xA782C0);
                    } else if (Math.abs(distance - radius + 2) <= 0.75) {
                        successPixel(image, x, y, alpha << 24 | 0xF0DFFF);
                    }
                }
            }
        }
        // Eighteen mirrored trajectories create three overlapping showers instead of one pair of sparks.
        for (int star = 0; star < 18; star++) {
            int delay = star / 6 * 3 + star % 3;
            int age = phase - delay;
            int lifetime = Math.min(8, 15 - delay);
            if (age < 0 || age >= lifetime) {
                continue;
            }
            double travel = age / (double) lifetime;
            int targetX = 8 + star * 29 % 74;
            int targetY = 9 + star * 37 % 82;
            int x = (int) Math.round(targetX + (1 - travel) * 10);
            int y = (int) Math.round(targetY - travel * 8);
            int radius = age <= 2 ? 3 : age <= 5 ? 2 : 1;
            int alpha = Math.min(255, 320 - age * 32);
            successStar(image, x, y, radius, alpha, star % 3 == 0);
        }
        // The first impact connects the floating crystal to the working surface with a short light shaft.
        if (phase < 4) {
            for (int y = 8; y <= 34; y++) {
                successPixel(image, 91, y, (150 - phase * 35) << 24 | 0xF5E9FF);
            }
        }
        return image;
    }

    private static void successStar(BufferedImage image, int x, int y, int radius, int alpha, boolean warm) {
        for (int offset = -radius; offset <= radius; offset++) {
            int color = alpha << 24 | (Math.abs(offset) == radius ? 0xB397C5 : warm ? 0xFFF0CE : 0xF8EFFF);
            successPixel(image, x + offset, y, color);
            successPixel(image, x, y + offset, color);
        }
        if (radius >= 2) {
            for (int offset : new int[]{-1, 1}) {
                successPixel(image, x + offset, y - 1, (alpha * 2 / 3) << 24 | 0xD5BAE5);
                successPixel(image, x + offset, y + 1, (alpha * 2 / 3) << 24 | 0xD5BAE5);
            }
        }
    }

    private static void successPixel(BufferedImage image, int x, int y, int color) {
        if (x >= 0 && x < image.getWidth() / 2 && y >= 0 && y < image.getHeight() && (color >>> 24) != 0) {
            image.setRGB(x, y, color);
            image.setRGB(image.getWidth() - 1 - x, y, color);
        }
    }

    private static int whiteAlpha(int alpha) {
        return alpha == 0 ? 0 : Math.min(255, alpha) << 24 | 0xFFFFFF;
    }

    private static void upgradeSprite(Path root, Properties protocol, String name, BufferedImage content)
        throws Exception {
        if (content.getWidth() > 254 || content.getHeight() > 240) {
            throw new IllegalArgumentException("Upgrade sprite exceeds the bounded pixel canvas");
        }
        BufferedImage canvas = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
        var graphics = canvas.createGraphics();
        graphics.drawImage(content, 0, 2, null);
        graphics.dispose();
        canvas.setRGB(0, 0, 0x01565831);
        canvas.setRGB(0, 1, 0x01434F52);
        // Invisible width sentinel preserves bitmap-font advance for an empty progress bar.
        canvas.setRGB(content.getWidth() - 1, 0, 0x01FFFFFF);
        png(root, "assets/vexcore/textures/ui/upgrade/" + name + ".png", canvas);
        int count = Integer.parseInt(protocol.getProperty("maxY"))
            - Integer.parseInt(protocol.getProperty("minY")) + 1;
        int encoded = Integer.parseInt(protocol.getProperty("base")) + (78 * 9 + 4) * count
            - Integer.parseInt(protocol.getProperty("minY"));
        int ascent = 8 - (encoded * Integer.parseInt(protocol.getProperty("stride"))
            + Integer.parseInt(protocol.getProperty("bias")));
        write(root, "assets/vexcore/font/ui/" + protocol.getProperty("renderer")
            + "/sprite/upgrade/" + name + "/100/center.json",
            "{\"providers\":[{\"type\":\"bitmap\",\"file\":\"vexcore:ui/upgrade/" + name
                + ".png\",\"height\":256,\"ascent\":" + ascent + ",\"chars\":[\"\\ue100\"]}]}");
    }

    private static void write(Path root, String file, String content) throws Exception {
        Path output = root.resolve(file);

        Files.createDirectories(output.getParent());
        Files.writeString(output, content);
    }

    private static void png(Path root, String file, BufferedImage image) throws Exception {
        Path output = root.resolve(file);

        Files.createDirectories(output.getParent());

        if (!ImageIO.write(image, "PNG", output.toFile())) {
            throw new IllegalStateException("PNG writer missing");
        }
    }
}
