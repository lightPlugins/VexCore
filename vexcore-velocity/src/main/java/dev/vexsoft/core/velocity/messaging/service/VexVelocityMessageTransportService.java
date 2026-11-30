package dev.vexsoft.core.velocity.messaging.service;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.vexsoft.core.api.messaging.DeliveryResult;
import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.common.data.redis.RedisPlayerDataStore;
import dev.vexsoft.core.common.messaging.service.MessageCodecService;
import dev.vexsoft.core.common.messaging.service.MessageEnvelope;
import dev.vexsoft.core.common.messaging.service.MessageTransportService;
import dev.vexsoft.core.common.messaging.service.RedisMessageChannel;
import dev.vexsoft.core.common.player.service.data.PlayerDataStoreService;
import dev.vexsoft.core.velocity.VexCoreVelocityPlugin;
import dev.vexsoft.core.velocity.maintenance.NetworkWipeCommand;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;

/** Routes encoded messages between Velocity and backend servers, buffering pending deliveries. */
@Dependencies({
    MessageCodecService.class,
    PlayerDataStoreService.class
})
public final class VexVelocityMessageTransportService implements MessageTransportService, AutoCloseable {

    private static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.create("vexcore", "messaging");
    private static final int MAX_PENDING_PER_SERVER = 256;

    private final VexCoreVelocityPlugin plugin;
    private final ProxyServer proxyServer;
    private final Logger logger;
    private final MessageCodecService codec;
    private final RedisMessageChannel redis;
    private final NetworkWipeCommand wipe;
    private final CopyOnWriteArrayList<Consumer<MessageEnvelope>> receivers = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<String, ArrayDeque<MessageEnvelope>> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean started = new AtomicBoolean();

    public VexVelocityMessageTransportService(final VexServiceRegistry services) {
        VexServiceRegistry checkedServices = Objects.requireNonNull(services, "services");

        if (!(checkedServices.getOwner() instanceof VexCoreVelocityPlugin corePlugin)) {
            throw new IllegalArgumentException("Velocity message transport must be owned by VexCore");
        }

        this.plugin = corePlugin;
        this.proxyServer = corePlugin.getProxyServer();
        this.logger = corePlugin.getPlatformLogger();
        this.codec = checkedServices.require(MessageCodecService.class);
        var storage = checkedServices.require(PlayerDataStoreService.class);
        var backend = storage.getStore();
        redis = backend instanceof RedisPlayerDataStore live
            ? new RedisMessageChannel(live, codec, true, "", playerId -> proxyServer.getPlayer(playerId).isPresent()) : null;
        if (redis != null) {
            redis.subscribe(message -> receivers.forEach(receiver -> receiver.accept(message)));
        }
        wipe = backend instanceof RedisPlayerDataStore live ? storage.getSharedDatabase()
            .map(database -> new NetworkWipeCommand(plugin, live, redis, database)).orElse(null) : null;
    }

    @Override
    public void start() {
        if (!started.compareAndSet(false, true)) {
            return;
        }

        if (redis != null) {
            redis.start();
            if (wipe != null) {
                wipe.start();
            }
            return;
        }

        proxyServer.getChannelRegistrar().register(CHANNEL);
        proxyServer.getEventManager().register(plugin, this);
    }

    @Override
    public DeliveryResult send(final MessageEnvelope message) {
        if (redis != null) {
            return redis.send(message);
        }
        return route(Objects.requireNonNull(message, "message"));
    }

    @Override
    public AutoCloseable subscribe(final Consumer<MessageEnvelope> receiver) {
        Consumer<MessageEnvelope> checkedReceiver = Objects.requireNonNull(receiver, "receiver");

        receivers.add(checkedReceiver);

        return () -> receivers.remove(checkedReceiver);
    }

    @Subscribe
    public void onPluginMessage(final PluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier())) {
            return;
        }
        // Never let a client-originated message leak through as a trusted proxy message
        event.setResult(PluginMessageEvent.ForwardResult.handled());

        if (!(event.getSource() instanceof ServerConnection backend)) {
            return;
        }

        try {
            MessageEnvelope envelope =
                codec.decode(event.getData()).withSourceServer(backend.getServerInfo().getName());

            route(envelope);
        } catch (IllegalArgumentException exception) {
            logger.warn("[VexCore] Ignoring an invalid network message from a backend", exception);
        }
    }

    @Subscribe
    public void onServerPostConnect(final ServerPostConnectEvent event) {
        event.getPlayer().getCurrentServer().ifPresent(connection -> flush(connection.getServer()));
    }

    @Override
    public void close() {
        if (wipe != null) {
            wipe.close();
        }
        if (redis != null) {
            redis.close();
            receivers.clear();
            return;
        }
        receivers.clear();
        pending.clear();

        if (started.compareAndSet(true, false)) {
            proxyServer.getEventManager().unregisterListener(plugin, this);
            proxyServer.getChannelRegistrar().unregister(CHANNEL);
        }
    }

    private DeliveryResult route(final MessageEnvelope message) {
        if (message.isExpired(System.currentTimeMillis())) {
            return DeliveryResult.FAILED;
        }

        return switch (message.getTarget().getType()) {
            case PROXY -> dispatch(message);
            case SERVER -> proxyServer.getServer(message.getTarget().getValue())
                .map(server -> deliver(server, message))
                .orElse(DeliveryResult.FAILED);
            case PLAYER -> deliverToPlayer(message);
            case ALL_SERVERS -> deliverToAllServers(message);
        };
    }

    private DeliveryResult deliverToPlayer(final MessageEnvelope message) {
        UUID playerId;

        try {
            playerId = UUID.fromString(message.getTarget().getValue());
        } catch (IllegalArgumentException exception) {
            return DeliveryResult.FAILED;
        }

        return proxyServer.getPlayer(playerId)
            .flatMap(Player::getCurrentServer)
            .map(ServerConnection::getServer)
            .map(server -> deliver(server, message))
            .orElse(DeliveryResult.NO_CONNECTION);
    }

    private DeliveryResult deliverToAllServers(final MessageEnvelope message) {
        DeliveryResult result = DeliveryResult.NO_CONNECTION;

        for (RegisteredServer server : proxyServer.getAllServers()) {
            if (server.getServerInfo().getName().equals(message.getSourceServer())) {
                continue;
            }

            DeliveryResult current = deliver(server, message);

            if (current == DeliveryResult.SENT) {
                result = DeliveryResult.SENT;
            } else if (current == DeliveryResult.QUEUED && result != DeliveryResult.SENT) {
                result = DeliveryResult.QUEUED;
            }
        }

        return result;
    }

    private DeliveryResult deliver(final RegisteredServer server, final MessageEnvelope message) {
        byte[] encoded;

        try {
            encoded = codec.encode(message);
        } catch (IllegalArgumentException exception) {
            return DeliveryResult.MESSAGE_TOO_LARGE;
        }

        var sent = new AtomicBoolean();
        pending.compute(server.getServerInfo().getName(), (name, queued) -> {
            if (server.sendPluginMessage(CHANNEL, encoded)) {
                sent.set(true);
                return queued;
            }
            var messages = queued == null ? new ArrayDeque<MessageEnvelope>() : queued;
            if (messages.size() >= MAX_PENDING_PER_SERVER) {
                messages.removeFirst();
            }
            messages.addLast(message);
            return messages;
        });
        return sent.get() ? DeliveryResult.SENT : DeliveryResult.QUEUED;
    }

    private DeliveryResult dispatch(final MessageEnvelope message) {
        for (Consumer<MessageEnvelope> receiver : receivers) {
            try {
                receiver.accept(message);
            } catch (RuntimeException exception) {
                logger.warn("[VexCore] A network message handler failed", exception);
            }
        }

        return DeliveryResult.SENT;
    }

    private void flush(final RegisteredServer server) {
        pending.computeIfPresent(server.getServerInfo().getName(), (name, queued) -> {
            while (!queued.isEmpty()) {
                var message = queued.getFirst();
                if (!message.isExpired(System.currentTimeMillis()) && !server.sendPluginMessage(CHANNEL, codec.encode(message))) {
                    break;
                }
                queued.removeFirst();
            }
            return queued.isEmpty() ? null : queued;
        });
    }
}
