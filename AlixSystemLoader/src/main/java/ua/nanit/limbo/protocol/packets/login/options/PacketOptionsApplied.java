package ua.nanit.limbo.protocol.packets.login.options;

import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientOptionsApplied;
import ua.nanit.limbo.connection.ClientConnection;
import ua.nanit.limbo.protocol.packets.retrooper.InRetrooperPacket;
import ua.nanit.limbo.server.LimboServer;

public final class PacketOptionsApplied extends InRetrooperPacket<WrapperLoginClientOptionsApplied> {

    public static final PacketOptionsApplied INSTANCE = new PacketOptionsApplied();

    public PacketOptionsApplied() {
        super(WrapperLoginClientOptionsApplied.class);
    }

    @Override
    public void handle(ClientConnection conn, LimboServer server) {
        server.getPacketHandler().handle(conn, this);
    }
}