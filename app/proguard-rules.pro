# Keep Watch Hub's own classes as written (Bluetooth protocol, receivers, widgets);
# libraries are still optimised.
-keep class com.watchhub.app.** { *; }

# WorkManager creates its Room database by reflection; keep the generated constructors.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
