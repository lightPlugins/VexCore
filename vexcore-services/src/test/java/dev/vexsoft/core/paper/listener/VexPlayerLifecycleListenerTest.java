package dev.vexsoft.core.paper.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.destroystokyo.paper.profile.PlayerProfile;
import dev.vexsoft.core.api.player.VexPlayer;
import dev.vexsoft.core.api.service.player.PlayerIdentityService;
import dev.vexsoft.core.api.service.registry.ServiceOwner;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.common.player.service.data.PlayerDataCoordinatorService;
import dev.vexsoft.core.common.player.service.data.PlayerDataStoreService;
import dev.vexsoft.core.paper.service.profile.ProfileSessionService;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** Ensures failed profile initialization is logged even after its player scheduler has retired. */
public final class VexPlayerLifecycleListenerTest {

    @Test
    void profileFailureIsLoggedBeforeSchedulingTheDisconnectedPlayer() throws Exception {
        var playerId = UUID.randomUUID();
        var owner = new VexPlayer(playerId, "Alex");
        var initialized = new CompletableFuture<Void>();
        List<LogRecord> logged = new ArrayList<>();
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(final LogRecord record) {
                logged.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        var plugin = Proxy.newProxyInstance(Plugin.class.getClassLoader(),
            new Class<?>[]{Plugin.class, ServiceOwner.class}, (instance, method, arguments) -> switch (method.getName()) {
                case "getLogger" -> logger;
                case "getServiceOwnerName" -> "test";
                default -> throw new AssertionError(method.getName());
            });
        var scheduler = proxy(EntityScheduler.class, (instance, method, arguments) -> {
            assertEquals(1, logged.size(), "The failure must be visible before trying the retired scheduler");
            return null;
        });
        var platform = proxy(Player.class, (instance, method, arguments) -> switch (method.getName()) {
            case "getUniqueId" -> playerId;
            case "getScheduler" -> scheduler;
            case "getConnection" -> proxy(io.papermc.paper.connection.PlayerGameConnection.class,
                (connection, call, values) -> new InetSocketAddress(InetAddress.getLoopbackAddress(), 25565));
            default -> throw new AssertionError("Retired players must not receive callbacks: " + method.getName());
        });
        var players = proxy(PlayerDataCoordinatorService.class, (instance, method, arguments) -> switch (method.getName()) {
            case "load" -> CompletableFuture.completedFuture(owner);
            case "find" -> Optional.of(owner);
            case "remove" -> null;
            default -> throw new AssertionError(method.getName());
        });
        var dataStore = proxy(PlayerDataStoreService.class, (instance, method, arguments) -> Duration.ofSeconds(15));
        var identities = proxy(PlayerIdentityService.class, (instance, method, arguments) -> CompletableFuture.completedFuture(null));
        var profiles = proxy(ProfileSessionService.class, (instance, method, arguments) -> initialized);
        var services = proxy(VexServiceRegistry.class, (instance, method, arguments) -> {
            if (method.getName().equals("getOwner")) {
                return plugin;
            }
            if (arguments[0] == PlayerDataCoordinatorService.class) {
                return players;
            }
            if (arguments[0] == PlayerDataStoreService.class) {
                return dataStore;
            }
            if (arguments[0] == PlayerIdentityService.class) {
                return identities;
            }
            if (arguments[0] == ProfileSessionService.class) {
                return profiles;
            }
            return proxy((Class<?>) arguments[0], (dependency, call, values) -> {
                throw new AssertionError("A failed login must not publish gameplay signals");
            });
        });
        var listener = new VexPlayerLifecycleListener(services);
        var profile = proxy(PlayerProfile.class, (instance, method, arguments) -> switch (method.getName()) {
            case "getId" -> playerId;
            case "getName" -> "Alex";
            default -> throw new AssertionError(method.getName());
        });
        var address = InetAddress.getLoopbackAddress();
        listener.onPlayerPreLogin(new AsyncPlayerPreLoginEvent("Alex", address, new InetSocketAddress(address, 25565), playerId,
            false, profile, "localhost", null));
        listener.onPlayerJoin(new PlayerJoinEvent(platform, Component.empty()));
        var failure = new IllegalStateException("Arrival world is unavailable");
        initialized.completeExceptionally(failure);

        assertEquals(1, logged.size());
        assertSame(failure, logged.getFirst().getThrown());
        assertEquals("Unable to restore player profiles " + playerId, logged.getFirst().getMessage());
    }

    @Test
    void deniedDuplicateAndStaleQuitCannotEvictAnotherConnection() {
        var fixture = new Reconnect();
        var first = fixture.event(21001);
        var duplicate = fixture.event(21002);
        fixture.listener.onPlayerPreLogin(first);
        fixture.listener.onPlayerPreLogin(duplicate);
        fixture.listener.onPlayerPreLoginComplete(duplicate);
        assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, duplicate.getLoginResult());
        var old = fixture.platform(21001);
        fixture.listener.onPlayerJoin(new PlayerJoinEvent(old, Component.empty()));
        fixture.listener.onPlayerQuit(new org.bukkit.event.player.PlayerQuitEvent(old, Component.empty()));
        var next = fixture.event(21002);
        fixture.listener.onPlayerPreLogin(next);
        fixture.listener.onPlayerQuit(new org.bukkit.event.player.PlayerQuitEvent(old, Component.empty()));
        var current = fixture.platform(21002);
        fixture.listener.onPlayerJoin(new PlayerJoinEvent(current, Component.empty()));
        assertSame(current, fixture.cached.findPlatformPlayer(Player.class).orElseThrow());
        assertEquals(1, fixture.saves);
    }

    @Test
    void lateTimedOutLoadReleasesOnlyAnUnclaimedSession() {
        var fixture = new Reconnect();
        fixture.loading = new CompletableFuture<>();
        fixture.timeout = Duration.ofMillis(5);
        var late = fixture.loading;
        var event = fixture.event(22001);
        fixture.listener.onPlayerPreLogin(event);
        assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, event.getLoginResult());
        late.complete(new VexPlayer(fixture.id, "Alex"));
        assertEquals(1, fixture.saves);

        fixture.loading = new CompletableFuture<>();
        late = fixture.loading;
        fixture.listener.onPlayerPreLogin(fixture.event(22002));
        var owner = new VexPlayer(fixture.id, "Alex");
        fixture.loading = CompletableFuture.completedFuture(owner);
        fixture.timeout = Duration.ofMinutes(1);
        fixture.listener.onPlayerPreLogin(fixture.event(22003));
        var current = fixture.platform(22003);
        fixture.listener.onPlayerJoin(new PlayerJoinEvent(current, Component.empty()));
        late.complete(owner);
        assertSame(current, fixture.cached.findPlatformPlayer(Player.class).orElseThrow());
        assertEquals(1, fixture.saves);
    }

    private static final class Reconnect {
        final UUID id = UUID.randomUUID();
        VexPlayer cached;
        int saves;
        Duration timeout = Duration.ofMinutes(1);
        CompletableFuture<VexPlayer> loading = CompletableFuture.completedFuture(new VexPlayer(id, "Alex"));
        final VexPlayerLifecycleListener listener;

        Reconnect() {
            var logger = Logger.getAnonymousLogger();
            logger.setUseParentHandlers(false);
            var plugin = Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class, ServiceOwner.class},
                (obj, method, args) -> logger);
            listener = new VexPlayerLifecycleListener(proxy(VexServiceRegistry.class, (obj, method, args) -> {
                if (method.getName().equals("getOwner")) {
                    return plugin;
                }
                var type = (Class<?>) args[0];
                return proxy(type, (service, call, parameters) -> switch (call.getName()) {
                    case "find" -> Optional.ofNullable(cached);
                    case "load" -> loading.thenApply(owner -> cached = owner);
                    case "saveAndRemove" -> {
                        saves++;
                        cached = null;
                        yield CompletableFuture.completedFuture(null);
                    }
                    case "record", "retire" -> CompletableFuture.completedFuture(null);
                    case "initialize" -> new CompletableFuture<Void>();
                    case "getLoginTimeout" -> timeout;
                    case "getLoginKickMessage" -> "Please reconnect";
                    case "removePlayer", "disconnected" -> null;
                    default -> throw new AssertionError(call.getName());
                });
            }));
        }

        AsyncPlayerPreLoginEvent event(int port) {
            var address = InetAddress.getLoopbackAddress();
            var profile = proxy(PlayerProfile.class, (obj, method, args) -> method.getName().equals("getId") ? id : "Alex");
            return new AsyncPlayerPreLoginEvent("Alex", address, new InetSocketAddress(address, port), id,
                false, profile, "localhost", null);
        }

        Player platform(int port) {
            return proxy(Player.class, (obj, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "getConnection" -> proxy(io.papermc.paper.connection.PlayerGameConnection.class,
                    (connection, call, values) -> new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
                default -> throw new AssertionError(method.getName());
            });
        }
    }

    private static <T> T proxy(final Class<T> type, final InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
