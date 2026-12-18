package alix.common.utils.file.types;

import alix.common.connection.vpn.utils.RateLimiterState;
import alix.common.utils.file.AlixFileManager;
import alix.common.utils.file.AlixUtf8File;
import alix.common.utils.other.throwable.AlixException;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class RateLimitersFile extends AlixFileManager implements AlixUtf8File {

    private final Map<String, RateLimiterState> states = new ConcurrentHashMap<>();

    public RateLimitersFile() {
        super("vpn-rate-limiters.txt", FileType.INTERNAL);
    }

    @Override
    public void loadLine(String line) {
        if (line.isBlank() || line.startsWith("#")) return;
        String[] parts = line.split("\\|", 2);
        if (parts.length != 2 || parts[0].isEmpty()) return;

        RateLimiterState state = RateLimiterState.parse(parts[1]);
        if (state != null) {
            this.states.put(parts[0], state);
        }
    }

    public void saveStates(Map<String, RateLimiterState> snapshot) {
        try {
            super.saveKeyAndVal(snapshot, "|", null, null, RateLimiterState::serialize);
        } catch (IOException e) {
            throw new AlixException(e);
        }
    }

    public Map<String, RateLimiterState> getStates() {
        return states;
    }
}
