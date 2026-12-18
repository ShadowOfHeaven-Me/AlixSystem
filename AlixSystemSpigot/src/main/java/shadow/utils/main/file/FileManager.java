package shadow.utils.main.file;

import alix.common.antibot.captcha.secrets.files.UserRecoveryCodesFileManager;
import alix.common.antibot.captcha.secrets.files.UserTokensFileManager;
import alix.common.antibot.firewall.FireWallManager;
import alix.common.data.file.AllowListFileManager;
import alix.common.data.security.email.EmailConfig;
import alix.common.data.settings.ServerSettingsManager;
import alix.common.messages.Messages;
import alix.common.utils.file.*;
import alix.common.utils.file.managers.IpsCacheFileManager;
import alix.common.utils.file.managers.RateLimitersFileManager;
import shadow.Main;
import shadow.utils.main.AlixUtils;
import shadow.utils.main.file.managers.OriginalLocationsManager;
import shadow.utils.main.file.managers.SpawnFileManager;
import alix.common.data.file.UserFileManager;
import shadow.utils.main.file.managers.WarpFileManager;

import java.io.File;
import java.io.IOException;

public abstract class FileManager extends AlixFileManager implements AlixUtf8File {

    protected FileManager(File file) {
        super(file);
    }

    protected FileManager(String fileName, FileType type) {
        super(fileName, type);
    }

    public static void loadFiles() {
        try {
            Messages.init();
            UserFileManager.init();
            EmailConfig.init();
            ServerSettingsManager.init();
            if (AlixUtils.antibotService) FireWallManager.init();
            IpsCacheFileManager.init();
            RateLimitersFileManager.init();
            WarpFileManager.initialize();
            OriginalLocationsManager.init();
            SpawnFileManager.initialize();
            AllowListFileManager.init();
            Main.logInfo("All files were successfully loaded!");
        } catch (IOException e) {
            Main.logError("An error occurred whilst trying to load a file! (" + e.getMessage() + ")");
            e.printStackTrace();
        }
    }

    public static void saveFiles() {
        UserFileManager.fastSave();
        OriginalLocationsManager.fastSave();
        if (AlixUtils.antibotService) FireWallManager.fastSave();
        IpsCacheFileManager.save();
        RateLimitersFileManager.save();
        UserTokensFileManager.save();
        UserRecoveryCodesFileManager.save();
        WarpFileManager.save();
        SpawnFileManager.save();
        AllowListFileManager.save();
    }
}