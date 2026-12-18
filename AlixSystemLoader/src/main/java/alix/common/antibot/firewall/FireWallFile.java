package alix.common.antibot.firewall;


import alix.common.antibot.firewall.entry.FireWallEntry;
import alix.common.antibot.ip.IPUtils;
import alix.common.utils.file.*;

public final class FireWallFile extends AlixFileManager implements AlixUtf8File {

    FireWallFile() {
        super("firewall.txt", FileType.INTERNAL);
    }

    @Override
    public void loadLine(String line) {
        String[] s = line.split("\\|");
        var reason = s[1];
        long timeoutAt;

        if (s.length >= 3) {
            timeoutAt = Long.parseLong(s[2]);
        } else {
            if (reason.startsWith(FireWallManager.EXCEPTION_CAUGHT_KEY))
                timeoutAt = System.currentTimeMillis() + FireWallManager.EXCEPTION_TIMEOUT.toMillis();
            else
                timeoutAt = FireWallManager.NO_TIMEOUT;
        }

        FireWallManager.add0(IPUtils.fromAddress(s[0]), FireWallEntry.from(reason, timeoutAt), true);
    }
}