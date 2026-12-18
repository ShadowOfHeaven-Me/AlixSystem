package ua.nanit.limbo.connection.pipeline;

import alix.common.antibot.algorithms.any.RegisteredConnectionAlgoImpl;
import alix.common.antibot.firewall.FireWallManager;
import alix.common.connection.filters.GeoIPTracker;
import alix.common.utils.AlixCommonUtils;
import alix.common.utils.netty.safety.NettySafety;
import alix.common.utils.netty.safety.NettySafetyException;
import alix.common.utils.other.annotation.AlixIntrinsified;
import alix.common.utils.other.throwable.AlixError;
import alix.common.utils.other.throwable.AlixException;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerApplyOptions;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import lombok.Setter;
import lombok.SneakyThrows;
import ua.nanit.limbo.NanoLimbo;
import ua.nanit.limbo.connection.ClientConnection;
import ua.nanit.limbo.connection.UnsafeCloseFuture;
import ua.nanit.limbo.connection.pipeline.compression.CompressionHandler;
import ua.nanit.limbo.connection.pipeline.compression.GlobalCompressionHandler;
import ua.nanit.limbo.connection.pipeline.encryption.CipherHandler;
import ua.nanit.limbo.connection.pipeline.flush.FlushBatcher;
import ua.nanit.limbo.protocol.ByteMessage;
import ua.nanit.limbo.protocol.Packet;
import ua.nanit.limbo.protocol.PacketOut;
import ua.nanit.limbo.protocol.packets.PacketUtils;
import ua.nanit.limbo.protocol.packets.factory.PacketCache;
import ua.nanit.limbo.protocol.registry.State;
import ua.nanit.limbo.protocol.registry.Version;
import ua.nanit.limbo.protocol.snapshot.PacketSnapshot;
import ua.nanit.limbo.protocol.snapshot.PacketSnapshots;
import ua.nanit.limbo.server.LimboServer;
import ua.nanit.limbo.server.Log;

import java.io.IOException;

import static ua.nanit.limbo.connection.pipeline.compression.CompressionHandler.COMPRESSION_ENABLED;
import static ua.nanit.limbo.protocol.snapshot.PacketSnapshot.floodgateNoCompression;

public final class PacketDuplexHandler extends ChannelDuplexHandler {

    //private final FastCodecList codecList;
    private final Channel channel;
    private final LimboServer server;
    private final ClientConnection connection;
    private final FlushBatcher flushBatcher;
    private final ChannelPromise voidPromise;
    private final boolean passActiveEvents;
    public final boolean isGeyser;
    public final boolean passPayloads;
    public boolean disableCompression;
    public boolean disablePacketWriting;

    public byte options;
    public boolean encrypt;

    @Setter
    private CipherHandler cipher;
    private CompressionHandler compression;
    private State.PacketRegistry encoderMappings, decoderMappings;

    public PacketDuplexHandler(Channel channel, LimboServer server, ClientConnection connection, boolean passActiveEvents) {
        this.channel = channel;
        this.server = server;
        this.connection = connection;
        this.flushBatcher = FlushBatcher.implFor(channel);
        this.voidPromise = channel.voidPromise();
        this.passActiveEvents = passActiveEvents;
        var geyserUtil = this.server.getIntegration().geyserUtil();
        this.isGeyser = geyserUtil.isBedrock(channel);
        this.passPayloads = this.isGeyser && geyserUtil.isFloodgatePresent() && NanoLimbo.INTEGRATION.supportsCustomPayloadEvents();
        this.disableCompression = this._disableCompression0();
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        ByteBuf buf = this.tryDecompress((ByteBuf) msg);
        if (buf == null)
            throw NettySafety.INVALID_BUF.correctStack();

        //Log.error("VALID BUF - " + buf);

        //PacketDecoder
        Packet packet = PacketDecoder.decode(buf, this.decoderMappings, this.version(), this.connection);
        buf.release();
        if (packet == null) return;

        this.lastIn = packet.getClass();
        if (NanoLimbo.debugPackets)
            Log.error("LIMBO IN: " + packet);

        /*if (this.passPayloads && packet.getClass() == PacketPlayInPluginMessage.class) {
            PacketPlayInPluginMessage pluginMessage = (PacketPlayInPluginMessage) packet;

            this.server.getIntegration().fireCustomPayloadEvent(this.connection, pluginMessage.wrapper().getChannelName(), pluginMessage.wrapper().getData());

            //ByteBuf pluginMessageBuf = BufUtils.pooledBuffer();
            //var wrapper = new WrapperConfigClientPluginMessage(pluginMessage.wrapper().getChannelName(), pluginMessage.wrapper().getData());
            //WrapperUtils.writeWithID(wrapper, pluginMessageBuf, this.version().getRetrooperVersion());

            //this.channel.pipeline().context(PacketEvents.DECODER_NAME).fireChannelRead(pluginMessageBuf);
            //getBefore(channel, this.channel.pipeline().context(PacketEvents.DECODER_NAME)).fireChannelRead(pluginMessageBuf);

            //Log.error("receivePacketSilently: " + pluginMessage.wrapper().getChannelName() + " NAMES: " + channel.pipeline().names());
        }*/

        this.flushBatcher.readBegin();
        try {
            packet.handle(this.connection, this.server);
        } catch (Exception e) {
            this.connection.closeInvalidPacket();
            if (NanoLimbo.suppress(e)) return;

            Log.error("Error during packet handle", e);
        } finally {
            this.flushBatcher.readComplete();
            PacketCache.recycle(packet);
        }
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (NanoLimbo.debugPackets)
            Log.error("SERVER SENT " + msg, new AlixError());

        super.write(ctx, msg, promise);
    }


    /*    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        //Log.error("[BLOCKED] SERVER TRIED SENDING: " + msg);
        //ReferenceCountUtil.release(msg);

        Log.error("SERVER SENT: " + msg);
        super.write(ctx, msg, promise);
        *//*
        //Log.error("[BLOCKED] SERVER TRIED SENDING: " + msg);
        Packet packet = (Packet) msg;
        Log.error("OUT: " + packet.getClass().getSimpleName());

        //PacketEncoder
        ByteMessage byteMessage = PacketEncoder.encode(packet, this.encoderMappings, this.version());
        if (byteMessage == null) return;

        //VarIntLengthEncoder
        ByteBuf buf = VarIntLengthEncoder.encode(byteMessage);
        if (buf == null) {
            byteMessage.release();
            return;
        }

        this.channel.unsafe().outboundBuffer().addMessage(buf, buf.readableBytes(), promise);*//*
    }*/

    /* @Override
    public void handlerAdded(ChannelHandlerContext ctx) throws Exception {
        super.handlerAdded(ctx);
        Log.error("HANDLER ADDED: " + ctx.pipeline().names());
    }*/

    private Class<?> lastIn, lastOut;

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        //cause instanceof SocketException ||
        try {
            if (cause instanceof IOException) return;

            if (cause instanceof NettySafetyException || cause instanceof IndexOutOfBoundsException) {
                this.connection.closeInvalidPacket();
                if (NanoLimbo.broadcastInvalidPacketFireWallStackTraces) {
                    cause.printStackTrace();
                }
                var addr = AlixCommonUtils.getAddress(ctx.channel());
                //forever for unknown ips, 30m for known
                long timeout = !GeoIPTracker.isMapped(addr) ? FireWallManager.NO_TIMEOUT : 30 * 60;
                FireWallManager.addCauseException(addr, cause, timeout);
                return;
            }

            Class<?> lastOut = this.lastOut;

            this.connection.closeInvalidPacket();
            //if (NanoLimbo.suppress(cause)) return;

            Log.error("Error in pipeline, encoder state=" + this.connection.getEncoderState() + " decoder state=" + this.connection.getDecoderState()
                    + " lastIn=" + this.lastIn + " lastOut=" + lastOut + " isGeyser=" + this.isGeyser + " disableCompression=" + this.disableCompression
                    + " cipher=" + (this.cipher != null), cause);
            UnsafeCloseFuture.unsafeClose(ctx.channel());
        } catch (Exception e) {
            AlixCommonUtils.logException(e);
            this.channel.close();
        }
        //this.connection.sendPacketAndClose(new PacketConfigDisconnect("§cInternal limbo error"));
    }

    //Compression - start

/*    public boolean tryEnableCompression() {
        return this.tryEnableCompression(true);
    }*/

    public boolean tryEnableCompression(boolean sendPacket, boolean forceful) {
        //compression didn't exist before 1.8
        boolean canEnable = COMPRESSION_ENABLED && !this.disableCompression && this.version().moreOrEqual(Version.V1_8);
        if (canEnable || forceful) {
            if (!canEnable) {
                Log.warning("Forcefully enabling compression, even tho player " + this.connection.getUsername()
                        + " should not have it enabled! DEBUG: " +
                        "\nCOMPRESSION_ENABLED=" + COMPRESSION_ENABLED +
                        "\nCOMPRESS THRESHOLD=" + NanoLimbo.INTEGRATION.getCompressionThreshold() +
                        "\nthis._disableCompression0()=" + this._disableCompression0() +
                        "\nthis.disableCompression=" + this.disableCompression +
                        "\nFloodgateNoCompression=" + floodgateNoCompression +
                        "\nisGeyser=" + isGeyser +
                        "\ngeyser player=" + NanoLimbo.INTEGRATION.geyserUtil().getBedrockPlayer(this.channel) +
                        "\nVERSION=" + this.version());
            }

            //WE MUST ENABLE
            this.disableCompression = false;
            this.enableCompression(sendPacket, forceful);
            return true;
        }
        return false;
    }

    private void enableCompression(boolean sendPacket, boolean forceful) {
        this.options |= WrapperLoginServerApplyOptions.FLAG_COMPRESSION;

        //both of these need to be invoked on the eventLoop
        if (sendPacket)
            this.writeAndFlush(PacketSnapshots.SET_COMPRESSION);

        //26.4 enables it in login success
        if (this.version().less(Version.V26_4) || forceful)
            this.enableCompression0();
    }

    public void enableCompression0() {
        this.compression = CompressionHandler.getHandler(this.channel);
    }

    private ByteBuf tryDecompress(ByteBuf buf) throws Exception {
        //Log.error("COMPRESSION ENABLED READ: " + (this.compression != null));
        return CompressionHandler.decompress(buf, this.compression);
    }

    public void enableCipher0() {
        this.encrypt = true;
    }

    private ByteBuf tryEncrypt(ByteBuf buf) {
        if (!this.encrypt)
            return buf;

        try {
            return CipherHandler.encrypt(buf, this.cipher);
        } catch (Exception e) {
            throw new AlixException(e);
        }
    }
    /*private ByteBuf tryCompress(ByteBuf buf) throws Exception {
        //Log.error("COMPRESSION ENABLED WRITE: " + (this.compression != null));
        return this.compression != null ? this.compression.compress(buf) : buf;
    }*/

    //Compression - end

    public boolean inEventLoop() {
        return this.channel.eventLoop().inEventLoop();
    }

    private void assertEventLoop() {
        if (!this.inEventLoop()) throw new AlixException("Not in eventLoop");
    }

    public void flush() {
        this.flushBatcher.flush();
    }

    public void writeAndFlush(PacketOut packet) {
        this.writeAndFlush(packet, this.voidPromise);
    }

    public ChannelPromise writeAndFlush(PacketOut packet, ChannelPromise promise) {
        this.write(packet, promise);
        this.flush();
        return promise;
    }

    /*private static final KeepAlivePacket sex = KeepAlivePacket.sex(67);
    private long delay;

    private void delayed(Runnable r) {
        this.channel.eventLoop().schedule(() -> {
            if (!this.channel.isOpen()) {
                return;
            }
            r.run();
            this.write0(sex.getPacket(this.connection), this.channel.voidPromise());
            FlushBatcher.flush0(this.channel);
        }, this.delay, TimeUnit.SECONDS);
        this.delay += 2;
    }*/

    public void write(PacketOut packet) {
        this.write(packet, this.voidPromise);
    }

    //actually does the encoding
    @SneakyThrows
    public static ByteBuf encodeToRaw0(Packet packet, State.PacketRegistry encoderMappings, Version version, CompressionHandler handler, boolean pooled) {
        //Prefix with packet Id and write contents
        ByteMessage byteMessage = PacketEncoder.encode(packet, encoderMappings, version, pooled);
        if (byteMessage == null) throw new AlixException("encodeToRaw() error");

        ByteBuf maybeCompressed = handler != null ? handler.compress(byteMessage.getBuf()) : byteMessage.getBuf();

        return VarIntLengthEncoder.encode(maybeCompressed, pooled);
    }

    private boolean _disableCompression0() {
        return this.isGeyser && floodgateNoCompression;
    }

    @AlixIntrinsified(method = "ChannelOutboundInvoker::write")
    public ChannelPromise write(PacketOut packet, ChannelPromise promise) {
        if (!this.channel.isActive()) return promise;
        if (disablePacketWriting) return promise.setSuccess();

        if (NanoLimbo.debugPackets) {
            StringBuilder sb = new StringBuilder(" ");

            if (this.cipher != null)
                sb.append("[ENCRYPTED] ");
            if (this.compression != null)
                sb.append("[COMPRESSED]");

            Log.error("LIMBO OUT: " + packet + sb);
        }
            /*String str = packet.toString();

            if (str.equals("PacketPlayOutInventoryItems")) {
                Log.error("trace: ");
                new Exception().printStackTrace();
            }*/

        this.assertEventLoop();
        this.write0(packet, promise);
        return promise;
    }

    private void write0(PacketOut packet, ChannelPromise promise) {
        State state = State.getState(packet);
        State encoderState = this.connection.getEncoderState();
        if (encoderState == State.STATUS && state != State.STATUS) {
            promise.setSuccess();
            return;
        }

        ByteBuf buf;
        Class<? extends Packet> clazz;
        if (packet instanceof PacketSnapshot snapshot) {
            //boolean noCompress = this.disableCompression || (this.compression == null && State.isCompressible(snapshot.state, this.version(), snapshot.packet.getClass()));
            if (this.disableCompression) buf = snapshot.getEncodedNoCompression(this.version(), this.channel);
            else buf = snapshot.getEncoded(this.version(), this.channel);

            clazz = snapshot.packet.getClass();
        } else {
            buf = encodeToRaw0(packet, this.encoderMappings, this.version(), this.compression, true);
            clazz = packet.getClass();
            if (NanoLimbo.debugRawEncodes)
                new Exception("encodeToRaw0").printStackTrace();
        }
        this.lastOut = clazz;

        //sanity check
        if (encoderState != state
                && encoderState != State.HANDSHAKING) //exempt handshaking state
            throw new AlixError("co tu się kurwa odpierdala - " + packet + " encoder=" + encoderState + " packet=" + state);

        //Log.error("OUT BUF: " + Arrays.toString(new ByteMessage(buf).toByteArray()));

        //Log.error("PRE TO ENCRYPT BYTES:");
        //PacketUtils.debugBytes(buf);
        if (NanoLimbo.validateWrites)
            PacketUtils.validateOut(clazz, encoderState, buf, null, this.compression, this.encoderMappings, this.version());

        ByteBuf out = this.tryEncrypt(buf);
        //ChannelOutboundBuffer outboundBuffer = this.channel.unsafe().outboundBuffer();

        /*if (NanoLimbo.debugPackets && false)
            PacketUtils.validateOutCopy(out, this.cipher, this.compression, this.encoderMappings, this.version());*/

        if (NanoLimbo.validateWrites && out.refCnt() == 0)
            Log.warning("cnt=" + out.refCnt());

        if (NanoLimbo.debugPacketSizes)
            Log.warning("OUT=" + clazz.getSimpleName() + " BYTES=" + out.readableBytes());

        PacketUtils.unsafeWrite(this.channel, out, promise);
        //this.channel.unsafe().write(out, promise);
        /*if (outboundBuffer != null) outboundBuffer.addMessage(out, out.readableBytes(), promise);
        else out.release();*/
    }

    @SneakyThrows
    public static ChannelPromise write0(Channel channel, PacketOut packet, CipherHandler cipher, Version version, ChannelPromise promise) {
        if (!channel.eventLoop().inEventLoop()) {
            channel.close();
            throw new AlixError("write0 not in EventLoop");
        }

        if (NanoLimbo.debugCipher && channel.pipeline().context("cipher-encoder") != null) {
            throw new AlixError("debugCipher: " + channel.pipeline().names());
        }

        boolean noCompression = floodgateNoCompression && NanoLimbo.INTEGRATION.geyserUtil().isBedrock(channel);
        Packet unwrapped;
        State state;
        ByteBuf buf;

        if (packet instanceof PacketSnapshot snapshot) {
            unwrapped = snapshot.packet;
            state = snapshot.state;
            //noCompression |= CompressionSupplier.compressDisabled(unwrapped, version, state);
            buf = noCompression ? snapshot.getEncodedNoCompression(version, channel) : snapshot.getEncoded(version, channel);
        } else {
            unwrapped = packet;
            state = State.getState(packet);//unwrapped = packet
            //noCompression |= CompressionSupplier.compressDisabled(unwrapped, version, state);
            var compression = noCompression ? null : PacketSnapshot.compress(channel).getHandlerFor(packet, version, state);

            var encoderMappings = state.clientBound.getRegistry(version);

            buf = encodeToRaw0(packet, encoderMappings, version, compression, true);
            if (NanoLimbo.debugRawEncodes)
                new Exception("encodeToRaw0").printStackTrace();
        }

        if (NanoLimbo.debugPackets) {
            Log.error("write0 - " + unwrapped + " COMPRESS=" + (!noCompression) + " CIPHER=" + (cipher != null));
        }

        if (NanoLimbo.validateWrites) {
            var user = ProtocolManager.USERS.get(channel.pipeline());
            ConnectionState retrooperState = user != null ? user.getClientEncoderState() : null;
            State alixState = State.fromRetrooper(retrooperState);
            PacketUtils.validateOut(unwrapped.getClass(), alixState, buf, null, noCompression ? null : GlobalCompressionHandler.INSTANCE, state.clientBound.getRegistry(version), version);
        }

        //ChannelOutboundBuffer outboundBuffer = channel.unsafe().outboundBuffer();

        ByteBuf out = CipherHandler.encrypt(buf, cipher);

        PacketUtils.unsafeWrite(channel, out, promise);
        //channel.unsafe().write(out, promise);

        /*if (outboundBuffer != null) outboundBuffer.addMessage(out, out.readableBytes(), promise);
        else out.release();*/

        return promise;
    }

    public void updateState(State state) {
        this.encoderMappings = state.clientBound.getRegistry(this.version());
        this.decoderMappings = state.serverBound.getRegistry(this.version());
    }

    public void updateEncoderState(State state) {
        this.encoderMappings = state.clientBound.getRegistry(this.version());
    }

    public ClientConnection getConnection() {
        return this.connection;
    }

    public Version getVersion() {
        return this.version();
    }

    private Version version() {
        return this.connection.getClientVersion();
    }

    public CompressionHandler compressionHandler() {
        return this.compression;
    }

    //make sure to optimize all flushes, even indirect (? - not sure about this)

    /*@Override
    public void flush(ChannelHandlerContext ctx) throws Exception {
        this.flushBatcher.flush();
    }*/

    //prevent the events from being passed onto the other handlers

    private boolean passRegistration() {
        //this.connection.getVerifyState() is null during limbo login on bukkit servers
        /*var state = this.connection.getVerifyState();
        return !ServerEnvironment.isVelocity() && state != null && state.isLoginState();*/
        return this.passActiveEvents;
    }

    @Override
    public void channelRegistered(ChannelHandlerContext ctx) throws Exception {
        //Log.error("channelRegistered");
        if (!NanoLimbo.INTEGRATION.isProxyProtocol()) {
            var addr = AlixCommonUtils.getSocketAddress(this.channel);
            if (RegisteredConnectionAlgoImpl.onConnection(this.channel, addr.getAddress()))
                return;

            /*if (ConnectRequestAlgoImpl.isInvalidPort(this.channel, addr))
                return;*/
        }

        if (this.passRegistration())
            super.channelRegistered(ctx);
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        if (this.passRegistration())
            super.channelActive(ctx);
    }

    //DO NOT BLOCK channelInactive

    /*@Override
    public void channelUnregistered(ChannelHandlerContext ctx) {
    }*/

    /*@Override
    public void channelInactive(ChannelHandlerContext ctx) {
    }*/
}