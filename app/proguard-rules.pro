# Components are also referenced from the manifest, but keep their names explicit for
# device-side diagnostics and OEM telephony callbacks.
-keep class io.github.venompool888.capsulesms.sms.*Receiver { *; }
-keep class io.github.venompool888.capsulesms.sync.CloudSyncBootReceiver { *; }
-keep class io.github.venompool888.capsulesms.sync.CloudSyncJobService { *; }
-keep class io.github.venompool888.capsulesms.sync.CloudRealtimeService { *; }

# Keep custom View subclasses and their constructors for runtime view inspection/tooling.
-keep public class io.github.venompool888.capsulesms.** extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# android-smsmms ships no consumer ProGuard rules; keep the MMS file provider, reflection helpers,
# and PDU codec classes used by SmsManager MMS send/download while letting R8 strip unused legacy paths.
-keep class com.klinker.android.send_message.MmsFileProvider { *; }
-keep class com.klinker.android.send_message.MmsSentReceiver { *; }
-keep class com.klinker.android.send_message.Utils { *; }
-keep class com.google.android.mms.ContentType { *; }
-keep class com.google.android.mms.pdu_alt.** { *; }

# GMS ML Kit Code Scanner (QR enrollment) — play-services-code-scanner ships no consumer rules of its own.
-keep class com.google.mlkit.vision.codescanner.** { *; }
-keep class com.google.mlkit.vision.barcode.common.** { *; }
-keep class com.google.android.gms.mlkit.** { *; }
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator CREATOR;
}

# The dependency contains an unused legacy network fallback. R8 removes it because Capsule SMS
# calls only Android's SmsManager transport; suppress resolution warnings for those removed paths.
-dontwarn com.squareup.okhttp.**
