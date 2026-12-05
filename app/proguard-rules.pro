# JNI: tên lớp/hàm native phải khớp với Java_com_wds_storage_iroh_IrohNative_* trong iroh-bridge.
-keep class com.wds.storage.iroh.IrohNative { *; }

# Shizuku UserService: lớp được dựng theo tên bởi tiến trình shell; AIDL được gọi qua Binder.
-keep class com.wds.storage.priv.PrivService { <init>(...); }
-keep class com.wds.storage.priv.IPrivService { *; }
-keep class com.wds.storage.priv.IPrivService$Stub { *; }
