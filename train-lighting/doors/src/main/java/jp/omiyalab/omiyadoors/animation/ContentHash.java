package jp.omiyalab.omiyadoors.animation;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class ContentHash {
    private ContentHash() {}

    public static String of(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            return Integer.toHexString(java.util.Arrays.hashCode(bytes));
        }
    }

    public static boolean valid(String hash) {
        return hash != null && hash.length() == 64 && hash.chars().allMatch(c ->
            (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'));
    }
}
