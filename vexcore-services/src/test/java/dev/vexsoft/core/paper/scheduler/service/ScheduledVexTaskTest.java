package dev.vexsoft.core.paper.scheduler.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.vexsoft.core.api.service.registry.ServiceOwner;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.paper.scheduler.VexTask;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class ScheduledVexTaskTest {

    @Test
    void delegatesTaskStateAndCancellation() {
        TestScheduledTask scheduled = new TestScheduledTask(true);
        VexTask task = new ScheduledVexTask(scheduled);

        assertTrue(task.isRepeating());
        assertFalse(task.isCancelled());
        assertFalse(task.isFinished());

        task.cancel();

        assertTrue(task.isCancelled());
    }

    @Test
    void reportsFinishedTasks() {
        TestScheduledTask scheduled = new TestScheduledTask(false);

        scheduled.state = ScheduledTask.ExecutionState.FINISHED;

        assertTrue(new ScheduledVexTask(scheduled).isFinished());
    }

    @Test
    void callbackFinishingBeforeHandleRegistrationIsAlreadyUntracked() {
        var service = service();
        var completed = new TestScheduledTask(false);
        completed.state = ScheduledTask.ExecutionState.RUNNING;
        var entity = entity((proxy, method, args) -> {
            @SuppressWarnings("unchecked")
            var callback = (Consumer<ScheduledTask>) args[1];
            callback.accept(completed);
            return completed;
        });
        service.runFor(entity, () -> {
        });
        service.close();
        assertFalse(completed.isCancelled());
    }

    @Test
    void cancelAllKeepsTimersRegisteredDuringCancellationAvailableForShutdown() {
        var service = service();
        var first = new TestScheduledTask(true);
        var second = new TestScheduledTask(true);
        var firstEntity = entity((proxy, method, args) -> first);
        var secondEntity = entity((proxy, method, args) -> second);
        Runnable tick = () -> {
        };
        first.onCancel = () -> service.runForTimer(secondEntity, 1, 1, tick, null);
        service.runForTimer(firstEntity, 1, 1, tick, null);
        service.cancelAll();
        assertFalse(second.isCancelled());
        service.close();
        assertTrue(second.isCancelled());
    }

    private static VexScheduleService service() {
        var owner = Proxy.newProxyInstance(Plugin.class.getClassLoader(),
            new Class<?>[]{Plugin.class, ServiceOwner.class}, (proxy, method, args) -> {
                throw new AssertionError(method.getName());
            });
        return new VexScheduleService(proxy(VexServiceRegistry.class,
            (proxy, method, args) -> method.getName().equals("getOwner") ? owner : null));
    }

    private static Entity entity(final InvocationHandler scheduler) {
        var platform = proxy(EntityScheduler.class, scheduler);
        return proxy(Entity.class, (proxy, method, args) -> platform);
    }

    private static <T> T proxy(final Class<T> type, final InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    private static final class TestScheduledTask implements ScheduledTask {

        private final boolean repeating;
        private ExecutionState state = ExecutionState.IDLE;
        private Runnable onCancel;

        @Override
        public Plugin getOwningPlugin() {
            throw new UnsupportedOperationException("Owning plugin is not used by this test double");
        }

        @Override
        public boolean isRepeatingTask() {
            return repeating;
        }

        @Override
        public CancelledState cancel() {
            state = ExecutionState.CANCELLED;
            if (onCancel != null) {
                onCancel.run();
            }

            return CancelledState.CANCELLED_BY_CALLER;
        }

        @Override
        public ExecutionState getExecutionState() {
            return state;
        }
    }
}
