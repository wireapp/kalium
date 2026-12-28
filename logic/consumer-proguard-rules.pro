# Keep all classes that extend UserSessionWorker for scheduled workers
-keep class * extends com.wire.kalium.logic.sync.DefaultWorker {
   <init>(...);
}

# WrapperWorkerFactory also reads worker class names from persisted WorkManager input data.
# Keep worker names stable across minified upgrades.
# See docs/minification-workmanager-compat.md in wire-android repository.
-keepnames class com.wire.kalium.logic.sync.periodic.UserConfigSyncWorker
-keepnames class com.wire.kalium.logic.sync.periodic.UpdateApiVersionsWorker
-keepnames class com.wire.kalium.logic.sync.receiver.asset.AudioNormalizedLoudnessWorker

# protobuf
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
