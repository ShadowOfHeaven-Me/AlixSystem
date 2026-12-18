package ua.nanit.limbo.protocol.packets.play.dialog;

import com.github.retrooper.packetevents.protocol.dialog.Dialog;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerShowDialog;
import ua.nanit.limbo.protocol.packets.retrooper.OutRetrooperPacket;

public final class PacketPlayOutShowDialog extends OutRetrooperPacket<WrapperPlayServerShowDialog> {

    public PacketPlayOutShowDialog() {
        super(WrapperPlayServerShowDialog.class);
    }

    public PacketPlayOutShowDialog(WrapperPlayServerShowDialog wrapper) {
        super(wrapper);
    }

    public static PacketPlayOutShowDialog of(Dialog dialog) {
        return new PacketPlayOutShowDialog(new WrapperPlayServerShowDialog(dialog));
    }
}
