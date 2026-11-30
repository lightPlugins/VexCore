package dev.vexsoft.core.paper.inventory.service;

import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexClassFactory;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.paper.inventory.InventoryContext;
import dev.vexsoft.core.paper.inventory.InventoryDefinition;
import dev.vexsoft.core.paper.inventory.InventoryElement;
import dev.vexsoft.core.paper.inventory.InventoryKey;
import dev.vexsoft.core.paper.inventory.InventoryView;
import dev.vexsoft.core.paper.packets.service.connection.PacketTransportAdapterService;
import dev.vexsoft.core.paper.service.inventory.InventoryService;
import dev.vexsoft.core.paper.service.scheduler.ScheduleService;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.Plugin;

/** Renders inventories and manages each player's current view and navigation history. */
@Dependencies({
    ScheduleService.class,
    PacketTransportAdapterService.class
})
public final class VexInventoryService implements InventoryService, AutoCloseable {

    private final VexServiceRegistry services;
    private final ScheduleService schedules;
    private final PacketTransportAdapterService transport;
    private final VexInventoryRenderer renderer = new VexInventoryRenderer();
    private final Map<InventoryKey, InventoryDefinition> definitions = new LinkedHashMap<>();
    private final Map<UUID, VexInventorySession> sessions = new ConcurrentHashMap<>();
    private volatile NamespacedKey defaultTooltipStyle;
    private boolean closed;

    public VexInventoryService(final VexServiceRegistry services) {
        this.services = Objects.requireNonNull(services, "services");
        this.schedules = services.require(ScheduleService.class);
        this.transport = services.require(PacketTransportAdapterService.class);

        if (!(services.getOwner() instanceof Plugin)) {
            throw new IllegalArgumentException("InventoryService owner must be a Bukkit plugin");
        }
    }

    @Override
    public void setDefaultTooltipStyle(final NamespacedKey tooltipStyle) {
        ensureOpen();
        defaultTooltipStyle = Objects.requireNonNull(tooltipStyle, "tooltipStyle");
    }

    @Override
    public void clearDefaultTooltipStyle() {
        ensureOpen();
        defaultTooltipStyle = null;
    }

    @Override
    public Optional<NamespacedKey> getDefaultTooltipStyle() {
        return Optional.ofNullable(defaultTooltipStyle);
    }

    @Override
    public synchronized void register(final Class<? extends InventoryDefinition> definitionType) {
        ensureOpen();
        InventoryDefinition definition = VexClassFactory.create(definitionType, services, "Inventory definition");
        InventoryKey key = Objects.requireNonNull(definition.getKey(), "inventory key");

        if (definitions.putIfAbsent(key, definition) != null) {
            throw new IllegalStateException("Inventory definition is already registered: " + key);
        }
    }

    @Override
    public synchronized Collection<InventoryKey> getKeys() {
        return List.copyOf(definitions.keySet());
    }

    @Override
    public void open(final Player player, final InventoryKey key) {
        execute(player, () -> openNow(player, createView(player, key), true, false));
    }

    @Override
    public void open(final Player player, final InventoryView view) {
        execute(player, () -> openNow(player, view, true, false));
    }

    @Override
    public void replace(final Player player, final InventoryKey key) {
        execute(player, () -> openNow(player, createView(player, key), false, false));
    }

    @Override
    public void replace(final Player player, final InventoryView view) {
        execute(player, () -> openNow(player, view, false, false));
    }

    @Override
    public void refresh(final Player player) {
        execute(player, () -> refreshNow(player));
    }

    @Override
    public Runnable deferSynchronization(final Player player) {
        return transport.deferInventorySynchronization(player);
    }

    @Override
    public void suspend(final Player player) {
        execute(player, () -> {
            VexInventorySession session = sessions.get(player.getUniqueId());
            if (session == null || session.getCurrentView() == null || session.isSuspended()
                || player.getOpenInventory().getTopInventory().getHolder() != session.getHolder()) {
                return;
            }
            session.setSuspended(true);
            player.closeInventory();
        });
    }

    @Override
    public void resume(final Player player, final InventoryView expectedView) {
        Objects.requireNonNull(expectedView, "expectedView");
        execute(player, () -> {
            VexInventorySession session = sessions.get(player.getUniqueId());
            if (session == null || !session.isSuspended() || session.getCurrentView() != expectedView) {
                return;
            }
            // A foreign inventory opened during the dialog also invalidates the pending return.
            if (player.getOpenInventory().getTopInventory().getType() != InventoryType.CRAFTING) {
                sessions.remove(player.getUniqueId(), session);
                expectedView.onClose(createContext(player));
                return;
            }
            display(player, expectedView, false, false, 0, false);
        });
    }

    @Override
    public void back(final Player player) {
        execute(
            player,
            () -> {
                VexInventorySession session = sessions.get(player.getUniqueId());

                if (session == null || session.getHistory().isEmpty()) {
                    closeNow(player);

                    return;
                }

                backNow(player, session, 1);
            }
        );
    }

    @Override
    public void back(final Player player, final int steps) {
        if (steps < 1) {
            throw new IllegalArgumentException("steps must be at least one");
        }

        execute(
            player,
            () -> {
                VexInventorySession session = requireSession(player);

                backNow(player, session, steps);
            }
        );
    }

    @Override
    public void backTo(final Player player, final InventoryKey key) {
        Objects.requireNonNull(key, "key");
        execute(
            player,
            () -> {
                VexInventorySession session = requireSession(player);
                int steps = 0;
                for (var entry : session.getHistory()) {
                    steps++;
                    if (entry.getKey().equals(key)) {
                        backNow(player, session, steps);
                        return;
                    }
                }
                throw new IllegalStateException("Inventory is not present in the viewer history: " + key);
            }
        );
    }

    @Override
    public void openRoot(final Player player, final InventoryKey key) {
        execute(player, () -> openNow(player, createView(player, key), false, true));
    }

    @Override
    public void openRoot(final Player player, final InventoryView view) {
        execute(player, () -> openNow(player, view, false, true));
    }

    @Override
    public void close(final Player player) {
        execute(player, () -> closeNow(player));
    }

    @Override
    public Optional<InventoryKey> getCurrentInventory(final UUID viewerId) {
        return getCurrentView(viewerId).map(InventoryView::getKey);
    }

    @Override
    public Optional<InventoryView> getCurrentView(final UUID viewerId) {
        VexInventorySession session = sessions.get(Objects.requireNonNull(viewerId, "viewerId"));

        return session == null ? Optional.empty() : Optional.ofNullable(session.getCurrentView());
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            sessions.clear();
            definitions.clear();
        }
    }

    VexInventorySession getSession(final UUID viewerId) {
        return sessions.get(viewerId);
    }

    InventoryContext createContext(final Player player) {
        return new InventoryContext(services, player, this);
    }

    void handleClose(final Player player, final VexInventoryHolder holder) {
        if (!holder.isOwnedBy(this)) {
            return;
        }
        transport.clearInventorySynchronization(player.getUniqueId());

        VexInventorySession session = sessions.get(holder.getViewerId());

        if (session == null || session.getHolder() != holder) {
            return;
        }

        if (session.isSuspended()) {
            session.setSuppressNextClose(false);
            return;
        }

        if (session.isSuppressNextClose()) {
            session.setSuppressNextClose(false);

            return;
        }

        sessions.remove(holder.getViewerId(), session);
        InventoryView current = session.getCurrentView();

        if (current != null) {
            current.onClose(createContext(player));
        }
    }

    void handleQuit(final Player player) {
        VexInventorySession session = sessions.remove(player.getUniqueId());

        if (session != null && session.getCurrentView() != null) {
            session.getCurrentView().onClose(createContext(player));
        }
    }

    private void execute(final Player player, final Runnable action) {
        ensureOpen();
        Player checkedPlayer = Objects.requireNonNull(player, "player");

        if (Bukkit.isOwnedByCurrentRegion(checkedPlayer)) {
            action.run();

            return;
        }

        schedules.runFor(checkedPlayer, action, () -> sessions.remove(checkedPlayer.getUniqueId()));
    }

    private InventoryView createView(final Player player, final InventoryKey key) {
        InventoryDefinition definition;

        synchronized (this) {
            definition = definitions.get(Objects.requireNonNull(key, "key"));
        }

        if (definition == null) {
            throw new IllegalArgumentException("Unknown inventory key: " + key);
        }

        return Objects.requireNonNull(definition.create(createContext(player)), "inventory view");
    }

    private void openNow(
        final Player player,
        final InventoryView view,
        final boolean pushHistory,
        final boolean clearHistory
    ) {
        display(player, view, pushHistory, clearHistory, 0, true);
    }

    private void backNow(final Player player, final VexInventorySession session, final int steps) {
        var target = session.getHistory().stream().skip(steps - 1L).findFirst()
            .orElseThrow(() -> new IllegalStateException("Insufficient inventory history for " + steps + " steps"));
        display(player, target.getView(), false, false, steps, true);
    }

    private void display(final Player player, final InventoryView view, final boolean pushHistory,
                         final boolean clearHistory, final int backSteps, final boolean notifyOpen) {
        Objects.requireNonNull(view, "view");
        UUID id = player.getUniqueId();
        var previous = sessions.get(id);
        var context = createContext(player);
        var holder = new VexInventoryHolder(this, id, view.getKey());
        var elements = snapshotElements(view, context);
        var inventory = renderer.render(context, view, holder, elements, defaultTooltipStyle);
        if (previous != null) {
            previous.setSuppressNextClose(true);
        }
        try {
            player.openInventory(inventory);
        } finally {
            if (previous != null) {
                previous.setSuppressNextClose(false);
            }
            var top = player.getOpenInventory().getTopInventory();
            if (previous != null && top.getHolder() != holder && top.getHolder() != previous.getHolder()
                && sessions.remove(id, previous)) {
                previous.getCurrentView().onClose(context);
            }
        }
        var top = player.getOpenInventory().getTopInventory();
        if (top.getHolder() != holder || sessions.get(id) != previous) {
            return;
        }
        var next = new VexInventorySession(id, holder);
        var current = previous == null ? null : previous.getCurrentView();
        if (previous != null && !clearHistory) {
            next.getHistory().addAll(previous.getHistory());
            if (backSteps > 0) {
                next.pop(backSteps);
            }
            if (pushHistory && current != view) {
                next.push(current);
            }
        }
        next.setInventory(top);
        next.updateRenderedElements(elements);
        next.setCurrentView(view);
        sessions.put(id, next);
        if (current != null && current != view) {
            current.onClose(context);
        }
        if (notifyOpen && sessions.get(id) == next) {
            view.onOpen(context);
        }
    }

    private void refreshNow(final Player player) {
        VexInventorySession session = sessions.get(player.getUniqueId());

        if (session == null || session.getCurrentView() == null || session.isSuspended()) {
            return;
        }

        InventoryView view = session.getCurrentView();
        InventoryContext context = createContext(player);
        Inventory openInventory = player.getOpenInventory().getTopInventory();
        boolean sameInventory =
            openInventory.getHolder() == session.getHolder();
        if (!sameInventory) {
            handleClose(player, session.getHolder());
            return;
        }
        boolean sameShape = openInventory.getSize() == view.getSize();
        boolean sameTitle = sameShape && Objects.equals(player.getOpenInventory().title(), view.getTitle(context));

        if (sameTitle) {
            var elements = snapshotElements(view, context);
            renderer.renderInto(context, openInventory, elements, defaultTooltipStyle);
            session.updateRenderedElements(elements);

            return;
        }

        display(player, view, false, false, 0, false);
    }

    private Map<Integer, InventoryElement> snapshotElements(final InventoryView view, final InventoryContext context) {
        return Map.copyOf(Objects.requireNonNull(view.getElements(context), "inventory elements"));
    }

    private void closeNow(final Player player) {
        VexInventorySession session = sessions.remove(player.getUniqueId());

        if (session != null && session.getCurrentView() != null) {
            session.getCurrentView().onClose(createContext(player));
        }

        if (session != null && !session.isSuspended()
            && player.getOpenInventory().getTopInventory().getHolder() == session.getHolder()) {
            player.closeInventory();
        }
    }

    private VexInventorySession requireSession(final Player player) {
        VexInventorySession session = sessions.get(player.getUniqueId());

        if (session == null || session.getCurrentView() == null) {
            throw new IllegalStateException("Player has no active inventory session");
        }

        return session;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("InventoryService is already closed");
        }
    }
}
