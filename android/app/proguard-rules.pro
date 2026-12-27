# WorkManager keeps its job list in a generated Room database whose no-argument constructor is found by name.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
