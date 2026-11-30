package dev.vexsoft.core.paper.scheduler.service;

import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.paper.scheduler.VexTask;
import dev.vexsoft.core.paper.service.platform.PlatformService;
import dev.vexsoft.core.paper.service.scheduler.ScheduleService;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

/** Schedules and tracks owner-bound global, region, entity, and asynchronous tasks. */
@Dependencies({PlatformService.class})
public final class VexScheduleService implements ScheduleService, AutoCloseable {

    private final Server server;
    @Getter
    private final Plugin owner;
    private final ConcurrentHashMap<ScheduledTask, ScheduledVexTask> tasks = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();

    public VexScheduleService(final VexServiceRegistry services) {
        VexServiceRegistry checkedServices = Objects.requireNonNull(services, "services");

        checkedServices.require(PlatformService.class);

        if (!(checkedServices.getOwner() instanceof Plugin plugin)) {
            throw new IllegalArgumentException("ScheduleService owner must be a Bukkit plugin");
        }

        this.server = Bukkit.getServer();
        this.owner = plugin;
    }

    @Override
    public VexTask runGlobal(final Runnable task) {
        ensureOpen();

        var callback = new TaskCallback(task, null);
        return callback.track(server.getGlobalRegionScheduler().run(owner, callback));
    }

    @Override
    public VexTask runGlobalLater(final long delayTicks, final Runnable task) {
        ensureOpen();
        requirePositive(delayTicks, "delayTicks");

        var callback = new TaskCallback(task, null);
        return callback.track(server.getGlobalRegionScheduler().runDelayed(owner, callback, delayTicks));
    }

    @Override
    public VexTask runGlobalTimer(final long initialDelayTicks, final long periodTicks, final Runnable task) {
        ensureOpen();
        requirePositive(initialDelayTicks, "initialDelayTicks");
        requirePositive(periodTicks, "periodTicks");

        var callback = new TaskCallback(task, null);
        return callback.track(server.getGlobalRegionScheduler()
            .runAtFixedRate(
                owner,
                callback,
                initialDelayTicks,
                periodTicks
            ));
    }

    @Override
    public VexTask runAt(final Location location, final Runnable task) {
        ensureOpen();

        var callback = new TaskCallback(task, null);
        return callback.track(server.getRegionScheduler().run(owner, requireLocation(location), callback));
    }

    @Override
    public VexTask runAtLater(final Location location, final long delayTicks, final Runnable task) {
        ensureOpen();
        requirePositive(delayTicks, "delayTicks");

        var callback = new TaskCallback(task, null);
        return callback.track(server.getRegionScheduler()
            .runDelayed(
                owner,
                requireLocation(location),
                callback,
                delayTicks
            ));
    }

    @Override
    public VexTask runAtTimer(
        final Location location,
        final long initialDelayTicks,
        final long periodTicks,
        final Runnable task
    ) {
        ensureOpen();
        requirePositive(initialDelayTicks, "initialDelayTicks");
        requirePositive(periodTicks, "periodTicks");

        var callback = new TaskCallback(task, null);
        return callback.track(server.getRegionScheduler()
            .runAtFixedRate(
                owner,
                requireLocation(location),
                callback,
                initialDelayTicks,
                periodTicks
            ));
    }

    @Override
    public Optional<VexTask> runFor(final Entity entity, final Runnable task) {
        return runFor(entity, task, null);
    }

    @Override
    public Optional<VexTask> runFor(final Entity entity, final Runnable task, final Runnable retired) {
        ensureOpen();
        var callback = new TaskCallback(task, retired);
        ScheduledTask scheduled = Objects.requireNonNull(entity, "entity")
            .getScheduler()
            .run(
                owner,
                callback,
                callback::retire
            );

        return Optional.ofNullable(scheduled).map(callback::track);
    }

    @Override
    public Optional<VexTask> runForLater(
        final Entity entity,
        final long delayTicks,
        final Runnable task,
        final Runnable retired
    ) {
        ensureOpen();
        requirePositive(delayTicks, "delayTicks");
        var callback = new TaskCallback(task, retired);
        ScheduledTask scheduled = Objects.requireNonNull(entity, "entity")
            .getScheduler()
            .runDelayed(
                owner,
                callback,
                callback::retire,
                delayTicks
            );

        return Optional.ofNullable(scheduled).map(callback::track);
    }

    @Override
    public Optional<VexTask> runForTimer(
        final Entity entity,
        final long initialDelayTicks,
        final long periodTicks,
        final Runnable task,
        final Runnable retired
    ) {
        ensureOpen();
        requirePositive(initialDelayTicks, "initialDelayTicks");
        requirePositive(periodTicks, "periodTicks");
        var callback = new TaskCallback(task, retired);
        ScheduledTask scheduled = Objects.requireNonNull(entity, "entity").getScheduler().runAtFixedRate(
            owner,
            callback,
            callback::retire,
            initialDelayTicks,
            periodTicks
        );

        return Optional.ofNullable(scheduled).map(callback::track);
    }

    @Override
    public VexTask runAsync(final Runnable task) {
        ensureOpen();

        var callback = new TaskCallback(task, null);
        return callback.track(server.getAsyncScheduler().runNow(owner, callback));
    }

    @Override
    public VexTask runAsyncLater(final Duration delay, final Runnable task) {
        ensureOpen();
        long delayNanos = requireNonNegative(delay, "delay").toNanos();

        if (delayNanos == 0L) {
            return runAsync(task);
        }

        var callback = new TaskCallback(task, null);
        return callback.track(server.getAsyncScheduler().runDelayed(owner, callback, delayNanos, TimeUnit.NANOSECONDS));
    }

    @Override
    public VexTask runAsyncTimer(final Duration initialDelay, final Duration interval, final Runnable task) {
        ensureOpen();
        long initialDelayNanos = requireNonNegative(initialDelay, "initialDelay").toNanos();
        long intervalNanos = requirePositive(interval, "interval").toNanos();

        var callback = new TaskCallback(task, null);
        return callback.track(server.getAsyncScheduler()
            .runAtFixedRate(
                owner,
                callback,
                initialDelayNanos,
                intervalNanos,
                TimeUnit.NANOSECONDS
            ));
    }

    @Override
    public void cancelAll() {
        for (ScheduledVexTask task : new ArrayList<>(tasks.values())) {
            task.cancel();
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            cancelAll();
        }
    }

    private Location requireLocation(final Location location) {
        Location checked = Objects.requireNonNull(location, "location");

        if (checked.getWorld() == null) {
            throw new IllegalArgumentException("Location must have a world");
        }

        return checked;
    }

    private void ensureOpen() {
        if (closed.get()) {
            throw new IllegalStateException("ScheduleService is already closed");
        }
    }

    private void requirePositive(final long value, final String name) {
        if (value < 1L) {
            throw new IllegalArgumentException(name + " must be at least one tick");
        }
    }

    private Duration requireNonNegative(final Duration value, final String name) {
        Duration checked = Objects.requireNonNull(value, name);

        if (checked.isNegative()) {
            throw new IllegalArgumentException(name + " must not be negative");
        }

        return checked;
    }

    private Duration requirePositive(final Duration value, final String name) {
        Duration checked = requireNonNegative(value, name);

        if (checked.isZero()) {
            throw new IllegalArgumentException(name + " must be greater than zero");
        }

        return checked;
    }

    private final class TaskCallback implements Consumer<ScheduledTask> {

        private final Runnable action;
        private final Runnable retired;
        private volatile ScheduledTask registered;
        private volatile boolean finished;

        private TaskCallback(final Runnable action, final Runnable retired) {
            this.action = Objects.requireNonNull(action, "task");
            this.retired = retired;
        }

        @Override
        public void accept(final ScheduledTask scheduled) {
            try {
                action.run();
            } catch (Throwable failure) {
                scheduled.cancel();
                if (scheduled.isRepeatingTask()) {
                    retire();
                }
                owner.getLogger().log(Level.SEVERE, "Scheduled task failed", failure);
            } finally {
                if (!scheduled.isRepeatingTask()) {
                    finish();
                }
            }
        }

        private void retire() {
            try {
                if (retired != null) {
                    retired.run();
                }
            } catch (Throwable failure) {
                owner.getLogger().log(Level.SEVERE, "Entity retired callback failed", failure);
            } finally {
                finish();
            }
        }

        private void finish() {
            finished = true;
            var handle = registered;
            if (handle != null) {
                tasks.remove(handle);
            }
        }

        private VexTask track(final ScheduledTask scheduled) {
            var handle = new ScheduledVexTask(scheduled, tasks::remove);
            registered = scheduled;
            tasks.put(scheduled, handle);
            if (closed.get()) {
                handle.cancel();
            } else if (finished || handle.isFinished() || handle.isCancelled()) {
                // A callback can return before the platform marks its handle as finished.
                tasks.remove(scheduled);
            }
            return handle;
        }
    }
}
