package dev.vexsoft.core.api.network.admission;

import dev.vexsoft.core.api.network.ServerId;
import dev.vexsoft.core.api.world.ServerPosition;
import java.util.Objects;

/** Configured destination and hard admission limits for one backend. */
public record AdmissionEndpoint(ServerPosition destination, int maximumPlayers, int maximumTransfers, ServerId server) {

    /** Creates a backend with an explicit arrival position. */
    public AdmissionEndpoint(final ServerPosition destination, final int maximumPlayers, final int maximumTransfers) {
        this(destination, maximumPlayers, maximumTransfers, destination.server());
    }

    /** Creates a backend whose gameplay plugin controls the arrival location. */
    public static AdmissionEndpoint serverOnly(final ServerId server, final int maximumPlayers, final int maximumTransfers) {
        return new AdmissionEndpoint(null, maximumPlayers, maximumTransfers, server);
    }

    /** Validates the destination and bounded capacity limits. */
    public AdmissionEndpoint {
        if (server == null && destination != null) {
            server = destination.server();
        }
        Objects.requireNonNull(server, "server");
        if (destination != null && !destination.server().equals(server)) {
            throw new IllegalArgumentException("Endpoint server mismatch");
        }
        if (maximumPlayers < 1 || maximumPlayers > 5000 || maximumTransfers < 1 || maximumTransfers > 64) {
            throw new IllegalArgumentException("Invalid admission endpoint capacity");
        }
    }
}
