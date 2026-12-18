package ua.nanit.limbo.protocol.packets.handshake;

import alix.common.utils.config.ConfigProvider;
import alix.common.utils.netty.safety.NettySafety;
import io.netty.util.AttributeKey;
import ua.nanit.limbo.connection.ClientConnection;
import ua.nanit.limbo.protocol.ByteMessage;
import ua.nanit.limbo.protocol.PacketIn;
import ua.nanit.limbo.protocol.packets.factory.NoPacketCache;
import ua.nanit.limbo.protocol.registry.State;
import ua.nanit.limbo.protocol.registry.Version;
import ua.nanit.limbo.server.LimboServer;
import ua.nanit.limbo.server.Log;
import ua.nanit.limbo.util.domain.DomainUtils;

import java.util.Map;

import static com.github.retrooper.packetevents.wrapper.handshaking.client.WrapperHandshakingClientHandshake.ConnectionIntention;

public final class PacketHandshake implements PacketIn, NoPacketCache {

    public static final AttributeKey<String> HANDSHAKE_HOST = AttributeKey.valueOf("alix-joined-with-ip");

    private Version version;
    private String host, extractedHost, transferHost;
    private int port, transferPort;
    private Map<String, String> transferProperties = Map.of();
    private int intention;

    public Version getVersion() {
        return version;
    }

    public String getHost() {
        return host;
    }

    private static final String cfgHostName = ConfigProvider.config.getString("transfer-hostname", "").trim();

    static {
        if (!cfgHostName.isEmpty() && !DomainUtils.isValidDomainOrIp(cfgHostName)) {
            Log.warning("Invalid hostname in 'transfer-hostname': '" + cfgHostName + "'");
        }
        var portStr = ConfigProvider.config.getString("transfer-port", "").trim();
        int port = -1;
        try {
            port = Integer.parseInt(portStr);
            if (port < 1 || port > 65535)
                Log.warning("Invalid (out of bounds) port in 'transfer-port': '" + portStr + "'");
        } catch (Exception ignored) {
            if (!portStr.isEmpty())
                Log.warning("Invalid port in 'transfer-port': '" + portStr + "'");
        }
        cfgPort = port;
    }

    private static final int cfgPort;

    public String getExtractedHost() {
        return this.extractedHost;
    }

    public String getTransferHost() {
        return this.transferHost;
    }

    public int getPort() {
        return cfgPort >= 0 ? cfgPort : this.port;
    }

    public int getTransferPort() {
        return cfgPort >= 0 ? cfgPort : this.transferPort;
    }

    public Map<String, String> getTransferProperties() {
        return this.transferProperties;
    }

    public State getNextState() {
        return State.getHandshakeStateId(intention);
    }

    public boolean isTransfer() {
        return this.getIntention() == ConnectionIntention.TRANSFER;
    }

    public void setLoginIntention() {
        this.setIntention(ConnectionIntention.LOGIN);
    }

    public ConnectionIntention getIntention() {
        return ConnectionIntention.fromId(this.intention);
    }

    public void setIntention(ConnectionIntention intention) {
        this.intention = intention.getId();
    }

    @Override
    public void decode(ByteMessage msg, Version version) {
        //WrapperHandshakingClientHandshake
        this.version = Version.of(msg.readVarInt());
        this.host = msg.readString();

        switch (this.host) {
            case "matscan" -> throw NettySafety.MAT_SCAN.correctStack();
            //we cannot exactly do this for all invalid hosts, some are purposefully modified (for e.g. to include extra info at handshake)
            case "aaa" -> throw NettySafety.INVALID_HOST.correctStack();
        }
        var parsed = DomainUtils.parseHost(this.host);
        this.port = msg.readUnsignedShort();
        this.intention = msg.readVarInt();

        if (!parsed.isValid()) {
            this.extractedHost = DomainUtils.INVALID_HOST;
            this.transferHost = DomainUtils.INVALID_HOST;
            this.transferPort = this.port;
            this.transferProperties = Map.of();
        } else {
            this.extractedHost = !cfgHostName.isEmpty() ? cfgHostName : parsed.actualHost();
            this.transferHost = !cfgHostName.isEmpty() ? cfgHostName : parsed.transferHost();
            this.transferPort = parsed.hasOriginal() ? parsed.originalPort() : this.port;
            this.transferProperties = parsed.properties();
        }
        //validate intention
        //this.getNextState(); handled in PacketHandler
    }

    @Override
    public String toString() {
        return "PacketHandshake{version=" + version + ", host='" + host + "', extracted='" + this.getExtractedHost() + "', port=" + port + ", intention=" + intention + "}";
    }

    @Override
    public void encode(ByteMessage msg, Version version) {
        msg.writeVarInt(this.version.getProtocolNumber());
        msg.writeString(this.host);
        msg.writeShort(this.port);
        msg.writeVarInt(this.intention);
    }

    @Override
    public void handle(ClientConnection conn, LimboServer server) {
        server.getPacketHandler().handle(conn, this);
    }
}
