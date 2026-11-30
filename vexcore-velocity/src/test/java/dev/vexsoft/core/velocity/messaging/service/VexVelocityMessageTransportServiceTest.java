package dev.vexsoft.core.velocity.messaging.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import dev.vexsoft.core.api.messaging.DeliveryResult;
import dev.vexsoft.core.api.messaging.MessageKey;
import dev.vexsoft.core.api.messaging.MessageTarget;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.common.messaging.service.MessageCodecService;
import dev.vexsoft.core.common.messaging.service.MessageEnvelope;
import dev.vexsoft.core.common.player.service.data.PlayerDataStoreService;
import dev.vexsoft.core.velocity.VexCoreVelocityPlugin;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

final class VexVelocityMessageTransportServiceTest {

    @Test
    void firstConnectionDrainsAnOverlappingFailedSendExactlyOnce() throws Exception {
        var info = new ServerInfo("isles", new InetSocketAddress("127.0.0.1", 25565));
        var sending = new CompletableFuture<Void>();
        var connected = new CompletableFuture<Void>();
        var sends = new AtomicInteger();
        var backend = proxy(RegisteredServer.class, (obj, method, args) -> switch (method.getName()) {
            case "getServerInfo" -> info;
            case "sendPluginMessage" -> {
                if (sends.incrementAndGet() == 1) {
                    sending.complete(null);
                    connected.get(5, TimeUnit.SECONDS);
                    yield false;
                }
                yield true;
            }
            default -> throw new AssertionError(method.getName());
        });
        var owner = new VexCoreVelocityPlugin(proxy(ProxyServer.class, (obj, method, args) -> Optional.of(backend)),
            proxy(PluginContainer.class, (obj, method, args) -> null), Path.of("test"),
            proxy(Logger.class, (obj, method, args) -> null));
        var codec = proxy(MessageCodecService.class, (obj, method, args) -> new byte[]{42});
        var store = proxy(PlayerDataStoreService.class, (obj, method, args) -> null);
        var registry = proxy(VexServiceRegistry.class, (obj, method, args) -> method.getName().equals("getOwner")
            ? owner : args[0] == MessageCodecService.class ? codec : store);
        var service = new VexVelocityMessageTransportService(registry);
        var message = new MessageEnvelope(UUID.randomUUID(), MessageKey.of("test", "handover"), MessageTarget.server("isles"),
            "test", "proxy", System.currentTimeMillis(), 60_000, new byte[]{42});
        var outcome = CompletableFuture.supplyAsync(() -> service.send(message));
        sending.get(5, TimeUnit.SECONDS);
        var connection = proxy(ServerConnection.class, (obj, method, args) -> {
            connected.complete(null);
            return backend;
        });
        var player = proxy(Player.class, (obj, method, args) -> Optional.of(connection));
        var event = new ServerPostConnectEvent(player, null);
        service.onServerPostConnect(event);
        service.onServerPostConnect(event);
        assertEquals(DeliveryResult.QUEUED, outcome.get(5, TimeUnit.SECONDS));
        assertEquals(2, sends.get());
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
