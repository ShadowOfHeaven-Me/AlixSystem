package ua.nanit.limbo.protocol.packets;

import alix.common.utils.netty.BufUtils;
import alix.common.utils.netty.FastNettyUtils;
import alix.common.utils.netty.WrapperUtils;
import alix.common.utils.other.throwable.AlixError;
import com.github.retrooper.packetevents.protocol.player.User;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelPromise;
import lombok.SneakyThrows;
import net.kyori.adventure.text.Component;
import ua.nanit.limbo.NanoLimbo;
import ua.nanit.limbo.connection.UnsafeCloseFuture;
import ua.nanit.limbo.connection.pipeline.PacketDecoder;
import ua.nanit.limbo.connection.pipeline.PacketDuplexHandler;
import ua.nanit.limbo.connection.pipeline.compression.CompressionHandler;
import ua.nanit.limbo.connection.pipeline.compression.CompressionSupplier;
import ua.nanit.limbo.connection.pipeline.encryption.CipherHandler;
import ua.nanit.limbo.protocol.Packet;
import ua.nanit.limbo.protocol.PacketOut;
import ua.nanit.limbo.protocol.packets.login.disconnect.PacketLoginDisconnect;
import ua.nanit.limbo.protocol.registry.State;
import ua.nanit.limbo.protocol.registry.Version;
import ua.nanit.limbo.server.Log;

public final class PacketUtils {

    public static void debugBytes(ByteBuf buf) {
        StringBuilder sb = new StringBuilder(buf.readableBytes() * 3).append("[");

        int idx = buf.readerIndex();

        buf.forEachByte(0, buf.writerIndex(), b -> {
            sb.append(b).append(", ");
            return true;
        });
        if (idx != buf.readerIndex())
            throw new AlixError();

        sb.deleteCharAt(sb.length() - 1).append("]");
        Log.error("BYTES OF " + buf + ", =" + sb);
    }

    @SneakyThrows
    public static void validateOut(Class<? extends Packet> clazz, State encoderState, ByteBuf out, CipherHandler cipher, CompressionHandler compress, State.PacketRegistry mappings, Version version) {
        if (out.readerIndex() != 0)
            throw new AlixError();

        if (NanoLimbo.debugBytes)
            debugBytes(out);

        //ByteBuf copy = out.copy();
        decode(clazz, encoderState, out.copy(), cipher, compress, mappings, version);
        //out.readerIndex(0);
    }

    public static void decode(Class<? extends Packet> clazz, State encoderState, ByteBuf buf, CipherHandler cipher, CompressionHandler compress, State.PacketRegistry mappings, Version version) throws Exception {
        //We cannot decrypt our own packets
        //ByteBuf decrypted = CipherHandler.decrypt(buf, cipher);
        ByteBuf decrypted = buf;
        if (cipher != null) throw new AlixError("CANNOT DECRYPT SELF");
        //PacketUtils.debugBytes(decrypted);

        int packetLen = FastNettyUtils.readVarInt(decrypted);
        //Self-validation decodes our own outbound packet, so inbound client allocation limits do not apply
        ByteBuf decompressed = CompressionHandler.decompress(decrypted, compress, false);

        Packet packet = PacketDecoder.decode(decompressed, mappings, version, null);
        if (packet == null) {
            Log.error("No packet mapped: " + clazz.getSimpleName() + " packet state=" + State.getState0(clazz) + " encoder state=" + encoderState);
            decompressed.release();
            return;
        }

        //the outgoing packet does not have a decode method impl
        if (decompressed.writerIndex() > 0 && decompressed.readerIndex() == 0) {
            var wrapperClazz = State.getWrapperClasses(packet).get(version);
            //ignore if none?
            if (wrapperClazz != null) {
                var wrapper = WrapperUtils.alloc(decompressed, version.getRetrooperVersion(), wrapperClazz);
                wrapper.read();
            }
        }
        decompressed.release();
    }

    public static void write(Channel channel, Version version, PacketOut packet, CipherHandler cipher) {
        PacketDuplexHandler.write0(channel, packet, cipher, version, channel.voidPromise());
    }

    public static void writeAndFlush(Channel channel, Version version, PacketOut packet, CipherHandler cipher) {
        write(channel, version, packet, cipher);
        channel.flush();
    }

    public static void closeWith(User user, PacketOut packet, CipherHandler cipher) {
        closeWith((Channel) user.getChannel(), Version.of(user.getClientVersion().getProtocolVersion()), packet, cipher);
    }

    public static void closeWith(Channel channel, Version version, PacketOut packet, CipherHandler cipher) {
        PacketDuplexHandler.write0(channel, packet, cipher, version, channel.newPromise()).addListener(UnsafeCloseFuture.INSTANCE);
        channel.unsafe().flush();//not gonna worry about FCH
    }

    public static void unsafeWrite(Channel channel, ByteBuf buf) {
        unsafeWrite(channel, buf, channel.voidPromise());
    }

    public static void unsafeWrite(Channel channel, ByteBuf buf, ChannelPromise promise) {
        //duplicate const buffers to avoid issues during partial reads
        var toSend = buf.isReadOnly() ? buf.duplicate() : buf;
        channel.unsafe().write(toSend, promise);
    }

    public static ByteBuf constLoginDisconnect(Component reason) {
        return constClientbound(new PacketLoginDisconnect().setReason(reason));
    }

    public static ByteBuf constClientbound(PacketOut packet) {
        return BufUtils.constBuffer(encode(packet, true, Version.getMax(), null, false));
    }

    public static ByteBuf encode(Packet packet, boolean clientbound, Version version, CompressionHandler compression, boolean pooled) {
        return encode0(packet, clientbound, version, CompressionSupplier.supply(compression), pooled);
    }

    public static ByteBuf encode(Packet packet, boolean clientbound, Version version, boolean pooled) {
        return encode0(packet, clientbound, version, CompressionSupplier.GLOBAL, pooled);
    }

    private static ByteBuf encode0(Packet packet, boolean clientbound, Version version, CompressionSupplier compressSupplier, boolean pooled) {
        //boolean clientbound = side == PacketSide.CLIENT;
        State state = State.getState(packet);
        State.ProtocolMappings<? extends Packet> mappings = clientbound ? state.clientBound : state.serverBound;

        State.PacketRegistry registry = mappings.getRegistry(version);
        if (registry == null || !registry.hasPacket(packet.getClass()))
            throw new AlixError("Could not encode packet! Packet: " + packet.getClass().getSimpleName() + " clientbound: " + clientbound + " version: " + version + "!");

        //State.getState()

        CompressionHandler handler = compressSupplier.getHandlerFor(packet, version, state);
        return PacketDuplexHandler.encodeToRaw0(packet, registry, version, handler, pooled);
    }
}