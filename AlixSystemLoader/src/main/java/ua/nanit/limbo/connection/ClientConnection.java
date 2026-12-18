package ua.nanit.limbo.connection;

import alix.common.antibot.algorithms.adaptive.AdaptiveAnomalyDetector;
import alix.common.antibot.algorithms.any.types.TimeOutAlgo;
import alix.common.connection.profiler.ConnectionStage;
import alix.common.connection.profiler.LimboJoinProfiler;
import alix.common.connection.timestamp.ClockSkew;
import alix.common.utils.AlixCommonUtils;
import alix.common.utils.other.annotation.OptimizationCandidate;
import alix.common.utils.other.throwable.AlixException;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerApplyOptions;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelPipeline;
import ua.nanit.limbo.NanoLimbo;
import ua.nanit.limbo.connection.captcha.blocks.BlockPackets;
import ua.nanit.limbo.connection.pipeline.PacketDuplexHandler;
import ua.nanit.limbo.connection.pipeline.VarIntFrameDecoder;
import ua.nanit.limbo.connection.pipeline.compression.CompressionHandler;
import ua.nanit.limbo.connection.pipeline.encryption.CipherHandler;
import ua.nanit.limbo.integration.StateSupplier;
import ua.nanit.limbo.protocol.PacketIn;
import ua.nanit.limbo.protocol.PacketOut;
import ua.nanit.limbo.protocol.packets.PacketUtils;
import ua.nanit.limbo.protocol.packets.handshake.PacketHandshake;
import ua.nanit.limbo.protocol.packets.play.disconnect.PacketPlayOutDisconnect;
import ua.nanit.limbo.protocol.packets.play.keepalive.PacketPlayOutKeepAlive;
import ua.nanit.limbo.protocol.packets.play.transfer.PacketPlayOutTransfer;
import ua.nanit.limbo.protocol.packets.shadow.DisconnectPacket;
import ua.nanit.limbo.protocol.registry.State;
import ua.nanit.limbo.protocol.registry.Version;
import ua.nanit.limbo.protocol.snapshot.PacketSnapshot;
import ua.nanit.limbo.protocol.snapshot.PacketSnapshots;
import ua.nanit.limbo.server.LimboServer;
import ua.nanit.limbo.server.Log;
import ua.nanit.limbo.server.data.TitlePacketSnapshot;

import java.net.InetAddress;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static ua.nanit.limbo.NanoLimbo.useTransfer;
import static ua.nanit.limbo.NanoLimbo.verifyTheDud;

public final class ClientConnection {

    private static final PacketSnapshot REJOIN = PacketSnapshot.of(new PacketPlayOutDisconnect().setReason("§6§lAntiBot\n§7Passed CAPTCHA successfully\n§aYou may now join the server"));
    private final LimboServer server;
    private final Channel channel;
    private final GameProfile gameProfile;

    //Alix - optimize channel handlers
    private final PacketDuplexHandler duplexHandler;
    private final VarIntFrameDecoder frameDecoder;

    //Login/Captcha
    private VerifyState verifyState;
    public boolean sentLogin;

    //Motd cache
    public boolean replyingWithCachedMotd;

    //Transfer
    private PacketHandshake handshakePacket;

    //NanoLimbo
    private State decoderState, encoderState;
    private Version clientVersion;

    public ClientConnection(Channel channel, LimboServer server, boolean passActiveEvents) {
        this.server = server;
        this.channel = channel;
        this.duplexHandler = new PacketDuplexHandler(channel, this.server, this, passActiveEvents);
        this.frameDecoder = new VarIntFrameDecoder(this);
        this.gameProfile = new GameProfile();

        //this.verifyState = DummyVerifyState.INSTANCE;

        updateVersion(Version.getMin());
        updateState(State.HANDSHAKING);

        if (NanoLimbo.debugAllDisconnects) {
            Log.warning("CONNECT AT=" + channel);
            channel.closeFuture().addListener(f -> {
                new Exception("DISCONNECT AT=").printStackTrace();
            });
        }

        channel.closeFuture().addListener(f -> {
            ClockSkew.on_disconnect(channel);
        });
    }

    public void setVerifyState(StateSupplier state) {
        if (this.verifyState != null)
            return;

        this.verifyState = state.apply(this);
    }

    public void verify() {
        if (!this.channel.isOpen())
            return;

        boolean transfer = useTransfer && this.clientVersion.moreOrEqual(Version.V1_20_5);
        String host = this.handshakePacket.getTransferHost(); //this.server.getIntegration().getServerIP();
        int port = this.handshakePacket.getTransferPort(); //this.server.getIntegration().getPort();

        var extraInfo = transfer ? (", re-transferring to " + host + ":" + port) : "";
        Log.info("Player " + this.gameProfile.getUsername() + "[" + this.getAddress().getHostAddress()
                + "] passed the antibot verification" + extraInfo);

        if (!verifyTheDud) {
            Log.warning("VERIFICATION NOT PERFORMED - DISABLED");
            return;
        }

        //UiiaiuiiiaiCat.cat(this);

        this.server.getIntegration().setHasCompletedCaptcha(this.getAddress(), this.gameProfile.getUsername());
        AdaptiveAnomalyDetector.onVerified(this.getAddress());
        //Log.info("Brotha you got verified");

        if (transfer) {
            //this.writeAndFlushPacket(PacketPlayOutSpawnEntity.of(1, UUID.randomUUID(), EntityTypes.ALLAY, new Vector3d(0, 64, 2)));

            //this.writeAndFlushPacket(new PacketPlayOutTransfer().setHost(host).setPort(port));
            //this.flush();

            this.sendPacketAndClose(new PacketPlayOutTransfer()
                    .setHost(host)
                    .setPort(port)
                    .setProperties(this.handshakePacket.getTransferProperties()));
        } else this.sendPacketAndClose(REJOIN);
    }

    /*public void setJoinedInfo(String host, int port) {
        this.joinedWithHost = host;
        this.joinedWithPort = port;
    }*/

    public void uninjectConnection() {
        this.server.getClientChannelInitializer().uninjectHandlersAndConnection(this);
    }

    //removes the limbo handlers, sends the original packets to the server and allows a normal join
    /*public void uninject() {
        this.uninject0(this::resendCollected);
    }*/

    public void uninjectWithRecoded(PacketIn recodedLoginStartOrStatusReq) {
        this.uninject0(() -> this.resendRecoded(recodedLoginStartOrStatusReq));
    }

    public void uninjectWithBuf(ByteBuf buf) {
        this.uninject0(() -> this.resend(buf));
    }

    public void resend(ByteBuf buf) {
        this.channel.pipeline().fireChannelRead(buf);
    }

    private void uninject0(Runnable resendAction) {
        this.server.getClientChannelInitializer().uninject(this, resendAction);
    }

    public PacketHandshake getHandshakePacket() {
        return handshakePacket;
    }

    /*private void resendCollected() {
        this.frameDecoder.resendCollected();
    }*/

    //can be optimized via caching the originally decoded Handshake ByteBuf slice (since we do not modify it whatsoever, not sure if this is plausible)
    @OptimizationCandidate
    private void resendRecoded(PacketIn loginStartOrStatusReq) {
        //release what we originally received - we won't be resending that
        //this.frameDecoder.releaseCollected();

        //re-encode received packets
        CompressionHandler compression = null;//compression is always null at this point in time //this.duplexHandler.compressionHandler();
        ByteBuf handshake = PacketUtils.encode(this.handshakePacket, false, this.clientVersion, compression, true);
        ByteBuf secondaryBuf = PacketUtils.encode(loginStartOrStatusReq, false, this.clientVersion, compression, true);

        //write everything into a single buf
        handshake.writeBytes(secondaryBuf);

        //release the secondary buf
        secondaryBuf.release();

        //pass the re-encoded bufs as a single ByteBuf onto the original server channel handlers
        this.channel.pipeline().fireChannelRead(handshake);
    }

    public void setHandshakePacket(PacketHandshake handshakePacket) {
        this.handshakePacket = handshakePacket;
        if (handshakePacket != null)
            this.channel.attr(PacketHandshake.HANDSHAKE_HOST).set(handshakePacket.getExtractedHost());
    }

    public void ensureFirst() {
        ChannelPipeline pipeline = this.channel.pipeline();
        while (pipeline.first() != this.frameDecoder) pipeline.removeFirst();
    }

    public Channel getChannel() {
        return channel;
    }

    public VarIntFrameDecoder getFrameDecoder() {
        return frameDecoder;
    }

    public PacketDuplexHandler getDuplexHandler() {
        return duplexHandler;
    }

    /*private UUID nameDerivedUUID;

    public UUID getNamedDerivedUUID() {
        if (this.nameDerivedUUID == null)
            this.nameDerivedUUID = UUID.nameUUIDFromBytes(("OfflinePlayer:" + this.getUsername()).getBytes(StandardCharsets.UTF_8));
        return this.nameDerivedUUID;
    }*/

    /*public UUID getUuid() {
        return gameProfile.getUuid();
    }*/

    public InetAddress getAddress() {
        return AlixCommonUtils.getAddress(this.channel);
    }

    public String getUsername() {
        return gameProfile.getUsername();
    }

    public Version getClientVersion() {
        return clientVersion;
    }

    public ServerVersion getRetrooperVersion() {
        return clientVersion.getRetrooperVersion();
    }

    public ClientVersion getRetrooperClientVersion() {
        return this.clientVersion.getClientVersion();
    }

    public GameProfile getGameProfile() {
        return gameProfile;
    }

    public VerifyState getVerifyState() {
        return verifyState;
    }

    /*    @Override
    public void channelInactive(@NotNull ChannelHandlerContext ctx) throws Exception {
        if (state.equals(State.PLAY) || state.equals(State.CONFIGURATION)) {
            server.getConnections().removeConnection(this);
        }
        super.channelInactive(ctx);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        if (channel.isActive()) {
            Log.error("Unhandled exception: ", cause);
        }
    }

    @Override
    public void channelRead(@NotNull ChannelHandlerContext ctx, @NotNull Object msg) {
        handlePacket(msg);
    }*/

/*    public void handlePacket(Object packet) {
        if (packet instanceof Packet) {
            ((Packet) packet).handle(this, server);
        }
    }*/

    public boolean hasConfigPhase() {
        return clientVersion.moreOrEqual(Version.V1_20_2);
    }


    public void fireLoginSuccess() {
        LimboJoinProfiler.update(this.channel, ConnectionStage.FIRED_LOGIN_SUCCESS);

        this.writeLoginSuccess();
        server.getConnections().addConnection(this);

        // Preparing for configuration mode
        if (this.hasConfigPhase()) {
            updateEncoderState(State.CONFIGURATION);
            return;
        }

        spawnPlayer();
    }

    private void writeLoginSuccess() {
        //WrapperLoginClientOptionsApplied
        byte options = this.duplexHandler.options;

        var loginSuccess = PacketSnapshots.PACKET_LOGIN_SUCCESS_MAP.get(options);
        if (loginSuccess == null)
            throw new AlixException("Login success is null! - " + Integer.toBinaryString(options));

        writeAndFlushPacket(loginSuccess);
    }

    public void spawnPlayer() {
        updateState(State.PLAY);

        Runnable sendPlayPackets = () -> {
            writePacket(PacketSnapshots.PACKET_JOIN_GAME);

            if (clientVersion.less(Version.V1_9)) {
                //writePacket(PacketSnapshots.PACKET_PLAYER_POS_AND_LOOK_LEGACY);
                writePacket(PacketSnapshots.PACKET_PLAYER_POS_AND_LOOK_LEGACY);
            } else {
                //first packet is necessary to spawn the player
                writePacket(PacketSnapshots.PACKET_PLAYER_POS_AND_LOOK);
                writePacket(PacketSnapshots.PACKET_PLAYER_POS_AND_LOOK_VALID);
            }

            if (clientVersion.moreOrEqual(Version.V1_19_3))
                writePacket(PacketSnapshots.PACKET_SPAWN_POSITION);

            if (server.getConfig().isUsePlayerList() || clientVersion.equals(Version.V1_16_4))
                writePacket(PacketSnapshots.PACKET_PLAYER_INFO);

            /*if (clientVersion.moreOrEqual(Version.V1_13)) {
                LimboCommand command = (LimboCommand) this.server.getCommandHandler().getCommandToSend().apply(this);
                this.writePacket(command.getPacketSnapshot());

                *//*if (PacketSnapshots.PACKET_PLAY_PLUGIN_MESSAGE != null)
                    writePacket(PacketSnapshots.PACKET_PLAY_PLUGIN_MESSAGE);*//*
            }*/

            if (PacketSnapshots.PACKET_BOSS_BAR != null && clientVersion.moreOrEqual(Version.V1_9))
                writePacket(PacketSnapshots.PACKET_BOSS_BAR);

            if (PacketSnapshots.PACKET_JOIN_MESSAGE != null)
                writePacket(PacketSnapshots.PACKET_JOIN_MESSAGE);

            /*if (PacketSnapshots.LOGIN_TITLE_TITLE != null && clientVersion.moreOrEqual(Version.V1_8))
                writeTitle();*/

            if (PacketSnapshots.PACKET_HEADER_AND_FOOTER != null && clientVersion.moreOrEqual(Version.V1_8))
                writePacket(PacketSnapshots.PACKET_HEADER_AND_FOOTER);

            if (clientVersion.moreOrEqual(Version.V1_20_3))
                writePacket(PacketSnapshots.PACKET_START_WAITING_CHUNKS);

            //if (clientVersion.moreOrEqual(Version.V1_20_2)) <- necessary to spawn

            /*if (clientVersion.moreOrEqual(Version.V1_19_3))//<- necessary to exit "loading terrain..." screen
                writePackets(PacketSnapshots.PACKETS_EMPTY_CHUNKS);
            else
                */

            if (!this.duplexHandler.isGeyser) {
                //Why do 1.8 clients duplicate this singular block onto the neighbouring, not sent chunks?
                if (this.getVerifyState().isCaptchaState())
                    writePacket(BlockPackets.DECOY);//sent before the chunk - should be ignored by the client

                writePackets(PacketSnapshots.PACKETS_EMPTY_CHUNKS);

//                if (this.verifyState.isLoginState())
//                    this.writePackets(PacketSnapshots.PACKETS_EMPTY_CHUNKS);//help get out of "loading terrain..."
//                else
//                    this.writePacket(PacketSnapshots.MIDDLE_CHUNK);//the automatic responses provided by the client at PLAY state can still happen

                //writePacket(PacketSnapshots.MIDDLE_CHUNK);
            }
            //could help prevent being stuck in the "loading terrain..." screen
            //src: "https://minecraft.wiki/w/Java_Edition_protocol/FAQ#%E2%80%A6my_player_isn't_spawning!"
            //Probably changed from 'info' to 'update_info' in 1.19.3: https://mappings.dev/history/5249a7b578.html
            if (clientVersion.moreOrEqual(Version.V1_19_3))
                writePacket(PacketSnapshots.PACKET_INFO_UPDATE);

            //if (clientVersion.moreOrEqual(Version.V1_9))
            //if (clientVersion.moreOrEqual(Version.V1_9)) writePacket(new PacketUnloadChunk());
            //writePacket(new PacketPlayOutBlockUpdate().setPosition(new Vector3i(0, 62, 0)).setType(StateTypes.DIRT));

            /*if (clientVersion.moreOrEqual(Version.V1_19_3) && clientVersion.lessOrEqual(Version.V1_20_2)) {

            }*/

            this.verifyState.sendInitial();

            //sendKeepAlive();
        };

        if (clientVersion.lessOrEqual(Version.V1_7_6)) {
            this.channel.eventLoop().schedule(sendPlayPackets, 100, TimeUnit.MILLISECONDS);
        } else {
            sendPlayPackets.run();
        }
    }

    public void onLoginAcknowledgedReceived() {
        if (this.clientVersion.moreOrEqual(Version.V26_4))
            this.onOptionsApplied();

        updateState(State.CONFIGURATION);

        /*if (PacketSnapshots.PACKET_CONFIG_PLUGIN_MESSAGE != null)
            writePacket(PacketSnapshots.PACKET_CONFIG_PLUGIN_MESSAGE);*/

        if (clientVersion.moreOrEqual(Version.V1_20_5)) {
            writePacket(PacketSnapshots.PACKET_KNOWN_PACKS);

            writePackets(PacketSnapshots.REGISTRY_DATA.get(this.clientVersion));
            writePacket(PacketSnapshots.UPDATE_TAGS.get(this.clientVersion));

            //this.writePackets(PacketSnapshots.PACKETS_REGISTRY_DATA);
            /*if (clientVersion.moreOrEqual(Version.V1_21_9)) {
                writePackets(PacketSnapshots.PACKETS_REGISTRY_DATA_1_21_9);
                writePacket(PacketSnapshots.PACKET_UPDATE_TAGS_1_21_9);
            } else if (clientVersion.moreOrEqual(Version.V1_21_7)) {
                writePackets(PacketSnapshots.PACKETS_REGISTRY_DATA_1_21_7);
                writePacket(PacketSnapshots.PACKET_UPDATE_TAGS_1_21_7);
            } else if (clientVersion.moreOrEqual(Version.V1_21_6)) {
                writePackets(PacketSnapshots.PACKETS_REGISTRY_DATA_1_21_6);
                writePacket(PacketSnapshots.PACKET_UPDATE_TAGS_1_21_6);
            } else if (clientVersion.moreOrEqual(Version.V1_21_5)) {
                writePackets(PacketSnapshots.PACKETS_REGISTRY_DATA_1_21_5);
                writePacket(PacketSnapshots.PACKET_UPDATE_TAGS_1_21_5);
            } else if (clientVersion.moreOrEqual(Version.V1_21_4)) {
                writePackets(PacketSnapshots.PACKETS_REGISTRY_DATA_1_21_4);
                writePacket(PacketSnapshots.PACKET_UPDATE_TAGS_1_21_4);
            } else if (clientVersion.moreOrEqual(Version.V1_21_2)) {
                writePackets(PacketSnapshots.PACKETS_REGISTRY_DATA_1_21_2);
                writePacket(PacketSnapshots.PACKET_UPDATE_TAGS_1_21_2);
            } else if (clientVersion.moreOrEqual(Version.V1_21)) {
                writePackets(PacketSnapshots.PACKETS_REGISTRY_DATA_1_21);
                writePacket(PacketSnapshots.PACKET_UPDATE_TAGS_1_21);
            } else {
                writePackets(PacketSnapshots.PACKETS_REGISTRY_DATA_1_20_5);
                writePacket(PacketSnapshots.PACKET_UPDATE_TAGS_1_20_5);
            }*/

        } else {
            writePacket(PacketSnapshots.PACKET_REGISTRY_DATA);
        }

        if (NanoLimbo.enableFingerprinting) {
            //this.writeAndFlushPacket(FingerprintManager.NOT_LOADED_HIDER);
            //this.writeAndFlushPacket(FingerprintManager.INVALID_URLS[0]);
            return;
        }

        /*if (this.verifyState.isLoginState() && this.clientVersion.moreOrEqual(Version.V1_21_6)) {
            this.writeAndFlushPacket(PacketConfigOutShowDialog.of("hałasssssss"));
            return;
        }*/

        this.finishConfig();
    }

    public boolean finishedConfig;

    public void finishConfig() {
        this.finishedConfig = true;
        writeAndFlushPacket(PacketSnapshots.PACKET_FINISH_CONFIGURATION);
    }

    public <T extends PacketOut> void writePackets(T[] packets) {
        for (T p : packets)
            this.writePacket(p);
    }

    public <T extends PacketOut> void writePackets(Iterable<T> packets) {
        packets.forEach(this::writePacket);
    }

/*    public void disconnectLogin(String reason) {
        if (!isConnected()) return;
        if (state == State.CONFIGURATION) {
            PacketConfigDisconnect disconnect = new PacketConfigDisconnect();
            disconnect.setReason(reason);
            sendPacketAndClose(disconnect);
        }
    }*/

    public void writeTitle(TitlePacketSnapshot title) {
        title.write(this);
    }

    public void sendKeepAlive() {
        if (decoderState.equals(State.PLAY)) {
            PacketPlayOutKeepAlive keepAlive = new PacketPlayOutKeepAlive();
            keepAlive.setId(ThreadLocalRandom.current().nextLong());
            writeAndFlushPacket(keepAlive);
        }
    }

    private void assertEventLoop() {
        if (!this.channel.eventLoop().inEventLoop()) throw new AlixException("Not in eventLoop");
    }

    public void runInEventLoop(Runnable task) {
        if (this.duplexHandler.inEventLoop()) task.run();
        else this.channel.eventLoop().execute(task);
    }

    public void writeAndFlushPacket(PacketOut packet) {
        this.duplexHandler.writeAndFlush(packet);
        /*if (isConnected())
            this.safeExecute(() -> this.duplexHandler.writeAndFlushPacket(packet));*/
    }

    private void closeWith0(PacketOut packet) {
        if (this.encoderState == State.STATUS && State.getState(packet) != State.STATUS) {
            this.close();
            return;
        }
        this.duplexHandler.writeAndFlush(packet, this.channel.newPromise()).addListener(UnsafeCloseFuture.INSTANCE);
    }

    public void sendPacketAndClose(PacketOut packet) {
        if (this.isConnected())
            this.runInEventLoop(() -> this.closeWith0(packet));
    }

    public void flush() {
        this.duplexHandler.flush();
    }

    public void writePacket(PacketOut packet) {
        this.duplexHandler.write(packet);
        /*if (isConnected())
            this.safeExecute(() -> this.duplexHandler.writePacket(packet));*/
    }

    public boolean isConnected() {
        return this.channel.isOpen();
    }

    public void updateState(State state) {
        this.decoderState = state;
        this.encoderState = state;
        this.duplexHandler.updateState(state);
    }

    public State getEncoderState() {
        return encoderState;
    }

    public boolean isInLoginPhase() {
        return this.decoderState == State.LOGIN;
    }

    public boolean isInConfigPhase() {
        return this.decoderState == State.CONFIGURATION;
    }

    public boolean isInPlayPhase() {
        return this.decoderState == State.PLAY;
    }

    public void updateEncoderState(State state) {
        this.encoderState = state;
        this.duplexHandler.updateEncoderState(state);
    }

    public void updateVersion(Version version) {
        this.clientVersion = version;
    }

    private static final DisconnectPacket invalidPacket = DisconnectPacket.error("Invalid packet, Alix");

    public void closeInvalidPacket() {
        var addrSock = AlixCommonUtils.getSocketAddress(this.channel);
        AdaptiveAnomalyDetector.onInvalidPacket(addrSock != null ? addrSock.getAddress() : null);
        TimeOutAlgo.markExpectedClose(this.channel);
        invalidPacket.disconnect(this);
    }

    private static final DisconnectPacket timedOut = DisconnectPacket.error("Timed Out, Alix");

    public void closeTimedOut() {
        timedOut.disconnect(this);
    }

    public State getDecoderState() {
        return this.decoderState;
    }

    public void setCipher(CipherHandler cipher, boolean immediate) {
        if (cipher == null)
            return;

        this.duplexHandler.options |= WrapperLoginServerApplyOptions.FLAG_ENCRYPTION;

        this.duplexHandler.setCipher(cipher);
        this.frameDecoder.setCipher(cipher);

        if (!immediate && this.clientVersion.moreOrEqual(Version.V26_4))
            return;

        this.getDuplexHandler().enableCipher0();
    }

    public void close() {
        //this.channel.close(this.channel.voidPromise());
        UnsafeCloseFuture.unsafeClose(this.channel);
    }

    public void write(ByteBuf buf) {
        PacketUtils.unsafeWrite(this.channel, buf);
    }

    public void onOptionsApplied() {
        var options = this.duplexHandler.options;
        if ((options & WrapperLoginServerApplyOptions.FLAG_COMPRESSION) != 0)
            this.duplexHandler.enableCompression0();

        if ((options & WrapperLoginServerApplyOptions.FLAG_ENCRYPTION) != 0)
            this.duplexHandler.enableCipher0();
    }

    /*public void setAddress(String host) {
        this.address = new InetSocketAddress(host, ((InetSocketAddress) this.address).getPort());
    }*/

/*    boolean checkBungeeGuardHandshake(String handshake) {
        String[] split = handshake.split("\00");

        if (split.length != 4)
            return false;

        String socketAddressHostname = split[1];
        UUID uuid = UuidUtil.fromString(split[2]);
        JsonArray arr;

        try {
            arr = JsonParser.array().from(split[3]);
        } catch (JsonParserException e) {
            return false;
        }

        String token = null;

        for (Object obj : arr) {
            if (obj instanceof JsonObject) {
                JsonObject prop = (JsonObject) obj;
                if (prop.getString("name").equals("bungeeguard-token")) {
                    token = prop.getString("value");
                    break;
                }
            }
        }

        if (!server.getConfig().getInfoForwarding().hasToken(token))
            return false;

        setAddress(socketAddressHostname);
        gameProfile.setUuid(uuid);

        Log.debug("Successfully verified BungeeGuard token");

        return true;
    }*/

    /*int getVelocityLoginMessageId() {
        return velocityLoginMessageId;
    }

    void setVelocityLoginMessageId(int velocityLoginMessageId) {
        this.velocityLoginMessageId = velocityLoginMessageId;
    }

    boolean checkVelocityKeyIntegrity(ByteMessage buf) {
        byte[] signature = new byte[32];
        buf.readBytes(signature);
        byte[] data = new byte[buf.readableBytes()];
        buf.getBytes(buf.readerIndex(), data);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(server.getConfig().getInfoForwarding().getSecretKey(), "HmacSHA256"));
            byte[] mySignature = mac.doFinal(data);
            if (!MessageDigest.isEqual(signature, mySignature))
                return false;
        } catch (InvalidKeyException | java.security.NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
        int version = buf.readVarInt();
        if (version != 1)
            throw new IllegalStateException("Unsupported forwarding version " + version + ", wanted " + '\001');
        return true;
    }*/
}