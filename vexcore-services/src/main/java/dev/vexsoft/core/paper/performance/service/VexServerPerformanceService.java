package dev.vexsoft.core.paper.performance.service;

import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.paper.performance.ServerPerformanceSnapshot;
import dev.vexsoft.core.paper.scheduler.VexTask;
import dev.vexsoft.core.paper.service.performance.ServerPerformanceService;
import dev.vexsoft.core.paper.service.platform.PlatformService;
import dev.vexsoft.core.paper.service.scheduler.ScheduleService;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.Server;

/** Samples server tick performance and exposes the latest calculated snapshot. */
@Dependencies({
    PlatformService.class,
    ScheduleService.class
})
public final class VexServerPerformanceService implements ServerPerformanceService, AutoCloseable {

    private static final int SAMPLE_INTERVAL_TICKS = 5;
    private final Server server;
    private final PlatformService platform;
    private final ScheduleService schedules;
    private final AtomicBoolean started = new AtomicBoolean();
    @Getter(onMethod_ = @Override)
    private volatile ServerPerformanceSnapshot snapshot =
        PerformanceSnapshotCalculator.unavailable(System.currentTimeMillis());
    private VexTask samplingTask;

    public VexServerPerformanceService(final VexServiceRegistry services) {
        VexServiceRegistry checkedServices = Objects.requireNonNull(services, "services");

        this.server = Bukkit.getServer();
        this.platform = checkedServices.require(PlatformService.class);
        this.schedules = checkedServices.require(ScheduleService.class);
    }

    @Override
    public void start() {
        if (!started.compareAndSet(false, true)) {
            return;
        }

        if (platform.isFolia()) {
            snapshot = PerformanceSnapshotCalculator.unavailable(System.currentTimeMillis());

            return;
        }

        sample();
        samplingTask = schedules.runGlobalTimer(SAMPLE_INTERVAL_TICKS, SAMPLE_INTERVAL_TICKS, this::sample);
    }

    @Override
    public void close() {
        if (samplingTask != null) {
            samplingTask.cancel();
            samplingTask = null;
        }

        started.set(false);
    }

    private void sample() {
        snapshot = PerformanceSnapshotCalculator.calculate(server.getTickTimes(), System.currentTimeMillis());
    }
}
