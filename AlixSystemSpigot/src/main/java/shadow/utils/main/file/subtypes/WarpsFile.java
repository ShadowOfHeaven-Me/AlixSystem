package shadow.utils.main.file.subtypes;

import shadow.Main;
import shadow.utils.main.file.FileManager;
import shadow.utils.main.file.managers.WarpFileManager;
import alix.common.data.loc.impl.bukkit.BukkitNamedLocation;

import java.io.IOException;
import java.util.Map;

public class WarpsFile extends FileManager {

    public WarpsFile() {
        super("warps.yml", FileType.INTERNAL);
    }

    @Override
    public void loadLine(String line) {
        WarpFileManager.add(BukkitNamedLocation.fromString(line));
    }

    @Override
    public void save(Map<?, ?> map) {
        try {
            super.save(map);
            Main.logDebug("Successfully saved warps.yml file!");
        } catch (IOException e) {
            e.printStackTrace();
            Main.logWarning("Could not save warps.yml file! Some information could be lost!");
        }
    }
}