package ua.nanit.limbo.protocol.packets.play.transfer;

import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTransfer;
import ua.nanit.limbo.protocol.packets.retrooper.OutRetrooperPacket;

import java.util.Map;

public final class PacketPlayOutTransfer extends OutRetrooperPacket<WrapperPlayServerTransfer> {

    public PacketPlayOutTransfer() {
        super(WrapperPlayServerTransfer.class);
        this.wrapper().setProperties(Map.of());
    }

    public PacketPlayOutTransfer setHost(String host) {
        this.wrapper().setHost(host);
        return this;
    }

    public PacketPlayOutTransfer setPort(int port) {
        this.wrapper().setPort(port);
        return this;
    }

    public PacketPlayOutTransfer setProperties(Map<String, String> properties) {
        this.wrapper().setProperties(properties);
        return this;
    }
}