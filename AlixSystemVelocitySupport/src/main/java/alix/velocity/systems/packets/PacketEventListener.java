package alix.velocity.systems.packets;

import alix.common.AlixCommonMain;
import alix.common.connection.profiler.ConnectionStage;
import alix.common.connection.profiler.LimboJoinProfiler;
import alix.common.data.PersistentUserData;
import alix.common.data.file.UserFileManager;
import alix.common.data.fingerprinting.FingerprintGateway;
import alix.common.data.premium.PremiumData;
import alix.common.data.premium.PremiumDataCache;
import alix.common.data.premium.VerifiedCache;
import alix.common.login.LoginVerdict;
import alix.common.login.premium.*;
import alix.common.messages.Messages;
import alix.common.scheduler.AlixScheduler;
import alix.common.utils.AlixCommonUtils;
import alix.common.utils.config.ConfigParams;
import alix.common.utils.other.throwable.AlixError;
import alix.velocity.Main;
import alix.velocity.server.AlixVelocityLimbo;
import alix.velocity.systems.events.Events;
import alix.velocity.utils.user.UserManager;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.UserConnectEvent;
import com.github.retrooper.packetevents.event.simple.PacketLoginReceiveEvent;
import com.github.retrooper.packetevents.event.simple.PacketPlayReceiveEvent;
import com.github.retrooper.packetevents.event.simple.PacketPlaySendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.configuration.server.WrapperConfigServerPluginMessage;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientEncryptionResponse;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientLoginStart;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientClickWindow;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientResourcePackStatus;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPluginMessage;
import com.velocitypowered.api.event.Continuation;
import io.netty.channel.Channel;
import ua.nanit.limbo.NanoLimbo;
import ua.nanit.limbo.connection.login.LoginInfo;
import ua.nanit.limbo.connection.motd.MotdHandler;
import ua.nanit.limbo.connection.pipeline.encryption.CipherHandler;
import ua.nanit.limbo.protocol.packets.PacketUtils;
import ua.nanit.limbo.protocol.packets.login.disconnect.PacketLoginDisconnect;
import ua.nanit.limbo.protocol.packets.play.payload.PacketPlayOutPluginMessage;
import ua.nanit.limbo.protocol.registry.Version;
import ua.nanit.limbo.protocol.snapshot.PacketSnapshot;
import ua.nanit.limbo.util.domain.DomainUtils;

import javax.crypto.SecretKey;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static alix.common.utils.config.ConfigProvider.config;

public final class PacketEventListener extends PacketListenerAbstract {


    private static final PacketSnapshot
            illegalEncryptionState = disconnect("premium-disconnect-illegal-encryption-state"),
            invalidNonce = disconnect("premium-disconnect-invalid-nonce"),
            cannotDecryptSharedSecret = disconnect("premium-disconnect-cannot-decrypt-secret"),
            invalidSession = disconnect("premium-disconnect-invalid-session"),
            cannotVerifySession = disconnect("premium-disconnect-cannot-verify-session"),
            internalErrorEncryption = disconnect("premium-disconnect-internal-error"),
            couldNotEnableEncryption = disconnect("premium-disconnect-cannot-enable-encryption");

    public static final Map<Channel, ClientPublicKey> publicKeys = new ConcurrentHashMap<>();
    private static final KeyPair keyPair = PremiumVerifier.keyPair;
    private static final boolean debugPackets = NanoLimbo.debugServerPackets;

    private static PacketSnapshot disconnect(String msgId) {
        return PacketLoginDisconnect.snapshot(Messages.get(msgId));
    }

    @Override
    public void onUserConnect(UserConnectEvent event) {
        LimboJoinProfiler.update((Channel) event.getUser().getChannel(), ConnectionStage.SERVER_CONNECT);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (debugPackets) Main.logInfo("IN: " + event.getPacketType());
        /*event.getPostTasks().add(() -> {
            Main.logInfo("IS: " + event.getPacketType() + " CANCELLED " + event.isCancelled());
        });*/
        Channel channel = (Channel) event.getChannel();
        var user = event.getUser();

        if (event.getPacketType() == PacketType.Handshaking.Client.HANDSHAKE) {
            LimboJoinProfiler.update(channel, ConnectionStage.SERVER_HANDSHAKE);
            var handshake = new com.github.retrooper.packetevents.wrapper.handshaking.client.WrapperHandshakingClientHandshake(event);
            channel.attr(ua.nanit.limbo.protocol.packets.handshake.PacketHandshake.HANDSHAKE_HOST).set(DomainUtils.extractHost(handshake.getServerAddress()));
            return;
        }

        if (event.getPacketType() == PacketType.Status.Client.REQUEST) {
            LimboJoinProfiler.update(channel, ConnectionStage.SERVER_STATUS_REQUEST);
            return;
        }

        /*if (event.getPacketType() == PacketType.Status.Client.REQUEST) {
            channel.pipeline().addAfter("pe-decoder-alixsystem", "seks", new ChannelDuplexHandler() {
                @Override
                public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
                    Main.logInfo("CO TO WYJEBAŁO");
                    cause.printStackTrace();
                    //super.exceptionCaught(ctx, cause);
                }
            });

            Main.logInfo("PIP=" + channel.pipeline().names());
            channel.closeFuture().addListener(f -> {
                Main.logInfo("CLOSED");
                new Exception().printStackTrace();
            });
        }*/
        if (event instanceof PacketLoginReceiveEvent loginEvent) {
            if (NanoLimbo.INTEGRATION.geyserUtil().isBedrock(channel))
                return;
            switch (loginEvent.getPacketType()) {
                case LOGIN_START: {
                    LimboJoinProfiler.update(channel, ConnectionStage.SERVER_LOGIN_START);
                    var wrapper = new WrapperLoginClientLoginStart(event);

                    //set these prematurely for identification
                    user.getProfile().setName(wrapper.getUsername());
                    user.getProfile().setUUID(wrapper.getPlayerUUID().orElse(null));

                    var key = ClientPublicKey.createKey(wrapper.getSignatureData().orElse(null));
                    if (key != null) publicKeys.put(channel, key);
                    return;
                }
                case ENCRYPTION_RESPONSE: {
                    LimboJoinProfiler.update(channel, ConnectionStage.SERVER_ENCRYPTION_REQUEST_RECEIVED);

                    var packet = new WrapperLoginClientEncryptionResponse(event);
                    if (this.onEncryptionResponse(packet, user, channel))
                        event.setCancelled(true);
                }
            }
            return;
        }
        if (event instanceof PacketPlayReceiveEvent playEvent) {
            var alixUser = UserManager.getVerified(user.getUUID());
            //Genuinely reachable on a race between an old, reconnected-over channel's closeFuture (see
            //UserManager#add()'s own docs, fixed 2026-09-24) and other transient timing - kept as a
            //defensive no-op rather than an assumption this can never happen.
            if (alixUser == null) return;

            alixUser.getDuplexProcessor().onReceive(playEvent);

            switch (playEvent.getPacketType()) {
                case RESOURCE_PACK_STATUS: {
                    var wrapper = new WrapperPlayClientResourcePackStatus(event);
                    FingerprintGateway.onResourcePackStatus((io.netty.channel.Channel) user.getChannel(), wrapper.getPackId(), wrapper.getResult());
                    return;
                }
                case CLICK_WINDOW: {
                    var gui = alixUser.gui;
                    if (gui == null) return;

                    event.setCancelled(true);
                    var wrapper = new WrapperPlayClientClickWindow(event);
                    gui.onClick(wrapper);
                    //gui.getGUI().spoofItems();
                    return;
                }
                case CLOSE_WINDOW: {
                    //Main.logInfo("§cCLOSE_WINDOW");
                    var gui = alixUser.gui;
                    if (gui != null) {
                        event.setCancelled(true);
                        alixUser.gui = null;
                    }
                    //var wrapper = new WrapperPlayClientCloseWindow(event);
                }
            }
        }
    }

    //true if should cancel packet
    private boolean onEncryptionResponse(WrapperLoginClientEncryptionResponse packet, User user, Channel channel) {
        byte[] sharedSecret = packet.getEncryptedSharedSecret();
        var encryptionInfo = Events.preLoginContinuations.get(channel);

        if (encryptionInfo == null) {
            //we weren't expecting this packet
            if (!NanoLimbo.INTEGRATION.isOnlineMode()) {
                this.disconnectWith(user, illegalEncryptionState);
                return true;
            }
            //just allow premium users to pass normally
            return false;
        }

        var continuation = encryptionInfo.continuation();

        EncryptionData encryptionData = encryptionInfo.encryptionData();
        PersistentUserData data = encryptionInfo.data();

        byte[] expectedToken = encryptionData.token();
        PrivateKey privateKey = keyPair.getPrivate();

        SecretKey loginKey;

        try {
            loginKey = EncryptionUtil.decryptSharedKey(privateKey, sharedSecret);
        } catch (Exception securityEx) {
            //we cannot enable encryption without this one
            this.disconnectWith(user, cannotDecryptSharedSecret);
            return true;
        }
        //enable encryption once we know that the player is expecting the connection to be encrypted

        if (!channel.eventLoop().inEventLoop())
            throw new AlixError("Not in EventLoop");

        try {
            encryptionInfo.minecraftConnection().enableEncryption(loginKey.getEncoded());
        } catch (GeneralSecurityException e) {
            this.disconnectWith(user, couldNotEnableEncryption);
            AlixCommonUtils.logException(e);
        }

        InetSocketAddress address = user.getAddress();
        String packetUsername = encryptionData.packetUsername();
        String serverUsername = encryptionData.serverUsername();

        if (!PremiumVerifier.verifyNonce(packet, encryptionData.publicKey(), expectedToken, user.getClientVersion().toServerVersion())) {
            if (!encryptionData.shouldAuthenticate()) {
                //wtf do we do now
                this.disconnectWith(user, invalidNonce);
                return true;
            }

            this.onInvalidAuth(user, continuation, invalidNonce, serverUsername);
            return true;//did they forget a return here? - https://github.com/kyngs/LibreLogin/blob/master/Plugin/src/main/java/xyz/kyngs/librelogin/paper/PaperListeners.java#L270
        }
        if (!encryptionData.shouldAuthenticate()) {
            LimboJoinProfiler.update(channel, ConnectionStage.SERVER_CONTINUE_NO_AUTH);
            continuation.resume();
            return true;
        }

        //Verify session

        String serverId = EncryptionUtil.getServerIdHashString("", loginKey, keyPair.getPublic());

        AlixScheduler.asyncBlocking(() -> {
            LimboJoinProfiler.update(channel, ConnectionStage.SERVER_PREMIUM_REQUEST_BLOCKING);
            try {
                //make sure to remove the name char prefix (currently disabled)
                if (PremiumVerifier.hasJoined(packetUsername, serverId, address.getAddress())) {

                    PremiumData premiumData = encryptionInfo.premiumData();
                    if (!premiumData.getStatus().isPremium())
                        premiumData = PremiumUtils.getOrRequestAndCacheDataSync(data, packetUsername);

                    if (data == null && !ConfigParams.requireRegisterFromAll)
                        PersistentUserData.createFromPremiumInfo(serverUsername, user.getAddress().getAddress(), premiumData);

                    boolean joinedRegistered = data != null;
                    LoginInfo.set(channel, joinedRegistered, joinedRegistered ? LoginVerdict.LOGIN_PREMIUM : LoginVerdict.REGISTER_PREMIUM);

                    LimboJoinProfiler.update(channel, ConnectionStage.SERVER_ADD_TO_VERIFIED_CACHE);
                    VerifiedCache.verify(serverUsername, user);
                    continuation.resume();
                    //Main.logInfo("CONTINUATION TRUE");
                    //receiveFakeStartPacket(packetUsername, encryptionData.publicKey(), user.getChannel(), encryptionData.uuid());
                } else {
                    this.onInvalidAuth(user, continuation, invalidSession, serverUsername);
                }
            } catch (IOException e) {
                if (e instanceof SocketTimeoutException) {
                    AlixCommonMain.logWarning("Session verification timed out (5 seconds) for " + serverUsername);
                }
                //todo: see if this correct
                this.onInvalidAuth(user, continuation, cannotVerifySession, serverUsername);
            }
        });
        return true;
    }

    private final boolean
            assumeNonPremiumOnFailedAuth = config.getBoolean("assume-non-premium-if-auth-failed");
    //assignPremiumUUID = config.getBoolean("premium-uuid");

    private void onInvalidAuth(User user, Continuation continuation, PacketSnapshot invalidReason, String name) {
        PersistentUserData data = UserFileManager.get(name);
        boolean registered = PersistentUserData.isRegistered(data);

        if (!registered && assumeNonPremiumOnFailedAuth) {
            Main.logInfo("Assuming the premium-nicknamed user " + name + " is non-premium!");

            if (data != null) data.setPremiumData(PremiumData.NON_PREMIUM);
            else PremiumDataCache.add(name, PremiumData.NON_PREMIUM);

            continuation.resume();
            return;
        }
        this.disconnectWith(user, invalidReason);
    }

    private void disconnectWith(User user, PacketSnapshot packet) {
        Channel channel = (Channel) user.getChannel();
        Runnable r = () -> PacketUtils.closeWith(channel, Version.of(user.getClientVersion().getProtocolVersion()), packet, CipherHandler.encryptionFor(channel));

        if (channel.eventLoop().inEventLoop()) r.run();
        else channel.eventLoop().execute(r);
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (debugPackets) Main.logInfo("OUT: " + event.getPacketType());
        Channel channel = (Channel) event.getChannel();
        var user = event.getUser();

        if (event.getPacketType() == PacketType.Status.Server.RESPONSE) {
            MotdHandler.feed(event);
            return;
        }

        if (event.getPacketType() == PacketType.Configuration.Server.PLUGIN_MESSAGE) {
            var connection = AlixVelocityLimbo.LIMBO_CONNECTIONS.get(channel);
            if (connection == null || connection.isInConfigPhase()) return;

            var wrapper = new WrapperConfigServerPluginMessage(event);
            var limboPacket = new PacketPlayOutPluginMessage(new WrapperPlayServerPluginMessage(wrapper.getChannelName(), wrapper.getData()));

            //Main.logInfo("REFACTORED: " + event.getPacketType());
            connection.writeAndFlushPacket(limboPacket);
            event.setCancelled(true);
            return;
        }

        if (event instanceof PacketPlaySendEvent play) {
            /*switch (play.getPacketType()) {
                case SYSTEM_CHAT_MESSAGE -> {
                    var wrapper = new WrapperPlayServerSystemChatMessage(event);
                    Main.logInfo("WRAPPER=" + wrapper.getMessage());
                    event.setCancelled(true);
                    return;
                }
            }*/
            var alixUser = UserManager.getVerified(user.getUUID());
            if (alixUser == null) return;//uhhhhhhh
            alixUser.getDuplexProcessor().onSend(play);
        }
    }
}