package android.util;

public final class Base64 {
    public static final int URL_SAFE = 8;
    public static final int NO_WRAP = 2;
    public static final int NO_PADDING = 1;
    private Base64() {}
    public static byte[] decode(String value, int flags) {
        String normalized = value.replace('-', '+').replace('_', '/');
        int remainder = normalized.length() % 4;
        if (remainder != 0) normalized += "=".repeat(4 - remainder);
        return java.util.Base64.getDecoder().decode(normalized);
    }
    public static String encodeToString(byte[] value, int flags) {
        String result = java.util.Base64.getEncoder().withoutPadding().encodeToString(value);
        return result.replace('+', '-').replace('/', '_');
    }
}
