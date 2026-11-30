package dev.vexsoft.core.paper.packets.service.connection;

import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.paper.actionbar.service.ActionBarCoordinatorService;
import dev.vexsoft.core.paper.interactiveui.service.InteractiveUiCoordinatorService;
import dev.vexsoft.core.paper.packets.interaction.FakeInteraction;
import dev.vexsoft.core.paper.packets.internal.PacketDuplexHandler;
import dev.vexsoft.core.paper.packets.internal.PacketInteractionInput;
import dev.vexsoft.core.paper.packets.service.block.VirtualBlockPacketAdapterService;
import dev.vexsoft.core.paper.packets.service.block.VirtualBlockService;
import dev.vexsoft.core.paper.packets.service.display.VirtualPassengerOverlayService;
import dev.vexsoft.core.paper.packets.service.interaction.HologramInteractionAdapterService;
import dev.vexsoft.core.paper.packets.service.interaction.InteractionTrackerService;
import dev.vexsoft.core.paper.packets.service.interaction.TrackedInteraction;
import dev.vexsoft.core.paper.packets.service.item.FakeItemMetaStoreService;
import dev.vexsoft.core.paper.packets.service.item.ItemMetaPacketAdapterService;
import dev.vexsoft.core.paper.service.scheduler.ScheduleService;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Coordinates player packet interception, virtual interactions, and item-presentation rewriting. */
@Dependencies({
    PacketConnectionAdapterService.class,
    PacketTransportAdapterService.class,
    HologramInteractionAdapterService.class,
    ItemMetaPacketAdapterService.class,
    InteractionTrackerService.class,
    FakeItemMetaStoreService.class,
    ScheduleService.class,
    InteractiveUiCoordinatorService.class,
    VirtualPassengerOverlayService.class,
    VirtualBlockService.class,
    VirtualBlockPacketAdapterService.class,
    ActionBarCoordinatorService.class
})
public final class VexPacketConnectionService implements PacketConnectionService, PacketDuplexHandler, AutoCloseable {

    private final PacketConnectionAdapterService connection;
    private final PacketTransportAdapterService transport;
    private final HologramInteractionAdapterService interactions;
    private final ItemMetaPacketAdapterService itemMeta;
    private final InteractionTrackerService interactionsTracker;
    private final FakeItemMetaStoreService itemMetaStore;
    private final ScheduleService scheduler;
    private final InteractiveUiCoordinatorService interactiveUi;
    private final VirtualPassengerOverlayService virtualPassengers;
    private final VirtualBlockService virtualBlocks;
    private final VirtualBlockPacketAdapterService virtualBlockPackets;
    private final ActionBarCoordinatorService actionBars;
    private final ConcurrentHashMap<UUID, PendingInput> pending = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Object> sessions = new ConcurrentHashMap<>();

    public VexPacketConnectionService(final VexServiceRegistry services) {
        this.connection = services.require(PacketConnectionAdapterService.class);
        this.transport = services.require(PacketTransportAdapterService.class);
        this.interactions = services.require(HologramInteractionAdapterService.class);
        this.itemMeta = services.require(ItemMetaPacketAdapterService.class);
        this.interactionsTracker = services.require(InteractionTrackerService.class);
        this.itemMetaStore = services.require(FakeItemMetaStoreService.class);
        this.scheduler = services.require(ScheduleService.class);
        this.interactiveUi = services.require(InteractiveUiCoordinatorService.class);
        this.virtualPassengers = services.require(VirtualPassengerOverlayService.class);
        this.virtualBlocks = services.require(VirtualBlockService.class);
        this.virtualBlockPackets = services.require(VirtualBlockPacketAdapterService.class);
        this.actionBars = services.require(ActionBarCoordinatorService.class);
    }

    @Override
    public void inject(final Player player) {
        UUID viewerId = player.getUniqueId();
        Object session = new Object();
        if (sessions.putIfAbsent(viewerId, session) != null) {
            return;
        }
        virtualPassengers.removeViewer(viewerId);
        virtualBlocks.bind(viewerId, player.getWorld().getKey().asString());
        connection.inject(player, new PacketDuplexHandler() {
            @Override
            public Object write(final UUID viewer, final Object packet) {
                return sessions.get(viewer) == session ? VexPacketConnectionService.this.write(viewer, packet) : packet;
            }

            @Override
            public Object read(final UUID viewer, final Object packet) {
                return sessions.get(viewer) == session ? VexPacketConnectionService.this.read(viewer, packet) : packet;
            }
        });
    }

    @Override
    public void uninject(final Player player) {
        transport.clearInventorySynchronization(player.getUniqueId());
        transport.setWorldEffectsIsolated(player, false);
        sessions.remove(player.getUniqueId());
        pending.remove(player.getUniqueId());
        virtualPassengers.removeViewer(player.getUniqueId());
        virtualBlocks.disconnect(player.getUniqueId());
        connection.uninject(player);
    }

    @Override
    public Object write(final UUID viewerId, final Object packet) {
        Object visible = transport.filterWorldEffects(viewerId, packet);
        if (visible == null) {
            return null;
        }
        visible = transport.filterInventorySynchronization(viewerId, visible);
        if (visible != null && actionBars.isSuppressed(viewerId)) {
            visible = transport.suppressActionBar(visible);
        }
        if (visible == null) {
            return null;
        }
        Object rewritten = interactiveUi.preserveTarget(viewerId,
            itemMeta.rewriteOutbound(viewerId, visible, itemMetaStore));
        return virtualBlockPackets.rewrite(viewerId, virtualPassengers.rewriteOutbound(viewerId, rewritten));
    }

    @Override
    public Object read(final UUID viewerId, final Object packet) {
        Object sanitized = itemMeta.sanitizeInbound(viewerId, packet, itemMetaStore);
        virtualBlockPackets.predict(viewerId, sanitized);

        if (interactiveUi.consume(viewerId, sanitized)) {
            return null;
        }
        Optional<PacketInteractionInput> input = interactions.decode(sanitized);

        if (input.isEmpty()) {
            return sanitized;
        }

        PacketInteractionInput interaction = input.get();
        Optional<TrackedInteraction> tracked = interactionsTracker.find(viewerId, interaction.getEntityId());

        if (tracked.isEmpty()) {
            return sanitized;
        }

        if (interactionsTracker.isInputBlocked(viewerId)) {
            return null;
        }

        Player player = Bukkit.getPlayer(viewerId);

        if (player != null) {
            boolean[] schedule = {false};
            PendingInput batch = pending.compute(
                viewerId,
                (ignored, current) -> {
                    if (current == null) {
                        current = new PendingInput();
                        schedule[0] = true;
                    }

                    synchronized (current) {
                        if (current.inputs.size() < 8) {
                            current.inputs.addLast(interaction);
                        }
                    }

                    return current;
                }
            );

            if (schedule[0]) {
                try {
                    if (scheduler.runFor(
                        player,
                        () -> {
                            if (!pending.remove(viewerId, batch) || !player.isOnline()
                                || interactionsTracker.isInputBlocked(viewerId)) {
                                return;
                            }

                            List<PacketInteractionInput> inputs;

                            synchronized (batch) {
                                inputs = List.copyOf(batch.inputs);
                            }

                            inputs.forEach(next -> dispatch(player, next));
                        },
                        () -> pending.remove(viewerId, batch)
                    ).isEmpty()) {
                        pending.remove(viewerId, batch);
                    }
                } catch (RuntimeException failure) {
                    pending.remove(viewerId, batch);
                    throw failure;
                }
            }
        }

        return null;
    }

    @Override
    public void close() {
        pending.clear();
        Bukkit.getOnlinePlayers().forEach(this::uninject);
        sessions.clear();
    }

    private void dispatch(final Player player, final PacketInteractionInput input) {
        interactionsTracker.find(player.getUniqueId(), input.getEntityId())
            .ifPresent(interaction -> interaction.getInteractHandler()
                .handle(new FakeInteraction(
                    player,
                    interaction.getHandle(),
                    input.getInteractionType(),
                    input.getHand()
                )));
    }

    /** Queues decoded packet interactions until the player's entity scheduler processes them. */
    public static final class PendingInput {

        private final Deque<PacketInteractionInput> inputs = new ArrayDeque<>();
    }
}
