package ua.nanit.limbo.protocol.packets.play.dialog;

import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerClearDialog;
import ua.nanit.limbo.protocol.packets.retrooper.OutRetrooperPacket;

public final class PacketPlayOutClearDialog extends OutRetrooperPacket<WrapperPlayServerClearDialog> {

    public PacketPlayOutClearDialog() {
        super(WrapperPlayServerClearDialog.class);
    }

    public PacketPlayOutClearDialog(WrapperPlayServerClearDialog wrapper) {
        super(wrapper);
    }
}
