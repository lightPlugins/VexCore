package dev.vexsoft.core.paper.world.service;

import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.api.world.ServerPosition;
import dev.vexsoft.core.api.world.WorldKey;
import dev.vexsoft.core.paper.service.scheduler.ScheduleService;
import dev.vexsoft.core.paper.service.world.WorldService;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;

/** Resolves Paper worlds and retires temporary world instances on the Core global scheduler. */
@Dependencies(ScheduleService.class)
public final class VexWorldService implements WorldService {

    private final ScheduleService schedules;

    public VexWorldService(final VexServiceRegistry services) {
        schedules = Objects.requireNonNull(services, "services").require(ScheduleService.class);
    }

    @Override
    public Optional<World> find(final WorldKey key) {
        WorldKey checkedKey = Objects.requireNonNull(key, "key");

        return Optional.ofNullable(Bukkit.getWorld(new NamespacedKey(checkedKey.namespace(), checkedKey.value())));
    }

    @Override
    public WorldKey getKey(final World world) {
        NamespacedKey key = Objects.requireNonNull(world, "world").getKey();

        return new WorldKey(key.getNamespace(), key.getKey());
    }

    @Override
    public Optional<Location> createLocation(final ServerPosition position) {
        ServerPosition checkedPosition = Objects.requireNonNull(position, "position");

        return find(checkedPosition.world()).map(world -> new Location(
            world,
            checkedPosition.x(),
            checkedPosition.y(),
            checkedPosition.z(),
            checkedPosition.yaw(),
            checkedPosition.pitch()
        ));
    }

    @Override
    public void discardTemporaryWorld(final World world, final CompletionStage<Void> writerFinished) {
        discardWhenIdle(Objects.requireNonNull(world, "world"),
            Objects.requireNonNull(writerFinished, "writerFinished").toCompletableFuture());
    }

    private void discardWhenIdle(final World world, final CompletableFuture<Void> writerFinished) {
        var server = schedules.getOwner().getServer();
        if (server.getWorld(world.getKey()) != world) {
            return;
        }
        if (writerFinished.isDone() && !server.isTickingWorlds() && world.getPlayers().isEmpty()
            && server.unloadWorld(world, false)) {
            return;
        }
        if (!server.isStopping()) {
            schedules.runGlobalLater(20L, () -> discardWhenIdle(world, writerFinished));
        }
    }
}
