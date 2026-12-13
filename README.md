# vnchFlex — Bàn phím Tiếng Việt Thông minh cho Android

<p align="center">
  <img src="docs/vnchflex_logo.png" alt="vnchFlex Logo" width="160" />
</p>

**vnchFlex** là bộ gõ tiếng Việt (Android IME — `InputMethodService`) mã nguồn mở, được thiết kế với giao diện và độ mượt lấy cảm hứng từ **Gboard**, kết hợp các tính năng đặc trưng cho người dùng nói Tiếng Việt như **Telex bỏ dấu tự do kiểu vnchKey**, **hỗ trợ phương ngữ Nam Bộ (`dz-`)**, **Gõ tắt (Macro) có hoàn nguyên**, và **Glide Typing (vuốt để gõ)** gọn nhẹ.

> Tài liệu chi tiết cho người mới bắt đầu:
> - **[Sách kỹ thuật vnchFlex (Tương tự Dokey Book — Từ A đến Z)](docs/VNCHFLEX_BOOK.md)**
> - [Kiến trúc & Cách hoạt động chi tiết (từ A đến Z)](docs/ARCHITECTURE.md)
> - [Hành trình phát triển & Tối ưu kiến trúc](docs/DEVELOPMENT_JOURNEY.md)
> - [Lịch sử thay đổi (Changelog)](CHANGELOG.md)

---

## Tính năng nổi bật

### 1. Bộ gõ Tiếng Việt linh hoạt (`VietnameseEngine`)
- **Telex đầy đủ & Bỏ dấu tự do (theo style của vnchKey)**: Cho phép gõ dấu thanh (`s/f/r/x/j`, `z` để xóa dấu) và dấu mũ/móc (`a/e/o/w/d`) ở bất kỳ vị trí nào trong từ, không bị khóa cứng thứ tự.
- **Đặt dấu kiểu cũ / kiểu mới**: Tùy chọn đặt dấu thanh ở vị trí truyền thống (`hòa`, `thúy`) hoặc hiện đại (`hoà`, `thuý`). Trong đó cách bỏ dấu truyền thống được đặt mặc định theo mong muốn của creator.
- **Hỗ trợ phương ngữ Nam Bộ (`dz-`)**: Hỗ trợ phụ âm kép phương ngữ Nam Bộ (`dzìa`, `dzách`, `dzô`...) chuẩn vnchKey.
- **Sửa từ sau khi commit (Post-commit edit) & Song ngữ tự động (Zero-Switch Bilingual)**: Chạm lại vào từ đã gõ hoặc bấm Backspace để tiếp tục sửa dấu; tự động giữ nguyên từ Tiếng Anh hợp lệ (`whitelist` / `en_unigrams`) khi gõ xen kẽ Việt – Anh mà không cần chuyển bàn phím.
- **Từ ngoại lệ (Whitelist) giữ nguyên raw text**: Cho phép người dùng tự thêm/xóa các từ Tiếng Anh hoặc từ đặc biệt (thí dụ: `telegram`, `tele`, `docker`) trong *Cài đặt → Từ điển* để không bao giờ bị chuyển sang Tiếng Việt.
- **Chuyển nhanh VN / EN**: Bấm phím chuyển ngôn ngữ để bật/tắt nhanh chế độ gõ Tiếng Việt.

### 2. Glide Typing (Vuốt để gõ) & Kiến trúc Gboard 1-Canvas 120FPS
- **Vẽ phím & vệt vuốt trên 1 Canvas duy nhất (`KeyboardCanvasView`)**: Thay thế hoàn toàn hệ thống `ViewGroup`/`Button` lồng nhau bằng 1 Canvas duy nhất với `SparseArray<PointerTracker>` theo dõi từng ngón tay theo `pointerId`, vẽ vệt vuốt xanh style của Gboard, bong bóng xem trước phím và thanh dấu câu nhanh trên phím `.` ở 60–120 FPS.
- **Giải mã thông minh (`GlideDecoder`)**: Khớp ký tự đầu/cuối (có châm chước phím lân cận `KEY_NEIGHBORS`), kiểm tra chuỗi con, gộp ký tự lặp (`collapseRepeats`), kết hợp khoảng cách Levenshtein và xếp hạng lại bằng **Trigram** (`prevWord2`, `prevWord1`).
- **Từ vựng ~5.900 âm tiết Tiếng Việt chuẩn**: Được lọc sạch ký tự lạ và từ dính chữ.
- **UX tiện lợi**: Hiện 3 ứng viên trên thanh gợi ý để chạm đổi nhanh; bấm **Backspace 1 lần** ngay sau khi vuốt để xóa nguyên từ vừa vuốt.

### 3. Macro / Gõ tắt nâng cao (`MacroEngine`, `MacroStore`)
- Tự động bung từ viết tắt khi gõ ký tự phân cách (`Space`, `.`, `,`, `!`, `?`, ...).
- Hỗ trợ biến động như `{date}`, `{time}`.
- **Hoàn nguyên Macro (Undo)**: Bấm **Double Backspace** ngay sau khi macro vừa bung để khôi phục lại từ viết tắt ban đầu.
- **Quản lý trực quan**: Thêm/sửa/xóa macro trong Cài đặt, hỗ trợ **Import / Export JSON**.

### 4. Giao diện & cử chỉ mang đậm phong cách của Gboard
- **Bố cục chuẩn Gboard**: Phím bo tròn/oval, hàng số tùy chọn, bàn phím ký tự (`?123`, `=\<`), nút chuyển IME khi nhấn giữ phím `Space`.
- **Popup xem trước phím & Ký tự phụ**: Nhấn giữ phím để hiện bảng ký tự phụ và trượt ngón tay để chọn.
- **Cử chỉ (Gestures)**:
  - Vuốt trái/phải trên phím `Space` để di chuyển con trỏ.
  - Vuốt trái từ phím `Backspace` để xóa nhanh từng từ.
- **Tùy biến linh hoạt**: Chế độ một tay (One-handed), điều chỉnh chiều cao bàn phím, âm thanh/rung phản hồi.

### 5. Clipboard & Sao lưu/khôi phục
- **Clipboard phong cách Gboard**: Panel clipboard trong bàn phím, ghim mục, tự xóa mục chưa ghim sau 1 giờ, giao diện 2 cột.
- **Prompt bật clipboard**: Khi clipboard tắt hoặc trống, nút 📋 hiển thị trạng thái/hướng dẫn rõ ràng thay vì im lặng.
- **Backup & Restore JSON**: Xuất/nhập qua SAF (gộp hoặc thay thế) cho cài đặt, macro đầy đủ, từ điển cá nhân, từ đã học, bigram/trigram. Hữu ích để chuyển dữ liệu vnchFlex giữa các máy.

### 6. Tối ưu độ trễ (Low-Latency)
- **Space rollover**: Tự động chốt phím `Space` ngay khi ngón tay kế tiếp chạm phím chữ, loại bỏ tình trạng dính chữ khi gõ nhanh.
- **Loại bỏ IPC thừa**: Theo dõi ký tự đã commit nội bộ (`trackCommittedChar`) cho `doubleSpacePeriod` thay vì gọi `getTextBeforeCursor` trên mỗi lần nhấn `Space`.
- **Tách luồng gợi ý & học từ**: Debounce cập nhật thanh gợi ý (`scheduleSuggestionsUpdate`), đẩy học từ/ngữ cảnh sang `learnExecutor` nền (single-thread) và debounce lưu learned words/ngram để phím `Space` và `Backspace` phản hồi tức thì.
- **Composing ổn định**: Cập nhật từ đang gõ bằng `setComposingText` (không UnderlineSpan) thay vì delete+commit lặp lại, giảm rủi ro dính/mất chữ trên Chrome/Zalo/WebView khi gõ nhanh.
- Tái sử dụng View gợi ý và Popup thay vì tạo mới liên tục.

---

## Cấu trúc dự án

```text
vnchflex/
├── app/src/main/java/com/vnchflex/vietkeyboard/
│   ├── ime/
│   │   ├── VietKeyboardService.kt      # Trái tim của bộ gõ (InputMethodService)
│   │   ├── KeyboardCanvasView.kt       # 1-Canvas 120FPS vẽ phím, rollover & vệt vuốt
│   │   ├── InputDecoder.kt             # Interface giải mã input
│   │   ├── VnchInputDecoder.kt         # Bộ giải mã Telex, Macro, Spatial & Song ngữ
│   │   ├── GlideDecoder.kt             # Thuật toán giải mã đường vuốt thành từ
│   │   ├── ClipboardStore.kt           # Lưu lịch sử clipboard (ghim/tự hết hạn)
│   │   └── ClipboardPanelController.kt # UI panel clipboard trong bàn phím
│   ├── engine/
│   │   ├── VietnameseEngine.kt         # Bộ xử lý Telex, bỏ dấu tự do, hậu kỳ
│   │   └── DiacriticUtils.kt           # Tiện ích chuẩn hóa & bỏ dấu tiếng Việt
│   ├── macro/
│   │   ├── Macro.kt                    # Data model cho Macro
│   │   ├── MacroStore.kt               # Lưu trữ & Import/Export JSON
│   │   └── MacroEngine.kt              # Engine khớp & bung từ viết tắt
│   ├── suggestion/
│   │   ├── SuggestionEngine.kt         # Unigram (~5.900 từ) + Bigram + Trigram
│   │   └── PersonalDictionaryStore.kt  # Lưu từ vựng cá nhân người dùng hay gõ
│   └── settings/
│       ├── KeyboardPreferences.kt      # Quản lý cấu hình (SharedPreferences)
│       └── SettingsActivity.kt         # Giao diện Cài đặt đầy đủ
├── docs/
│   ├── ARCHITECTURE.md                 # Giải thích kiến trúc chi tiết cho người mới
│   └── DEVELOPMENT_JOURNEY.md          # Tiến trình xây dựng & tối ưu bộ gõ
├── CHANGELOG.md                        # Lịch sử các phiên bản & thay đổi
└── generate_codebase.py                # Script xuất toàn bộ codebase ra codebase_dump.txt
```

---

## Hướng dẫn Build & Cài đặt

### Yêu cầu
- Android Studio hoặc Android SDK (Compile/Target SDK mới nhất)
- JDK 17

### Build từ dòng lệnh
```bash
./gradlew assembleDebug
```
File APK sẽ được tạo tại `app/build/outputs/apk/debug/app-debug.apk`.
Ngoài ra, mỗi lần push lên nhánh `main`, GitHub Actions sẽ tự động build và ký APK phát hành.

### Kích hoạt trên điện thoại Android
1. Cài đặt file APK vừa build.
2. Mở ứng dụng **vnchFlex** trên màn hình chính.
3. Bấm **Bật bàn phím trong Cài Đặt** và gạt sang phải để bật **vnchFlex**.
4. Chọn **vnchFlex** làm phương thức nhập mặc định.

### Chạy thử trên Android Emulator (x86_64)
Vì folder `app/src/main/jniLibs/x86_64/` của `vnchflex` được `.gitignore` bỏ qua để giữ repo gọn nhẹ, khi test trên máy ảo Intel/AMD (`x86_64`), bạn làm theo 3 bước sau:

1. **Biên dịch lõi Rust `vnchkey-jni` cho `x86_64`**:
   ```bash
   rustup target add x86_64-linux-android
   cd /path/to/vnchKey
   cargo ndk -t x86_64 -o /path/to/vnchflex/app/src/main/jniLibs build --release -p vnchkey-jni
   ```
2. **Đảm bảo `app/build.gradle.kts` có `"x86_64"` trong `abiFilters`** (`abiFilters += listOf("arm64-v8a", "x86_64")`), sau đó cài lên Emulator:
   ```bash
   ./gradlew installDebug
   ```
3. **Bật và chọn `vnchFlex` làm bàn phím mặc định**:
   ```bash
   adb shell ime enable com.vnchflex.vietkeyboard/.ime.VietKeyboardService
   adb shell ime set com.vnchflex.vietkeyboard/.ime.VietKeyboardService
   ```

---

## Giao diện (Screenshots)

| | | |
|---|---|---|
| ![vnchFlex 01](screenshots/vnchflex_01.png) | ![vnchFlex 02](screenshots/vnchflex_02.png) | ![vnchFlex 03](screenshots/vnchflex_03.png) |
| ![vnchFlex 04](screenshots/vnchflex_04.png) | ![vnchFlex 05](screenshots/vnchflex_05.png) | ![vnchFlex 06](screenshots/vnchflex_06.png) |
