package alix.common.utils;

import alix.common.AlixCommonMain;
import alix.common.data.LoginType;
import alix.common.data.PersistentUserData;
import alix.common.data.premium.PremiumData;
import alix.common.data.security.password.HibpChecker;
import alix.common.data.security.password.Password;
import alix.common.messages.Messages;
import alix.common.utils.collections.RandomCharIterator;
import alix.common.utils.formatter.AlixFormatter;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import io.netty.channel.Channel;
import io.netty.channel.local.LocalAddress;
import ua.nanit.limbo.NanoLimbo;
import ua.nanit.limbo.connection.pipeline.VarIntFrameDecoder;

import java.awt.*;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.List;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static alix.common.utils.config.ConfigParams.checkBreachedPasswords;
import static alix.common.utils.config.ConfigParams.defaultLoginType;

public final class AlixCommonUtils {

    public static final char[] generationChars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!@#$%^&()-+=".toCharArray();
    private static final RandomCharIterator RANDOM_CHAR_ITERATOR = new RandomCharIterator(generationChars);
    public static final Consumer EMPTY_CONSUMER = e -> {
    };
    //public static final Predicate FALSE_PREDICATE = e -> false;

    public static final SimpleDateFormat dateFormatter, timeFormatter;
    public static final Random random = new Random();
    public static final boolean isGraphicEnvironmentHeadless;

    private static final class DoNotThrow {
        private static final String
                tooLongMessage = Messages.getWithPrefix("password-invalid-too-long"),
                tooShortMessage = Messages.getWithPrefix("password-invalid-too-short"),
                invalidCharacterMessage = Messages.getWithPrefix("password-invalid-character"),
                invalidCharacterBlankMessage = Messages.getWithPrefix("password-invalid-character-blank"),
                pinTypeInvalid = Messages.getWithPrefix("gui-pin-type-invalid"),
                passwordBreachedMessage = Messages.getWithPrefix("password-invalid-breached");
    }

    public static <T> void debug(T[] message, Function<T, String> formatting, char separator) {
        StringBuilder sb = new StringBuilder();
        for (T o : message) sb.append(formatting.apply(o)).append(separator);
        AlixCommonMain.logInfo(sb.substring(0, Math.max(0, sb.length() - 1)));
    }

    public static <T> void debug(T[] message, Function<T, String> formatting) {
        debug(message, formatting, '\n');
    }

    public static <T> void debug(T[] message) {
        debug(message, T::toString);
    }

    public static String prettyTime(long seconds) {
        if (seconds == 0) {
            return "0 seconds";
        }

        final int MINUTE = 60;
        final int HOUR = 60 * MINUTE;
        final int DAY = 24 * HOUR;
        final int WEEK = 7 * DAY;
        final int MONTH = 30 * DAY;
        final int YEAR = 365 * DAY;

        final int[] divisors = {YEAR, MONTH, WEEK, DAY, HOUR, MINUTE, 1};
        final String[] unitNames = {"year", "month", "week", "day", "hour", "minute", "second"};

        StringBuilder result = new StringBuilder();
        long remaining = seconds;
        int unitsUsed = 0;

        for (int i = 0; i < divisors.length && unitsUsed < 2; i++) {
            if (remaining >= divisors[i]) {
                long value = remaining / divisors[i];
                remaining %= divisors[i];
                if (unitsUsed++ > 0) {
                    result.append(", ");
                }
                result.append(value).append(" ").append(unitNames[i]);
                if (value != 1) {
                    result.append("s");
                }
            }
        }

        return result.toString();
    }

    public static String formatNicely(int i) {
        StringBuilder sb = new StringBuilder();
        String s = Integer.toString(i);

        int toEat = 3;//i < 0 ? 4 :
        for (int j = s.length() - 1; j >= 0; j--) {
            char c = s.charAt(j);
            if (toEat-- == 0) {
                sb.append(',');
                toEat = 2;//3-1
            }
            sb.append(c);
        }
        return sb.reverse().toString();
    }

    public static Integer parseIntOrNull(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static final SecureRandom SECURE_RANDOM = new SecureRandom();

    public static String generateCode(int digits) {
        StringBuilder sb = new StringBuilder(digits);
        for (int i = 0; i < digits; i++)
            sb.append(SECURE_RANDOM.nextInt(10));

        return sb.toString();
    }

    public static String getFormattedDate(Date date) {
        return dateFormatter.format(date);
    }

    public static String getTime(Date date) {
        return timeFormatter.format(date);
    }

    static {
        boolean isGraphicEnvironmentHeadless0;
        try {
            GraphicsEnvironment.getLocalGraphicsEnvironment().getAllFonts();
            isGraphicEnvironmentHeadless0 = false;
        } catch (Throwable e) {
            isGraphicEnvironmentHeadless0 = true;
        }
        isGraphicEnvironmentHeadless = isGraphicEnvironmentHeadless0;

        dateFormatter = new SimpleDateFormat("dd.MM.yyyy HH:mm:ss");
        timeFormatter = new SimpleDateFormat("HH:mm:ss");
    }

    public static void runInEventLoop(Channel channel, Runnable task) {
        if (channel.eventLoop().inEventLoop())
            task.run();
        else
            channel.eventLoop().execute(task);
    }

    public static Channel channel(PersistentUserData data) {
        var channels = ProtocolManager.CHANNELS;
        var channel = channels.get(data.getUUID());

        PremiumData premiumData;

        if (channel == null && (premiumData = data.getPremiumData()).getStatus().isPremium())
            channel = channels.get(premiumData.premiumUUID());

        return (Channel) channel;
    }

    public static InetAddress getAddress(Channel channel) {
        return getSocketAddress(channel).getAddress();
    }

    public static InetSocketAddress getSocketAddress(Channel channel) {
        return NanoLimbo.INTEGRATION.isProxyProtocol() ? proxyAddress(channel) : getAddress(channel.remoteAddress());
    }

    static InetSocketAddress proxyAddress(Channel channel) {
        //just ignore for now
        /*if (addr == null)
            AlixCommonMain.logWarning("Channel " + channel + " lacks an inet address assigned from proxy, despite proxy set-up!");*/
        return channel.attr(VarIntFrameDecoder.PROXY_ADDRESS_KEY).get();
    }

    static InetSocketAddress getAddress(SocketAddress address) {
        if (address instanceof LocalAddress) return null;
        return (InetSocketAddress) address;
    }

    //From PacketEvents, FakeChannelUtil.isFakeChannel
    public static boolean isFakeChannel(Channel channel) {
        //hmmm, is this right?
        if (channel == null)
            return true;

        switch (channel.getClass().getSimpleName()) {
            case "FakeChannel":
            case "SpoofedChannel":
            case "EmbeddedChannel":
                return true;
            default:
                return false;
        }
    }

    public static String getNumbersOnly(String a) {
        char[] chars = a.toCharArray();
        StringBuilder numbersOnly = new StringBuilder();
        for (char d : chars)
            if (d >= 48 && d <= 57) numbersOnly.append(d);

        return numbersOnly.toString();
    }

    /**
     * Local-only validation - never makes a network call. Use this for live, as-you-type feedback (e.g. an
     * Anvil GUI's per-keystroke valid/invalid item spoofing), where a real HaveIBeenPwned HTTP call on every
     * keystroke would be disastrous even off the calling thread. The actual point of commit (register/
     * change password) always re-validates via getPasswordInvalidityReasonAsync() regardless, so nothing is
     * lost by skipping the breach check here.
     */
    public static String getPasswordInvalidityReasonSync(String password, LoginType type) {
        if (type == LoginType.PIN) //if the login type is pin, ensure the password is also a pin - HIBP has no meaningful data on bare 4-digit PINs, so it's never checked for this type
            return isPIN(password) ? null : DoNotThrow.pinTypeInvalid;

        return getInvalidityReason(password, false);
    }

    /**
     * Full validation, including the (network-bound, if 'check-breached-passwords' is enabled)
     * HaveIBeenPwned breach check - use this at the actual point of commit (register/change password).
     * Never blocks the calling thread: callback is invoked immediately, on the calling thread, whenever the
     * breach check isn't needed (a PIN type, an already-invalid password, or the check disabled in
     * config.yml - the overwhelming majority of calls), and otherwise asynchronously once the HTTP call
     * completes - see HibpChecker#isBreachedAsync.
     */
    public static void getPasswordInvalidityReasonAsync(String password, LoginType type, Consumer<String> callback) {
        if (type == LoginType.PIN) {
            callback.accept(isPIN(password) ? null : DoNotThrow.pinTypeInvalid);
            return;
        }

        String reason = getInvalidityReason(password, false);
        if (reason != null) {
            callback.accept(reason);
            return;
        }

        if (checkBreachedPasswords)
            HibpChecker.isBreachedAsync(password, breached -> callback.accept(breached ? DoNotThrow.passwordBreachedMessage : null));
        else
            callback.accept(null);
    }

    public static boolean isPIN(String password) {
        if (password.length() != 4) return false;
        for (int i = 0; i < 4; i++) {
            char d = password.charAt(i);
            if (d < 48 || d > 57) return false;
        }
        return true;
    }

    public static String unslashify(String a) {
        return !a.isEmpty() && a.charAt(0) == '/' ? a.substring(1) : a;
    }

    public static String getInvalidityReason(String text, boolean canBeShort) {
        int l = text.length();
        if (l > Password.MAX_PASSWORD_LEN) return DoNotThrow.tooLongMessage;
        if (!canBeShort && l < 5) return DoNotThrow.tooShortMessage;
        for (int i = 0; i < l; i++) {
            char c = text.charAt(i);
            switch (c) {
                case '*':
                case ':':
                case ';':
                case '|':
                    return AlixFormatter.format(DoNotThrow.invalidCharacterMessage, invalidityFeedback(text, i));
                default:
                    if (c <= 32 || Character.isWhitespace(c))// || c > AlixFileManager.HIGHEST_CHAR)//c > 90 && !Character.isLetter(c)
                        return AlixFormatter.format(DoNotThrow.invalidCharacterBlankMessage, invalidityFeedback(text, i));
            }
        }
        return null; //The given text is valid
    }

    private static Object[] invalidityFeedback(String text, int invalidAt) {
        int mentionLen = 3;
        int startIdx = Math.max(invalidAt - mentionLen, 0);
        String start = (startIdx != 0 ? "..." : "") + text.substring(startIdx, invalidAt);

        int len = text.length();

        //+1 since it's exclusive
        int endIdx = Math.min(invalidAt + mentionLen + 1, len);
        String end = text.substring(invalidAt + 1, endIdx) + (endIdx != len ? "..." : "");

        return new String[]{start, String.valueOf(text.charAt(invalidAt)), end};
    }

    public static boolean isValidClass(String clazzPath) {
        try {
            Class.forName(clazzPath);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    public static char randomChar() {
        return RANDOM_CHAR_ITERATOR.next();
    }

    public static String randomStr(int len) {
        return new String(RANDOM_CHAR_ITERATOR.next(len));
    }

    public static LoginType readLoginType(String s, LoginType defaultForNull) {
        if (s.equals("null")) return defaultForNull;
        if (s.equals("0")) return defaultLoginType;
        return LoginType.from(s, false);
    }

    public static boolean startsWith(String a, String... b) {
        for (String c : b) if (a.startsWith(c)) return true;
        return false;
    }

    public static char[] shuffle(char[] chars) {
        List<Character> list = Arrays.asList(toObject(chars));
        Collections.shuffle(list);
        return toPrimitive(list.toArray(new Character[0]));
    }

    public static Character[] toObject(char... a) {
        Character[] b = new Character[a.length];
        for (int c = 0; c < a.length; c++) b[c] = a[c];
        return b;
    }

    public static char[] toPrimitive(Character... a) {
        char[] b = new char[a.length];
        for (int c = 0; c < a.length; c++) b[c] = a[c];
        return b;
    }

    public static Integer[] toObject(int... a) {
        int l = a.length;
        Integer[] b = new Integer[l];
        for (int c = 0; c < l; c++) b[c] = a[c];
        return b;
    }

    public static int[] toPrimitive(Integer... a) {
        int l = a.length;
        int[] b = new int[l];
        for (int c = 0; c < l; c++) b[c] = a[c];
        return b;
    }

/*    public static int getGcd(int i) {
        for (int j = 0; j < ; j++) {

        }
    }*/

    public static int nextPrimeEqualOrGreaterThan(int n) {
        if (isPrime0(n)) return n;
        if ((n & 1) == 0) n++;

        while (!isPrime0(n)) n += 2;

        return n;
    }

    public static <T> T getRandom(T[] array) {
        return array[random.nextInt(array.length)];
    }

    public static <T> T getRandom(T[] array, int len) {
        return array[random.nextInt(len)];
    }

    public static boolean isPrime(int n) {
        if (n == 2) return true;
        if (n <= 1 || (n & 1) == 0) return false;//n & 1 - same as n % 2, but faster, and works for negatives as well
        return isPrime0(n);
    }

    private static boolean isPrime0(int n) {
        for (int i = 3; i < n; i += 2) if (n % i == 0) return false;
        return true;
    }

    public static <T> void fillArray(T[] array, Supplier<T> supplier) {
        for (int i = 0; i < array.length; i++) array[i] = supplier.get();
    }

    public static void logException(Throwable e) {
        AlixCommonMain.logError("AlixSystem has thrown an exception - Report this immediately!");
        e.printStackTrace();
    }

    private AlixCommonUtils() {
    }
}