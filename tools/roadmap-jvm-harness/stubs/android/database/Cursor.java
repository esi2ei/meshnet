package android.database;

public interface Cursor extends java.io.Closeable {
    boolean moveToFirst();
    boolean moveToNext();
    int getInt(int columnIndex);
    long getLong(int columnIndex);
    String getString(int columnIndex);
    byte[] getBlob(int columnIndex);
    boolean isNull(int columnIndex);
    void close();
}
