package shadow.utils.main.file.subtypes;

import org.jetbrains.annotations.NotNull;
import shadow.Main;
import shadow.utils.main.file.FileManager;
import shadow.utils.objects.savable.loc.Spawn;

import java.io.IOException;

public final class SpawnFile extends FileManager {

    private Spawn spawn = Spawn.DEFAULT_SPAWN;//not-null
    private byte index;

    public SpawnFile() {
        super("spawn.yml", FileType.INTERNAL);
    }

    @Override
    public void loadLine(String line) {
        if (index++ == 0) {
            spawn = Spawn.fromString(line);
        }
    }

    public void save() {
        try {
            saveSingularValue(spawnSavable());
        } catch (IOException e) {
            e.printStackTrace();
            Main.logWarning("Could not save spawn.yml file! Some information could be lost!");
        }
    }

    private String spawnSavable() {
        return String.valueOf(spawn);
    }

    @NotNull
    public Spawn getSpawn() {
        return spawn;
    }

    public void setSpawn(Spawn spawn) {
        this.spawn = spawn;
    }
}