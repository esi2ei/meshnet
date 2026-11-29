package android.database.sqlite;

import android.content.ContentValues;
import android.database.Cursor;

public class SQLiteDatabase {
    public static final int CONFLICT_IGNORE = 4;
    public static final int CONFLICT_REPLACE = 5;
    public void beginTransaction() {}
    public void setTransactionSuccessful() {}
    public void endTransaction() {}
    public Cursor rawQuery(String sql, String[] selectionArgs) { return null; }
    public long insertOrThrow(String table, String nullColumnHack, ContentValues values) { return 1L; }
    public long insertWithOnConflict(String table, String nullColumnHack, ContentValues values, int conflictAlgorithm) { return 1L; }
    public int update(String table, ContentValues values, String whereClause, String[] whereArgs) { return 1; }
    public int delete(String table, String whereClause, String[] whereArgs) { return 1; }
    public void execSQL(String sql) {}
    public void execSQL(String sql, Object[] bindArgs) {}
}
