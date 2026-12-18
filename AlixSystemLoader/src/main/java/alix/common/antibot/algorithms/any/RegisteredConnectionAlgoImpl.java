package alix.common.antibot.algorithms.any;

import alix.common.antibot.algorithms.any.types.ConnectionCountLimiter;
import alix.common.antibot.algorithms.any.types.TimeOutAlgo;
import alix.common.connection.filters.GeoIPTracker;
import alix.common.connection.profiler.ConnectionStage;
import alix.common.connection.profiler.LimboJoinProfiler;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelPromise;
import ua.nanit.limbo.NanoLimbo;
import ua.nanit.limbo.connection.pipeline.PacketDuplexHandler;
import ua.nanit.limbo.protocol.packets.PacketUtils;
import ua.nanit.limbo.protocol.registry.State;
import ua.nanit.limbo.server.Log;

import java.net.InetAddress;

//requires Channel in EventLoop
public final class RegisteredConnectionAlgoImpl {

    /*static final ChannelRegisteredListener ON_CONNECTION = ChannelRegisteredListener.of(ctx -> {
        var channel = ctx.channel();
        var addr = AlixCommonUtils.getAddress(channel);
        onConnection(channel, addr);
        new RuntimeException("ON_CONNECTION").printStackTrace();
    });

    public static void onUnregisteredConnection(Channel channel) {
        channel.pipeline().addFirst("--alix-on-connection", ON_CONNECTION);
    }*/

    /*public static boolean isInvalidPort(Channel channel, InetSocketAddress address) {
        *//*int minPort = 32768, maxPort = 65535;

        var sig = TelemetryProfiler.synSignature(channel);
        OS os = null;

        if (sig != null) {
            os = sig.os;
            if (os.isWindows() || os.isMacOS()) {
                minPort = 49152;
                //maxPort is 65535
            } else if (os.isLinux()) {
                //minPort is 32768
                maxPort = 60999;
            }
        }

        int port = address.getPort();
        if (port < minPort || port > maxPort) {
            //AlixCommonMain.logWarning("Invalid port, ip=" + address.getAddress().getHostAddress() + " port=" + port + " OS= " + (os != null ? os.getReadableName() : null));

            *//**//*if (channel.isRegistered())
                channel.close();
            else
                channel.unsafe().closeForcibly();

            FireWallManager.add(address.getAddress(), AlgorithmId.I1, true);
            return true;*//**//*
        }*//*
        return false;
    }*/

    //true on disconnect
    public static boolean onConnection(Channel channel, InetAddress ip) {
        boolean mapped = GeoIPTracker.isMapped(ip);
        TimeOutAlgo.onConnection(channel, ip, mapped);
        //disabled for now
        return false;//ConnectionCountLimiter.onConnection(channel, ip, mapped);
    }

    public static void onLoginStartOrStatusRequest(Channel channel, InetAddress ip) {
        //new RuntimeException("onLoginStartOrStatusRequest").printStackTrace();
        TimeOutAlgo.onLoginStart(channel);
    }

    public static void close(Channel channel, ByteBuf buf) {
        LimboJoinProfiler.update(channel, ConnectionStage.CLOSE_INVOKED);
        boolean registered = channel.isRegistered();
        var duplex = channel.pipeline().get(PacketDuplexHandler.class);
        if (duplex != null && duplex.getConnection().getEncoderState() == State.STATUS) {
            if (registered)
                channel.close();
            else
                closeForcibly(channel);
            return;
        }

        var promise = channel.newPromise();

        PacketUtils.unsafeWrite(channel, buf, promise);
        channel.unsafe().flush();

        if (registered)
            safeClose(channel, promise);
        else
            unsafeClose(channel, promise);
    }

    static void safeClose(Channel channel, ChannelPromise promise) {
        promise.addListener(f -> {
            if (NanoLimbo.debugAllDisconnects)
                Log.error("safeClose ConnectRequestAlgoImpl");
            channel.close();
        });
    }

    static void unsafeClose(Channel channel, ChannelPromise promise) {
        promise.addListener(f -> {
            if (NanoLimbo.debugAllDisconnects)
                Log.error("unsafeClose ConnectRequestAlgoImpl");
            closeForcibly(channel);
        });
    }

    static void closeForcibly(Channel channel) {
        if (!channel.isOpen()) return;

        channel.unsafe().closeForcibly();
        ConnectionCountLimiter.onForceClose(channel);
    }
}