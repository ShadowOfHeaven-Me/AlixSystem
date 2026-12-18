package ua.nanit.limbo.protocol.packets.play.dialog;

import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientCustomClickAction;
import ua.nanit.limbo.connection.ClientConnection;
import ua.nanit.limbo.protocol.packets.retrooper.InRetrooperPacket;
import ua.nanit.limbo.server.LimboServer;

public final class PacketPlayInCustomClickAction extends InRetrooperPacket<WrapperPlayClientCustomClickAction> {

    public PacketPlayInCustomClickAction() {
        super(WrapperPlayClientCustomClickAction.class);
    }

    @Override
    public boolean isSkippable(ClientConnection conn) {
        return !conn.getVerifyState().isLoginState();
    }

    @Override
    public void handle(ClientConnection conn, LimboServer server) {
        conn.getVerifyState().handle(this);
    }
}
