package dev.vexsoft.core.api.network.admission;

import dev.vexsoft.core.api.network.ServerId;
import dev.vexsoft.core.api.world.ServerPosition;
import java.util.UUID;

/** Detached entry status for rendering; queue positions are one-based and zero outside the queue. */
public record AdmissionStatus(
    UUID requestId, AdmissionStage stage, int position, ServerPosition destination, long leaseEndsAt, UUID reservationId, ServerId server
) {

    /** Resolves positioned reservations published before the server field was introduced. */
    public AdmissionStatus {
        if (destination != null) {
            if (server != null && !server.equals(destination.server())) {
                throw new IllegalArgumentException("Reservation server mismatch");
            }
            server = destination.server();
        }
    }

    /** Describes a reservation with an explicit position or an unassigned queue entry. */
    public AdmissionStatus(final UUID requestId, final AdmissionStage stage, final int position,
        final ServerPosition destination, final long leaseEndsAt, final UUID reservationId) {
        this(requestId, stage, position, destination, leaseEndsAt, reservationId, destination == null ? null : destination.server());
    }
}
