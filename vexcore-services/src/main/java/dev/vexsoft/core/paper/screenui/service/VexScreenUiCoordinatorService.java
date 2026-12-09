package dev.vexsoft.core.paper.screenui.service;

import dev.vexsoft.core.api.player.VexPlayer;
import dev.vexsoft.core.api.player.profile.PlayerProfileContext;
import dev.vexsoft.core.api.player.profile.ProfileDomain;
import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.ServiceOwner;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.paper.scheduler.VexTask;
import dev.vexsoft.core.paper.screenui.ScreenUi;
import dev.vexsoft.core.paper.screenui.UiNode;
import dev.vexsoft.core.paper.screenui.UiTexture;
import dev.vexsoft.core.paper.screenui.dialogue.DialoguePanelLayout;
import dev.vexsoft.core.paper.screenui.dialogue.PreparedDialogue;
import dev.vexsoft.core.paper.screenui.layout.TextBlockLayout;
import dev.vexsoft.core.paper.screenui.layout.TextureLayout;
import dev.vexsoft.core.paper.screenui.panel.UiPanelBounds;
import dev.vexsoft.core.paper.screenui.panel.UiPanelLayout;
import dev.vexsoft.core.paper.screenui.progression.ExperienceGainNotice;
import dev.vexsoft.core.paper.screenui.progression.ProgressionLayout;
import dev.vexsoft.core.paper.screenui.progression.ProgressionOverlay;
import dev.vexsoft.core.paper.screenui.render.ProgressionRenderer;
import dev.vexsoft.core.paper.screenui.render.RewardCardRenderer;
import dev.vexsoft.core.paper.screenui.render.ScreenUiDialogueLayout;
import dev.vexsoft.core.paper.screenui.render.ScreenUiPanelRenderer;
import dev.vexsoft.core.paper.screenui.render.ScreenUiRenderer;
import dev.vexsoft.core.paper.screenui.reward.RewardCard;
import dev.vexsoft.core.paper.screenui.reward.RewardCardLayout;
import dev.vexsoft.core.paper.screenui.version.ScreenUiVersionDefinition;
import dev.vexsoft.core.paper.service.scheduler.ScheduleService;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Synchronized;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.entity.Player;

/** One shared bossbar and at most one queued render per player; no periodic idle tasks. */
@Dependencies({
    ScheduleService.class,
    ScreenUiVersionDefinition.class
})
public final class VexScreenUiCoordinatorService implements ScreenUiCoordinatorService, AutoCloseable {

    private static final String PROGRESSION_SCREEN = "vexcore:progression";
    private static final int MAX_PENDING_PROGRESSION = 8;

    // Handles and scheduled callbacks share one private monitor, independent of locks taken by callers.
    private final Object lock = new Object();
    private final ScheduleService schedules;
    private final ScreenUiVersionDefinition version;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private boolean closed;

    public VexScreenUiCoordinatorService(VexServiceRegistry services) {
        schedules = services.require(ScheduleService.class);
        version = services.require(ScreenUiVersionDefinition.class);
    }

    @Override
    @Synchronized("lock")
    public void showProgression(ServiceOwner owner, VexPlayer account, List<? extends ProgressionOverlay> notices) {
        var viewer = account.findPlatformPlayer(Player.class).orElse(null);
        if (closed || notices.isEmpty() || viewer == null || !viewer.isOnline()) {
            return;
        }

        var active = (Handle) find(owner, viewer, PROGRESSION_SCREEN).orElse(null);
        if (active != null && (active.progression == null || !active.progression.matches(account, viewer))) {
            active.close();
            active = null;
        }
        Session session = sessions.get(viewer.getUniqueId());
        if (active == null && session != null && session.screens.size() >= 8) {
            return;
        }
        if (active == null) {
            active = (Handle) open(owner, viewer, PROGRESSION_SCREEN);
            active.progression = new ProgressionBatch(account, viewer);
        }
        for (ProgressionOverlay notice : notices) {
            if (active.progression.pending.size() >= MAX_PENDING_PROGRESSION) {
                active.progression.pending.removeFirst();
            }
            active.progression.pending.addLast(notice);
        }
        if (active.progression.task == null) {
            startProgression(active);
        }
    }

    private void startProgression(Handle handle) {
        var batch = handle.progression;
        var viewer = handle.session.player;
        if (!batch.matches(batch.account, viewer) || batch.pending.isEmpty()) {
            handle.close();
            return;
        }
        long started = viewer.getWorld().getGameTime() + 2;
        var notice = batch.pending.removeFirst();
        batch.ends = started + (notice instanceof ExperienceGainNotice
            ? ProgressionLayout.EXPERIENCE_LIFETIME : ProgressionLayout.LIFETIME);
        try {
            handle.put("notice", new Element(40, ProgressionRenderer.render(notice, started), null));
            if (!handle.closed && batch.task == null) {
                batch.task = schedules.runForTimer(viewer, 1, 1, () -> tickProgression(handle), handle::close)
                    .orElse(null);
                if (batch.task == null) {
                    handle.close();
                }
            }
        } catch (RuntimeException failure) {
            handle.close();
            throw failure;
        }
    }

    @Synchronized("lock")
    private void tickProgression(Handle handle) {
        if (handle.closed) {
            return;
        }
        var batch = handle.progression;
        Player viewer = handle.session.player;
        if (!batch.matches(batch.account, viewer)) {
            handle.close();
        } else if (viewer.getWorld().getGameTime() >= batch.ends) {
            startProgression(handle);
        }
    }

    @Override
    @Synchronized("lock")
    public ScreenUi open(ServiceOwner owner, Player player, String id) {
        validId(id);
        Objects.requireNonNull(owner, "owner");

        if (closed || !player.isOnline()) {
            throw new IllegalStateException("UI is unavailable");
        }

        Session session = sessions.computeIfAbsent(player.getUniqueId(), ignored -> new Session(player));
        ScreenKey key = new ScreenKey(owner, id);
        Handle existing = session.screens.get(key);

        if (existing != null) {
            return existing;
        }

        if (session.screens.size() >= 8) {
            throw new IllegalStateException("At most eight screens per player");
        }

        Handle handle = new Handle(session, key);

        session.screens.put(key, handle);

        return handle;
    }

    @Override
    public void validateDialogueLayout(DialoguePanelLayout layout) {
        ScreenUiDialogueLayout.validate(layout, version);
    }

    @Override
    public PreparedDialogue prepareDialogue(Component speaker, List<Component> paragraphs, DialoguePanelLayout layout) {
        return ScreenUiDialogueLayout.prepare(speaker, paragraphs, layout, version);
    }

    @Override
    @Synchronized("lock")
    public Optional<ScreenUi> find(ServiceOwner owner, Player player, String id) {
        Session session = sessions.get(player.getUniqueId());

        return session == null ? Optional.empty() : Optional.ofNullable(session.screens.get(new ScreenKey(owner, id)));
    }

    @Override
    @Synchronized("lock")
    public void closeOwner(ServiceOwner owner) {
        for (Session session : List.copyOf(sessions.values())) {
            for (Handle handle : List.copyOf(session.screens.values())) {
                if (handle.key.owner() == owner) {
                    handle.close();
                }
            }
        }
    }

    @Override
    @Synchronized("lock")
    public void discard(Player player) {
        Session session = sessions.get(player.getUniqueId());

        if (session != null && session.player == player) {
            retire(session);
        }
    }

    private void retire(Session session) {
        if (!sessions.remove(session.player.getUniqueId(), session)) {
            return;
        }

        if (session.task != null) {
            session.task.cancel();
        }

        session.task = null;
        session.screens.values().forEach(handle -> {
            handle.closed = true;
            handle.elements.clear();
            handle.clearProgression();
        });
        session.screens.clear();

        if (session.shown) {
            session.player.hideBossBar(session.bar);
        }

        session.shown = false;
    }

    @Override
    @Synchronized("lock")
    public void close() {
        closed = true;

        for (Session session : List.copyOf(sessions.values())) {
            retire(session);
        }
    }

    private void request(Session session) {
        if (session.pending) {
            return;
        }

        session.pending = true;

        try {
            var task = schedules.runForLater(
                session.player,
                1,
                () -> render(session),
                () -> {
                    synchronized (lock) {
                        retire(session);
                    }
                }
            );

            if (task.isEmpty()) {
                retire(session);
            } else {
                session.task = task.get();
            }
        } catch (RuntimeException failure) {
            retire(session);
            throw failure;
        }
    }

    @Synchronized("lock")
    private void render(Session session) {
        if (closed || sessions.get(session.player.getUniqueId()) != session) {
            return;
        }

        session.pending = false;
        session.task = null;

        if (!session.player.isOnline()) {
            retire(session);

            return;
        }

        try {
            List<Element> elements = session.screens.values()
                .stream()
                .flatMap(handle -> handle.elements.values().stream())
                .sorted(Comparator.comparingInt(Element::layer))
                .toList();

            if (elements.isEmpty()) {
                if (session.shown) {
                    session.player.hideBossBar(session.bar);
                }

                session.shown = false;

                return;
            }

            var builder = Component.text();

            elements.forEach(element -> builder.append(element.rendered()));
            Component content = builder.build();

            if (!content.equals(session.bar.name())) {
                session.bar.name(content);
            }

            if (!session.shown) {
                session.player.showBossBar(session.bar);
                session.shown = true;
            }
        } catch (RuntimeException failure) {
            retire(session);
            throw failure;
        }
    }

    private static void validId(String id) {
        if (id == null || !id.matches("[a-zA-Z0-9_.:/-]{1,80}")) {
            throw new IllegalArgumentException("Invalid UI id");
        }
    }

    private static int cost(Component component) {
        int result = 1 + (component instanceof TextComponent text ? text.content().length() : 0);

        for (Component child : component.children()) {
            result += cost(child);
        }

        return result;
    }

    /** Identifies one owner's screen inside a player session. */
    public record ScreenKey(ServiceOwner owner, String id) {

    }

    /** Stores an element's rendered content, layer, and optional text layout. */
    public record Element(int layer, Component rendered, TextBlockLayout textLayout) {

    }

    private static final class ProgressionBatch {

        private final VexPlayer account;
        private final UUID world;
        private final Map<ProfileDomain, PlayerProfileContext> contexts;
        private final ArrayDeque<ProgressionOverlay> pending = new ArrayDeque<>();
        private VexTask task;
        private long ends;

        private ProgressionBatch(VexPlayer account, Player viewer) {
            this.account = account;
            world = viewer.getWorld().getUID();
            contexts = Map.copyOf(account.profileContexts());
        }

        private boolean matches(VexPlayer candidate, Player viewer) {
            return account == candidate && viewer.isOnline()
                && account.findPlatformPlayer(Player.class).orElse(null) == viewer
                && world.equals(viewer.getWorld().getUID()) && contexts.equals(account.profileContexts());
        }
    }

    /** Holds a player's screens, shared boss bar, and pending render task. */
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Session {

        private final Player player;
        private final Map<ScreenKey, Handle> screens = new LinkedHashMap<>();
        private final BossBar bar =
            BossBar.bossBar(Component.empty(), 0, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
        private boolean pending;
        private VexTask task;
        private boolean shown;
    }

    /** Updates one screen's elements and schedules rendering through its player session. */
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public final class Handle implements ScreenUi {

        private final Session session;
        private final ScreenKey key;
        private final Map<String, Element> elements = new LinkedHashMap<>();
        private ProgressionBatch progression;
        @Getter(onMethod_ = @Override)
        private volatile boolean closed;

        private void clearProgression() {
            if (progression != null && progression.task != null) {
                progression.task.cancel();
            }
            progression = null;
        }

        @Override
        public void rewardCard(String id, RewardCard card, Component subtitle, RewardCardLayout layout) {
            put(id, new Element(30, RewardCardRenderer.render(card, subtitle, layout), null));
        }

        private void put(String id, Element value) {
            validId(id);

            synchronized (lock) {
                if (closed) {
                    throw new IllegalStateException("UI handle is closed");
                }

                int count = 0;
                int size = cost(value.rendered());

                for (Handle handle : session.screens.values()) {
                    for (var entry : handle.elements.entrySet()) {
                        if (handle == this && entry.getKey().equals(id)) {
                            continue;
                        }

                        count++;
                        size += cost(entry.getValue().rendered());
                    }
                }

                if (count >= 128 || size > 16384) {
                    throw new IllegalArgumentException("Player UI capacity exceeded");
                }

                if (!value.equals(elements.put(id, value))) {
                    request(session);
                }
            }
        }

        @Override
        public UiPanelBounds measurePanel(UiNode content, UiPanelLayout layout) {
            return ScreenUiPanelRenderer.measure(content, layout);
        }

        @Override
        public UiPanelBounds panel(String id, UiNode content, UiPanelLayout layout) {
            var prepared = ScreenUiPanelRenderer.prepare(content, layout, version);
            put(id, new Element(layout.layer(), prepared.component(), null));
            return prepared.bounds();
        }

        @Override
        public void panelBackground(String id, int width, int height, UiPanelLayout layout) {
            put(
                id,
                new Element(layout.layer(), ScreenUiPanelRenderer.background(width, height, layout, version), null)
            );
        }

        @Override
        public void textBlock(String id, List<Component> lines, TextBlockLayout layout) {
            put(id, new Element(layout.layer(), ScreenUiRenderer.text(List.copyOf(lines), layout, version), layout));
        }

        @Override
        public void textureBlock(String id, UiTexture texture, TextureLayout layout) {
            put(id, new Element(layout.layer(), ScreenUiRenderer.texture(texture, layout, version), null));
        }

        @Override
        public void textureBatch(String id, List<TextureBlock> textures, int layer) {
            var rendered = Component.text();
            for (TextureBlock block : textures) {
                rendered.append(ScreenUiRenderer.texture(block.texture(), block.layout(), version));
            }
            put(id, new Element(layer, rendered.build(), null));
        }

        @Override
        public void setLines(String id, List<Component> lines) {
            synchronized (lock) {
                if (closed) {
                    throw new IllegalStateException("UI handle is closed");
                }

                Element element = elements.get(id);

                if (element == null || element.textLayout() == null) {
                    throw new IllegalArgumentException("No text block " + id);
                }

                textBlock(id, lines, element.textLayout());
            }
        }

        @Override
        public void remove(String id) {
            synchronized (lock) {
                if (!closed && elements.remove(id) != null) {
                    request(session);
                }
            }
        }

        @Override
        public void close() {
            synchronized (lock) {
                if (closed) {
                    return;
                }

                closed = true;
                elements.clear();
                clearProgression();
                session.screens.remove(key, this);

                if (session.screens.isEmpty()) {
                    retire(session);
                } else {
                    request(session);
                }
            }
        }
    }
}
