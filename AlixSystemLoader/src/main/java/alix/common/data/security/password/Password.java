package alix.common.data.security.password;


import alix.common.data.security.password.hashing.Hashing;
import alix.common.data.security.password.hashing.HashingAlgorithm;
import alix.common.data.security.password.matcher.PasswordMatcher;
import alix.common.utils.AlixCommonUtils;
import alix.common.utils.collections.SecureRandomCharIterator;
import alix.common.utils.file.SaveUtils;
import alix.common.utils.other.throwable.AlixError;

import java.util.Arrays;

import static alix.common.data.security.password.hashing.Hashing.*;
import static alix.common.data.security.password.matcher.PasswordMatchers.*;
import static alix.common.utils.AlixCommonUtils.generationChars;

public final class Password {

    public static final int MAX_PASSWORD_LEN = 50;
    private static final SecureRandomCharIterator RANDOM_CHAR_ITERATOR = new SecureRandomCharIterator(AlixCommonUtils.shuffle(generationChars), SECURE_RANDOM);
    private final String hashedPassword;
    private final HashingAlgorithm hashing;
    private final String salt;
    private final PasswordMatcher matcher;
    //update DatabaseUpdater offset if field count changes

    private Password(String hashedPassword, byte hashId, String salt, byte matcherId) {
        this(hashedPassword, hashId, salt, matcherOfId(matcherId));
    }

    private Password(String hashedPassword, byte hashId, String salt, PasswordMatcher matcher) {
        this(hashedPassword, Hashing.ofHashId(hashId), salt, matcher);
    }

    private Password(String hashedPassword, HashingAlgorithm hashing, String salt, PasswordMatcher matcher) {
        this.hashedPassword = hashedPassword;
        this.hashing = hashing;
        this.salt = salt;
        this.matcher = matcher;
    }

    public String toSavable() {
        //return hashedPassword + ":" + hashing.hashId() + ":" + salt;
        //if (!this.hasSalt()) return SaveUtils.asSavable(':', hashedPassword, hashing.hashId());
        return SaveUtils.asSavable(':', hashedPassword, hashing.hashId(), salt, matcher.matcherId());
    }

    public boolean isEqualTo(String unhashedPassword) {
        try {
            return this.hashedPassword != null && this.matcher.matches(this, unhashedPassword); //this.hashedPassword.equals(Hashing.hashSaltFirst(this.hashing, unhashedPassword, this.salt));
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

/*    public boolean isCorrectLiteral(String hashedPassword) {
        return this.hashedPassword.equals(hashedPassword);
    }*/

    public byte getMatcherId() {
        return this.matcher.matcherId();
    }

    public byte getHashId() {
        return this.hashing.hashId();
    }

    public boolean isHashed() {
        return hashing.isHashing();
    }

    public String getHashedPassword() {
        return hashedPassword;
    }

    public HashingAlgorithm getHashing() {
        return hashing;
    }

    public String getSalt() {
        /*if (this.hashing.isBCrypt())
            throw new AlixError("getSalt() invoked on BCrypt password");*/
        return salt;
    }

    //false if the password was reset via /as rp <user>
    public boolean isSet() {
        return hashedPassword != null;//this != SHARED_EMPTY
    }

    public boolean hasSalt() {
        return !salt.isEmpty();
    }

/*    public HashingAlgorithm getHashing() {
        return hashing;
    }*/

    public static Password createRandom() {
        int length = 8 + SECURE_RANDOM.nextInt(8);//min char length + 3 + (0-8) because 2^n results in a faster generation

        return fromUnhashed(new String(RANDOM_CHAR_ITERATOR.next(length)));
    }

    private static final Password SHARED_EMPTY = new Password(null, (byte) 0, "", ALIX_FORMAT);

    public static Password empty() {
        return SHARED_EMPTY;
    }

    public static Password commonHash(String str) {
        var algo = Hashing.SHA256_MIGRATE;

        String salt = Hashing.generateSalt();
        String hashed = Hashing.hashSaltFirst(algo, str, salt);

        return new Password(hashed, algo, salt, ALIX_FORMAT);
    }

    public static Password fromBCryptMigrated(String bcryptStr) {
        return new Password(bcryptStr, Hashing.BCRYPT, "", BCRYPT_FORMAT);
    }

    public static Password fromHashedMigrated(String hashedPassword, String salt, HashingAlgorithm algorithm) {
        if (algorithm.isBCrypt())
            throw new AlixError();

        return new Password(hashedPassword, algorithm, salt, MIGRATION_FORMAT);
    }

    public static Password fromUnhashed(String unhashedPassword) {
        return fromUnhashed0(unhashedPassword, CONFIG_HASH);
    }

    private static Password fromUnhashed0(String unhashedPassword, HashingAlgorithm algo) {
        PasswordMatcher matcher = algo.getMatcher();
        if (!algo.isHashing())
            return new Password(unhashedPassword, algo, "", matcher);//do not generate salt when hashing is disabled

        String salt = algo.generateSalt() ? Hashing.generateSalt() : "";
        String hashed = matcher.hash(unhashedPassword, algo, salt);
        return new Password(hashed, algo, salt, matcher);
    }

    public static Password readFromSaved(String savedPassword) {
        String[] s = savedPassword.split(":", -1);
        String password = s[0];

        if (password.equals("null"))
            return empty();

        return switch (s.length) {
            case 1 ->
                    fromUnhashed(password); //the old formatting support - we know it's unhashed since the hashing id was not saved
            case 2 ->
                    new Password(password, Byte.parseByte(s[1]), "", ALIX_FORMAT);//support old, unsalted passwords read
            case 3 -> new Password(password, Byte.parseByte(s[1]), s[2], ALIX_FORMAT);
            case 4 -> new Password(password, Byte.parseByte(s[1]), s[2], Byte.parseByte(s[3]));
            default ->
                    throw new AlixError("Invalid saved password: '" + savedPassword + "' for saved length " + s.length + " with saved parts " + Arrays.toString(s) + "!");
        };
    }

    public static Password fromDatabase(
            String hashedPassword,
            byte hashId,
            String salt,
            byte matcherId) {
        return new Password(
                hashedPassword,
                hashId,
                salt,
                matcherId
        );
    }
}