package org.junit;
import java.util.Arrays;
import java.util.Objects;
import org.junit.function.ThrowingRunnable;
public class Assert {
    public static void fail(String message) { throw new AssertionError(message); }
    public static void assertTrue(boolean value) { if (!value) throw new AssertionError("Expected true"); }
    public static void assertTrue(String message, boolean value) { if (!value) throw new AssertionError(message); }
    public static void assertFalse(boolean value) { if (value) throw new AssertionError("Expected false"); }
    public static void assertFalse(String message, boolean value) { if (value) throw new AssertionError(message); }
    public static void assertNull(Object value) { if (value != null) throw new AssertionError("Expected null, got " + value); }
    public static void assertNotNull(Object value) { if (value == null) throw new AssertionError("Expected non-null"); }
    public static void assertSame(Object expected, Object actual) { if (expected != actual) throw new AssertionError("Expected same instance"); }
    public static void assertEquals(Object expected, Object actual) { if (!Objects.equals(expected, actual)) throw new AssertionError("Expected <" + expected + "> but was <" + actual + ">"); }
    public static void assertEquals(String message, Object expected, Object actual) { if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": expected <" + expected + "> but was <" + actual + ">"); }
    public static void assertArrayEquals(byte[] expected, byte[] actual) { if (!Arrays.equals(expected, actual)) throw new AssertionError("Byte arrays differ"); }
    public static <T extends Throwable> T assertThrows(Class<T> expected, ThrowingRunnable runnable) {
        try { runnable.run(); } catch (Throwable actual) {
            if (expected.isInstance(actual)) return expected.cast(actual);
            throw new AssertionError("Expected " + expected.getName() + " but got " + actual, actual);
        }
        throw new AssertionError("Expected exception " + expected.getName());
    }
}
