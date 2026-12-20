# Keep Shizuku UserService constructors and destroy() invoked via reflection/IPC
-keep class com.tzmax.xhole.core.shizuku.DevToolsBridgeService {
    <init>();
    <init>(android.content.Context);
    public void destroy();
}

-keep class * extends com.tzmax.xhole.bridge.IDevToolsBridge$Stub {
    <init>();
    <init>(android.content.Context);
    public void destroy();
}

# Keep AIDL interfaces
-keep class com.tzmax.xhole.bridge.** { *; }

# Keep Gson serialized/deserialized models (CDP, Bridge IPC, Legacy migration)
-keepattributes Signature, *Annotation*
-keep class com.tzmax.xhole.core.cdp.** { *; }
-keep class com.tzmax.xhole.core.shizuku.DevToolsSocketInfo { *; }
-keep class com.tzmax.xhole.core.shizuku.ForwardEntry { *; }
-keep class com.tzmax.xhole.core.shizuku.ForwardResultPayload { *; }
-keep class com.tzmax.xhole.data.migration.** { *; }
