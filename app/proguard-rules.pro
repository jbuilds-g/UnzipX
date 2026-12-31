-keep class com.jbuilds.unzipx.archive.NativeZip { *; }

# WorkManager + Room reflectively instantiate WorkDatabase_Impl and workers under R8 full mode
-keep class androidx.work.impl.WorkDatabase_Impl {
    public <init>();
}
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class com.jbuilds.unzipx.worker.ExtractionWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
