package dev.vexsoft.core.velocity.teleport.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.vexsoft.core.api.messaging.DeliveryResult;
import dev.vexsoft.core.api.messaging.MessageTarget;
import dev.vexsoft.core.api.network.ArrivalRecovery;
import dev.vexsoft.core.api.network.BackendShutdown;
import dev.vexsoft.core.api.network.ServerId;
import dev.vexsoft.core.api.service.configuration.ConfigurationService;
import dev.vexsoft.core.api.service.messaging.MessagingService;
import dev.vexsoft.core.api.service.network.AdmissionService;
import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.api.teleport.TeleportStatus;
import dev.vexsoft.core.api.teleport.TransferOptions;
import dev.vexsoft.core.api.world.ServerPosition;
import dev.vexsoft.core.common.messaging.teleport.TeleportAbort;
import dev.vexsoft.core.common.messaging.teleport.TeleportCompletion;
import dev.vexsoft.core.common.messaging.teleport.TeleportMessages;
import dev.vexsoft.core.common.messaging.teleport.TeleportPreparation;
import dev.vexsoft.core.common.messaging.teleport.TeleportPreparationResult;
import dev.vexsoft.core.common.messaging.teleport.TeleportTransferRequest;
import dev.vexsoft.core.velocity.VexCoreVelocityPlugin;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import net.kyori.adventure.text.Component;

/** Suspends Velocity event processing, never its threads, while the source drains saves and transactions. */
@Dependencies({
    MessagingService.class,
    AdmissionService.class,
    ConfigurationService.class
})
public final class VexServerTransferService implements ServerTransferService, AutoCloseable {

    private final VexCoreVelocityPlugin plugin;
    private final ProxyServer proxy;
    private final MessagingService messages;
    private final AdmissionService admissions;
    private final String fallbackServer;
    private final String selectorServer;
    private final Set<String> restrictedServers;
    private final Cache<UUID, Fallback> fallbacks = Caffeine.newBuilder().maximumSize(1024)
        .expireAfterWrite(30, TimeUnit.SECONDS).build();
    private final Map<UUID, Pending> players = new ConcurrentHashMap<>();
    private final Map<UUID, Pending> requests = new ConcurrentHashMap<>();
    private final AtomicBoolean started = new AtomicBoolean();
    private CommandMeta lobbyCommand;

    public VexServerTransferService(final VexServiceRegistry services) {
        if (!(services.getOwner() instanceof VexCoreVelocityPlugin owner)) {
            throw new IllegalArgumentException("Server transfers require the Core proxy owner");
        }
        plugin = owner;
        proxy = plugin.getProxyServer();
        messages = services.require(MessagingService.class);
        admissions = services.require(AdmissionService.class);
        var config = services.require(ConfigurationService.class).load("server-transfer.yml");
        fallbackServer = new ServerId(config.getString("shutdown-fallback-server", "lobby")).value();
        selectorServer = new ServerId(config.getString("selector-lobby-server", fallbackServer)).value();
        restrictedServers = Set.copyOf(config.getStringList("selector-protected-servers"));
    }

    @Override
    public synchronized void start() {
        if (started.compareAndSet(false, true)) {
            proxy.getEventManager().register(plugin, this);
            var commands = proxy.getCommandManager();
            var meta = commands.metaBuilder("lobby").plugin(plugin).build();
            commands.register(meta, (SimpleCommand) this::returnToLobby);
            lobbyCommand = meta;
        }
    }

    @Override
    public void transfer(final TeleportTransferRequest request, final String sourceServer) {
        Pending existing = requests.get(request.requestId());
        if (existing != null && existing.player.getUniqueId().equals(request.playerId())
            && existing.source.getServerInfo().getName().equals(sourceServer)
            && existing.target.getServerInfo().getName().equals(request.targetServer().value())
            && Objects.equals(existing.destination, request.destination())
            && existing.options.equals(request.options())) {
            return;
        }
        Player player = proxy.getPlayer(request.playerId()).orElse(null);
        ServerConnection source = player == null ? null : player.getCurrentServer().orElse(null);
        RegisteredServer target = proxy.getServer(request.targetServer().value()).orElse(null);
        if (source == null || target == null || !source.getServerInfo().getName().equals(sourceServer)
            || !sourceServer.equals(request.sourceServer()) || source.getServer().equals(target)) {
            reject(request, sourceServer);
            return;
        }
        Pending pending = new Pending(request.requestId(), player, source, target, request.destination(), request.options());
        if (!connect(pending)) {
            reject(request, sourceServer);
        }
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void onCommand(final CommandExecuteEvent event) {
        if (event.getCommandSource() instanceof Player player && player.getCurrentServer()
            .map(server -> server.getServerInfo().getName().equals(selectorServer)).orElse(false)) {
            // Forward signed commands intact. VexLobby cancels them before any backend command executes.
            event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
        }
    }

    @Subscribe(priority = Short.MIN_VALUE, async = false)
    public EventTask onPreConnect(final ServerPreConnectEvent event) {
        RegisteredServer target = event.getResult().getServer().orElse(null);
        ServerConnection source = event.getPlayer().getCurrentServer().orElse(null);
        Fallback fallback = takeFallback(event.getPlayer());
        if (target != null && restrictedServers.contains(target.getServerInfo().getName())) {
            var previous = event.getPreviousServer();
            if (previous == null && fallback != null && fallback.target().equals(target)) {
                previous = fallback.source();
            }
            var allowedSource = previous != null && (restrictedServers.contains(previous.getServerInfo().getName())
                || previous.getServerInfo().getName().equals(selectorServer)
                && players.containsKey(event.getPlayer().getUniqueId()));
            if (!allowedSource) {
                event.setResult(ServerPreConnectEvent.ServerResult.denied());
                return null;
            }
        }
        if (fallback != null && fallback.target().equals(target)
            && (event.getPreviousServer() == null || fallback.source().equals(event.getPreviousServer()))
            && (source == null || fallback.source().equals(source.getServer()))) {
            // The stopped backend has already drained persistence and cannot answer another preparation request.
            return null;
        }
        if (target == null || event.getPreviousServer() == null) {
            return null;
        }
        if (source == null) {
            // A crashed backend cannot capture native state. A fresh login uses fenced recovery instead.
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
            return null;
        }
        if (source.getServer().equals(target)) {
            return null;
        }
        Pending pending = players.get(event.getPlayer().getUniqueId());
        if (pending == null) {
            if (source.getServerInfo().getName().equals(selectorServer)) {
                event.setResult(ServerPreConnectEvent.ServerResult.denied());
                return null;
            }
            pending = new Pending(UUID.randomUUID(), event.getPlayer(), source, target, null, TransferOptions.ordinary());
            if (!install(pending)) {
                event.setResult(ServerPreConnectEvent.ServerResult.denied());
                return null;
            }
        }
        if (pending.player != event.getPlayer() || pending.source != source || !pending.target.equals(target)
            || !pending.sent.compareAndSet(false, true)) {
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
            return null;
        }
        Pending admitted = pending;
        try {
            DeliveryResult delivery = messages.send(MessageTarget.server(source.getServerInfo().getName()),
                TeleportMessages.PREPARATION, new TeleportPreparation(pending.id, pending.player.getUniqueId(),
                    source.getServerInfo().getName(), target.getServerInfo().getName(), pending.destination, pending.options));
            if (delivery != DeliveryResult.SENT && delivery != DeliveryResult.QUEUED) {
                abort(pending);
            }
        } catch (RuntimeException failure) {
            abort(pending);
        }
        return EventTask.resumeWhenComplete(pending.approval.thenCompose(allowed -> {
            if (!allowed || admitted.options.admission() == null) {
                return CompletableFuture.completedFuture(allowed);
            }
            return admissions.validate(admitted.options.admission(), admitted.destination).exceptionally(failure -> false);
        }).applyToEither(admitted.cancelled, allowed -> allowed).thenAccept(allowed -> {
            if (!allowed || admitted.aborted.get() || !admitted.player.isActive()
                || admitted.player.getCurrentServer().orElse(null) != admitted.source
                || !event.getResult().getServer().map(admitted.target::equals).orElse(false)) {
                event.setResult(ServerPreConnectEvent.ServerResult.denied());
                abort(admitted);
            }
        }));
    }

    @Subscribe(priority = Short.MIN_VALUE, async = false)
    public void onKicked(final KickedFromServerEvent event) {
        if (!started.get()) {
            return;
        }
        var recovery = event.getServerKickReason().flatMap(ArrivalRecovery::target);
        if (recovery.isEmpty() && (event.kickedDuringServerConnect()
            || !event.getServerKickReason().map(BackendShutdown::matches).orElse(false))) {
            return;
        }
        String fallbackName = recovery.map(ServerId::value).orElse(fallbackServer);
        if (event.getServer().getServerInfo().getName().equals(fallbackName)) {
            return;
        }
        var player = event.getPlayer();
        var current = player.getCurrentServer().orElse(null);
        if (current != null && !current.getServer().equals(event.getServer()) && recovery.isEmpty()) {
            return;
        }
        var target = proxy.getServer(fallbackName).orElse(null);
        if (target == null) {
            plugin.getPlatformLogger().warn("[VexCore] Fallback server is not registered: " + fallbackName);
            return;
        }
        Pending pending = players.get(player.getUniqueId());
        if (pending != null && pending.player == player) {
            // Never send ABORT to a drained source: that would try to resume its retired profile during shutdown.
            pending.aborted.set(true);
            remove(pending);
            pending.cancelled.complete(false);
            pending.approval.complete(false);
        }
        var bypassSource = current == null ? event.getServer() : current.getServer();
        fallbacks.put(player.getUniqueId(), new Fallback(player, bypassSource, target));
        event.setResult(KickedFromServerEvent.RedirectPlayer.create(target, Component.empty()));
    }

    @Override
    public void prepared(final TeleportPreparationResult result, final String sourceServer) {
        Pending pending = requests.get(result.requestId());
        if (pending != null && pending.source.getServerInfo().getName().equals(sourceServer)) {
            if (result.successful()) {
                pending.approval.complete(true);
            } else {
                abort(pending);
            }
        }
    }

    @Subscribe(async = false)
    public void onPostConnect(final ServerPostConnectEvent event) {
        takeFallback(event.getPlayer());
        Pending pending = players.get(event.getPlayer().getUniqueId());
        if (pending != null && pending.player == event.getPlayer()) {
            if (event.getPlayer().getCurrentServer().map(connection -> connection.getServer().equals(pending.target))
                .orElse(false)) {
                remove(pending);
            } else {
                abort(pending);
            }
        }
    }

    @Subscribe(async = false)
    public void onDisconnect(final DisconnectEvent event) {
        takeFallback(event.getPlayer());
        Pending pending = players.get(event.getPlayer().getUniqueId());
        if (pending != null && pending.player == event.getPlayer()) {
            abort(pending);
        }
    }

    private Fallback takeFallback(final Player player) {
        var id = player.getUniqueId();
        var fallback = fallbacks.getIfPresent(id);
        return fallback != null && fallback.player() == player && fallbacks.asMap().remove(id, fallback) ? fallback : null;
    }

    @Override
    public synchronized void close() {
        if (started.getAndSet(false)) {
            if (lobbyCommand != null) {
                proxy.getCommandManager().unregister(lobbyCommand);
                lobbyCommand = null;
            }
            fallbacks.invalidateAll();
            players.values().forEach(this::abort);
            proxy.getEventManager().unregisterListener(plugin, this);
        }
    }

    private void returnToLobby(final SimpleCommand.Invocation invocation) {
        if (!(invocation.source() instanceof Player player) || invocation.arguments().length != 0) {
            return;
        }
        var source = player.getCurrentServer().orElse(null);
        if (source == null || source.getServerInfo().getName().equals(selectorServer)) {
            return;
        }
        proxy.getServer(selectorServer).ifPresent(target -> connect(new Pending(UUID.randomUUID(), player, source,
            target, null, new TransferOptions(null, null, true))));
    }

    private boolean connect(final Pending pending) {
        if (!install(pending)) {
            return false;
        }
        try {
            pending.player.createConnectionRequest(pending.target).connect().whenComplete((result, failure) -> {
                if (failure != null || !result.isSuccessful()) {
                    abort(pending);
                }
            });
        } catch (RuntimeException failure) {
            abort(pending);
        }
        return true;
    }

    private synchronized boolean install(final Pending pending) {
        if (!started.get() || players.size() >= 1024 || players.putIfAbsent(pending.player.getUniqueId(), pending) != null) {
            return false;
        }
        requests.put(pending.id, pending);
        CompletableFuture.runAsync(() -> {
            if (requests.get(pending.id) == pending) {
                abort(pending);
            }
        }, CompletableFuture.delayedExecutor(30, TimeUnit.SECONDS));
        return true;
    }

    private void abort(final Pending pending) {
        if (!pending.aborted.compareAndSet(false, true)) {
            return;
        }
        pending.cancelled.complete(false);
        pending.approval.complete(false);
        remove(pending);
        messages.send(MessageTarget.server(pending.source.getServerInfo().getName()), TeleportMessages.ABORT,
            new TeleportAbort(pending.id, pending.player.getUniqueId()));
        if (pending.destination != null || pending.options.admission() != null) {
            messages.send(MessageTarget.server(pending.source.getServerInfo().getName()), TeleportMessages.COMPLETION,
                new TeleportCompletion(pending.id, TeleportStatus.TRANSFER_REJECTED,
                    "The server connection was rejected or timed out"));
        }
    }

    private void remove(final Pending pending) {
        requests.remove(pending.id, pending);
        players.remove(pending.player.getUniqueId(), pending);
    }

    private void reject(final TeleportTransferRequest request, final String source) {
        if (!source.isBlank()) {
            messages.send(MessageTarget.server(source), TeleportMessages.COMPLETION,
                new TeleportCompletion(request.requestId(), TeleportStatus.TRANSFER_REJECTED,
                    "The source connection changed or another transfer is pending"));
        }
    }

    private record Fallback(Player player, RegisteredServer source, RegisteredServer target) {
    }

    @RequiredArgsConstructor
    private static final class Pending {

        private final UUID id;
        private final Player player;
        private final ServerConnection source;
        private final RegisteredServer target;
        private final ServerPosition destination;
        private final TransferOptions options;
        private final CompletableFuture<Boolean> cancelled = new CompletableFuture<>();
        private final CompletableFuture<Boolean> approval = new CompletableFuture<>();
        private final AtomicBoolean sent = new AtomicBoolean();
        private final AtomicBoolean aborted = new AtomicBoolean();

    }
}
