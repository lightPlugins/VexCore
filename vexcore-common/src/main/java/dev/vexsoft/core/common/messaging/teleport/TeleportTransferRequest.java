package dev.vexsoft.core.common.messaging.teleport;

import dev.vexsoft.core.api.teleport.TransferOptions;
import dev.vexsoft.core.api.network.ServerId;
import dev.vexsoft.core.api.world.ServerPosition;
import java.util.Objects;
import java.util.UUID;

/** Requests an authenticated Velocity transfer with optional fenced admission. */
public record TeleportTransferRequest(
    UUID requestId, UUID playerId, ServerPosition destination, String sourceServer, TransferOptions options
) {

    public TeleportTransferRequest(final UUID requestId, final UUID playerId, final ServerPosition destination,
        final String sourceServer) {
        this(requestId, playerId, destination, sourceServer, TransferOptions.ordinary());
    }

    /** Identifies the target even when it owns the login position. */
    public ServerId targetServer() {
        return destination == null ? options.admission().server() : destination.server();
    }

    public TeleportTransferRequest {
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(sourceServer, "sourceServer");
        options = options == null ? TransferOptions.ordinary() : options;
        var admission = options.admission();
        if (destination == null && admission == null || admission != null && (!playerId.equals(admission.playerId())
            || destination != null && !destination.server().equals(admission.server()))) {
            throw new IllegalArgumentException("Invalid transfer target or admission");
        }
    }
}
