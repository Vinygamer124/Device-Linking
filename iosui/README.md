# iosui: giao diện kiểu iOS cho Jetpack Compose

Yêu cầu: minSdk 26, compileSdk 35, Kotlin 2.0.20, Compose.

## 1. Build và cài
GitHub → Actions → **Build AAR** → Run workflow → tải `iosui-aar`, chép vào `app/libs/`.
File .aar không kéo theo thư viện phụ thuộc, phải khai báo:

```kotlin
implementation(files("libs/iosui-release.aar"))
implementation(platform("androidx.compose:compose-bom:2024.09.00"))
implementation("androidx.compose.ui:ui")
implementation("androidx.compose.material3:material3")
implementation("androidx.compose.material:material-icons-extended")
implementation("androidx.core:core-ktx:1.13.1")
implementation("androidx.activity:activity-compose:1.9.2")
implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
implementation("dev.chrisbanes.haze:haze:1.1.1")
```

## 2. Khởi tạo
```kotlin
class App : Application() {
    override fun onCreate() { super.onCreate(); com.wds.iosui.Loc.init(this) }
}
// Trong Activity:
setContent { WdsTheme { HomeScreen() } }
```
Nhớ khai báo `android:name=".App"` trong AndroidManifest.

## 3. Màn hình mẫu
```kotlin
@Composable
fun HomeScreen() {
    val scroll = rememberScrollState()
    val threshold = with(LocalDensity.current) { 36.dp.toPx() }
    var wifi by remember { mutableStateOf(true) }
    var detail by remember { mutableStateOf(false) }

    GlassScreen(overlay = {
        GlassTitleBar("Cài đặt", progress = { (scroll.value / threshold).coerceIn(0f, 1f) })
    }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll)
                .padding(start = 16.dp, end = 16.dp, top = glassTopInset()),
            verticalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            GlassLargeTitle("Cài đặt")
            GlassGroup {
                GlassRow("Wi-Fi", icon = Icons.Filled.Wifi, trailing = {
                    WdsSwitch(wifi, onCheckedChange = { wifi = it })
                })
                GlassDivider()
                GlassRow("Chi tiết", icon = Icons.Filled.Info, onClick = { detail = true })
            }
        }
    }

    if (detail) FullScreenPage(onClose = { detail = false }, spacing = 16.dp) { close ->
        GlassButton(onClick = close) { Text("‹") }
        Text("Vuốt từ trái sang phải để quay lại")
    }
}
```

## 4. Thành phần
| Tên | Công dụng |
|---|---|
| `GlassScreen(overlay, body)` | Khung màn hình; thanh tiêu đề đặt trong `overlay` |
| `GlassTitleBar(title, progress, leading, trailing)` | Thanh tiêu đề mờ hiện khi cuộn |
| `GlassLargeTitle`, `SectionLabel` | Tiêu đề lớn, nhãn nhóm |
| `GlassGroup`, `GlassRow`, `GlassDivider` | Thẻ và hàng kiểu Cài đặt |
| `WdsSwitch`, `GlassButton`, `GlassIconButton` | Công tắc, nút |
| `GlassSegmented(options, selected, onSelect)` | Thanh chọn |
| `GlassAlertDialog` | Hộp thoại |
| `FullScreenPage`, `PushDialog` | Trang trượt, vuốt để quay lại. Gọi `close` để có animation |

## 5. Sáng/tối
```kotlin
ThemePrefs.set(context, ThemeMode.DARK)   // LIGHT, DARK, SYSTEM (tự động)
ThemeSchedule.set(context, AutoStyle.CUSTOM, lightAt = 7 * 60, darkAt = 22 * 60)
```
Lịch chỉ có tác dụng khi mode là `SYSTEM`. Giờ tính bằng số phút từ 0:00.
Thư viện chưa kèm sẵn trang Giao diện và bánh xe chọn giờ.

## Lưu ý
- Thư viện đang kèm font SF Pro; giấy phép Apple không cho dùng trên Android, hãy thay trước khi phát hành.

## Đồng bộ với Device Linking
Chỉ sửa giao diện trong `app/`. Workflow Build AAR tự chạy `python3 iosui/sync.py` để tạo lại `iosui/src`. Build trên máy thì chạy lệnh đó trước. Sau đó chép file .aar mới sang app khác.
File giao diện mới trong `ui/theme` hoặc `ui/common` được lấy tự động; nếu nó phụ thuộc logic riêng của app, thêm tên vào `skip` trong `sync.py`.
