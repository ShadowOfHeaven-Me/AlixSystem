package alix.common.data.file;

import alix.common.AlixCommonMain;
import alix.common.data.PersistentUserData;
import alix.common.utils.file.*;

import java.io.IOException;
import java.util.Map;

public final class UserFile extends AlixFileManager implements AlixUtf8File {

    UserFile() {
        super("users.yml", FileType.INTERNAL);
    }

    @Override
    public void loadLine(String line) {
        PersistentUserData.from(line);
    }

    @Override
    public void save(Map<?, ?> map) {
        try {
            super.save(map);
        } catch (IOException e) {
            e.printStackTrace();
            AlixCommonMain.logWarning("Could not save users.yml file! Some information could be lost!");
        }
    }
}