package dev.vexsoft.core.paper.teleport.service;

import dev.vexsoft.core.api.player.VexPlayer;
import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.api.teleport.TeleportResult;
import dev.vexsoft.core.api.teleport.TransferOptions;
import dev.vexsoft.core.api.world.ServerPosition;
import dev.vexsoft.core.paper.service.teleport.PlayerTeleportService;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/** Owner-scoped teleport facade backed by the core transfer coordinator. */
@Dependencies(TeleportCoordinatorService.class)
public final class VexPlayerTeleportService implements PlayerTeleportService {

    private final TeleportCoordinatorService coordinator;

    public VexPlayerTeleportService(final VexServiceRegistry services) {
        coordinator = Objects.requireNonNull(services, "services").require(TeleportCoordinatorService.class);
    }

    @Override
    public CompletableFuture<TeleportResult> connect(final VexPlayer player, final TransferOptions options) {
        return coordinator.connect(player, options);
    }

    @Override
    public CompletableFuture<TeleportResult> teleport(final VexPlayer player, final ServerPosition destination) {
        return coordinator.teleport(player, destination);
    }

    @Override
    public CompletableFuture<TeleportResult> teleport(
        final VexPlayer player, final ServerPosition destination, final TransferOptions options
    ) {
        return coordinator.teleport(player, destination, options);
    }
}
