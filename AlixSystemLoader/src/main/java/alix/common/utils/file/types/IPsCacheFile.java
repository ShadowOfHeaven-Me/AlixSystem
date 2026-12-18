package alix.common.utils.file.types;

import alix.common.connection.vpn.IPInfo;
import alix.common.connection.vpn.serializer.IPInfoBinarySerializer;
import alix.common.utils.file.AlixFileManager;

import java.io.File;
import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class IPsCacheFile extends AlixFileManager {

    private final Map<InetAddress, IPInfo> map = new ConcurrentHashMap<>(1 << 7);

    public IPsCacheFile() {
        super("ips_cache.bin", FileType.INTERNAL);
        this.deleteOld();
    }

    void deleteOld() {
        new File(AlixFileManager.INTERNAL_FOLDER, "ips_cache.txt").delete();
    }

    @Override
    public void load() {
        this.loadBinary(in -> {
            int entryCount = in.readInt();
            for (int i = 0; i < entryCount; i++) {
                // Read IP byte array
                int ipLen = in.readByte() & 0xFF; // 4 bytes for IPv4, 16 for IPv6
                byte[] ipAddressBytes = new byte[ipLen];
                in.readFully(ipAddressBytes);

                InetAddress address = InetAddress.getByAddress(ipAddressBytes);
                IPInfo info = IPInfoBinarySerializer.deserialize(address.getHostAddress(), in);

                this.map.put(address, info);
            }
        });
    }

    public void save() {
        this.writeBinary(out -> {
            out.writeInt(this.map.size());

            for (Map.Entry<InetAddress, IPInfo> entry : this.map.entrySet()) {
                byte[] ipBytes = entry.getKey().getAddress();

                // Write IP length & IP raw bytes
                out.writeByte(ipBytes.length);
                out.write(ipBytes);

                // Write packed IPInfo binary payload
                IPInfoBinarySerializer.serialize(entry.getValue(), out);
            }
            out.flush();
        });
    }

    public Map<InetAddress, IPInfo> getMap() {
        return map;
    }
}