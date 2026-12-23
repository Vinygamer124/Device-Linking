# JNI: tên lớp/hàm native phải khớp với Java_com_wds_storage_iroh_IrohNative_* trong iroh-bridge.
-keep class com.wds.storage.iroh.IrohNative { *; }

# Shizuku UserService: lớp được dựng theo tên bởi tiến trình shell; AIDL được gọi qua Binder.
-keep class com.wds.storage.priv.PrivService { <init>(...); }
-keep class com.wds.storage.priv.IPrivService { *; }
-keep class com.wds.storage.priv.IPrivService$Stub { *; }

# Không đổi tên lớp/hàm: nhật ký sự cố trong app phải đọc được. R8 vẫn cắt mã thừa và tối ưu.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# Shizuku (provider + binder) và osmdroid dùng reflection.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class org.osmdroid.** { *; }
-dontwarn rikka.**
-dontwarn org.osmdroid.**

# Room dựng lớp *_Impl theo tên.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
