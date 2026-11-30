package com.meshnet.app;

import android.database.sqlite.SQLiteDatabase;
import android.content.Context;

public class MeshQueueStore {
    public MeshQueueStore() {}
    public MeshQueueStore(Context context) {}
    public void close() {}
    public void clearAll() {}
    public static boolean hasPersistedIdentityEvidence(Context context) { return false; }
    public SQLiteDatabase getWritableDatabase() { return new SQLiteDatabase(); }
    public SQLiteDatabase getReadableDatabase() { return new SQLiteDatabase(); }
    public byte[] readRoadmapBlob(String namespace, String key) { return null; }
    public boolean writeRoadmapBlobAtomically(String namespace, String key, byte[] value) { return false; }
    public boolean deleteRoadmapBlob(String namespace, String key) { return false; }
    public boolean hasRoadmapBlob(String namespace, String key) { return false; }
    public boolean clearRoadmapNamespace(String namespace) { return false; }
}
