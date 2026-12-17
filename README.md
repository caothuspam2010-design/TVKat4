# TVKat4 v1.5.0 - Ứng Dụng Xem Truyền Hình Cho Android TV 4.4+ (KitKat)

**TVKat4** là ứng dụng xem truyền hình Việt Nam trực tuyến tối ưu hóa đặc biệt cho các thiết bị **Android TV Box chạy Android 4.4 (KitKat - API 19)** trở lên, đồng thời tận dụng đầy đủ chất lượng HD/FHD và tính năng hiện đại trên các Android TV / Google TV đời mới.

---

## 🚀 Tính năng nổi bật (v1.5.0)

### 1. Tương thích tối đa Android 4.4 KitKat & tối ưu TV Box đời mới
- **AndroidX Media3 `1.3.1` (`minSdk 19`)**: Hỗ trợ HLS, DASH, RTSP, tự động **Audio Focus** (tự giảm/tạm dừng khi có âm thanh hệ thống khác), xử lý `BEHIND_LIVE_WINDOW`.
- **TLS thông minh theo API (`TLSSocketFactory`)**: Tự động bật TLS 1.2 + SNI trên Android 4.4–6.0 để chạy mượt các nguồn HTTPS hiện đại, trong khi Android 7.0+ sử dụng kiểm tra chứng chỉ hệ thống chuẩn (có công tắc bật tương thích cũ trong Cài đặt).
- **Cấu hình tự động theo phần cứng (`DeviceProfile`)**: Box RAM 1 GB / KitKat mặc định giữ mức `720p@30fps` và đệm `12 MB` để không tràn RAM; TV Box đời mới mở khóa `1080p/60fps`.
- **ClearKey DRM phần mềm (`ClearKeySoftwareDecryptor`)**: Hỗ trợ giải mã CENC (`AES-CTR` và `AES-CBC`) ngay cả trên Android 4.4–7.x không có Framework ClearKey.

### 2. Giao diện TV Hiện đại & Điều khiển Remote D-pad
- **Drawer 2 cột (Danh mục ↔ Kênh)**:
  - Cột trái lọc nhanh: `★ Yêu thích`, `🕒 Gần đây`, `📺 Tất cả`, và các nhóm kênh (`VTV`, `HTV`, `VTVcab`, `SCTV`, `Thể thao`, `Địa phương`...).
  - Cột phải hiển thị số kênh, **Logo kênh (Glide)**, trạng thái `ĐANG PHÁT` và dấu sao yêu thích.
  - **Tìm kiếm nhanh không dấu**: Gõ `vinh long` ra `THVL1 - Vĩnh Long`, hoặc nhập trực tiếp số kênh.
- **Lịch phát sóng (EPG XMLTV)**: Tự động tải `url-tvg` dạng streaming tiết kiệm RAM, hiển thị chương trình **Đang phát / Tiếp theo** ngay trên thanh OSD.
- **Thanh OSD & Chuyển nguồn thủ công**:
  - Có đầy đủ nút điều khiển D-pad và cảm ứng: `Danh Sách`, `Trước`, `Sau`, `📡 Nguồn` (chọn tay Luồng chính / Dự phòng), `Tỷ lệ`, `★ Yêu thích`, `🔄 Cập nhật`, `📋 Nhật ký lỗi`, `⚙ Cài đặt`.
- **Cài đặt linh hoạt (`SettingsActivity`)**:
  - Thêm/chuyển đổi nguồn **M3U / M3U8 tùy chỉnh**.
  - Chọn chất lượng tối đa (`Auto / 1080p / 720p / 480p`), chế độ render (`TextureView / SurfaceView`), thời gian chờ chuyển luồng dự phòng (`10s / 15s / 20s`).
- **Nhật ký lỗi (`ErrorLogActivity`) & Cập nhật qua GitHub (`AppUpdateManager`)**:
  - Tự ghi lại lỗi phát kênh, lỗi mạng/M3U và lỗi văng app để xem/sao chép trực tiếp trên TV.
  - Nút **🔄 Cập nhật** cho phép đồng bộ nhanh danh sách kênh/EPG hoặc kiểm tra, tải và cài bản APK mới nhất trực tiếp từ **GitHub Releases**.

---

## 🎮 Hướng dẫn phím tắt Remote TV
- `OK` / `Enter` / `◄`: Mở ngăn kéo 2 cột Danh sách kênh; khi đang ở danh sách kênh bấm `◄` để qua cột Nhóm, bấm `►` để quay lại cột Kênh.
- `▲` / `▼` / `CH+` / `CH-`: Chuyển kênh nhanh (có debounce).
- `►`: Đổi tỷ lệ khung hình (`Fit`, `Fill`, `Zoom`, `4:3`).
- `Phím số 0–9`: Nhập số kênh trực tiếp.
- `MENU`: Mở/focus vào thanh điều khiển OSD (khi OSD đang hiện) hoặc đổi tỷ lệ khung hình.
- `INFO`: Mở nhanh màn hình **Nhật ký lỗi**.
- `BACK`: Hủy nhập số / Đóng Drawer hoặc OSD / Hộp thoại thoát app.

---

## 📦 Build APK & Phát hành tự động lên GitHub

1. **Build trên máy chính (yêu cầu JDK 17 cho AGP `8.4.0`)**:
   ```bash
   ./gradlew testDebugUnitTest assembleDebug assembleRelease
   ```
   *(Kiểm tra `local.properties` trỏ đúng `sdk.dir` trên máy của bạn.)*

2. **Đưa lên GitHub để App tự nhận nâng cấp (OTA)**:
   - Dự án đã có sẵn GitHub Actions workflow tại [.github/workflows/android-release.yml](file:///d:/LAP%20TRINH%20APP%201/TVKat4/.github/workflows/android-release.yml).
   - Khi đẩy code lên GitHub và gắn tag phiên bản (ví dụ `git tag v1.5.0 && git push origin v1.5.0`), GitHub Actions sẽ tự chạy unit test, build file `TVKat4-v1.5.0-release.apk` và đăng lên mục **GitHub Releases**.
   - Trong app TVKat4, vào **🔄 Cập nhật → 🔗 Cấu hình kho GitHub** và nhập `owner/repo` của bạn (hoặc đặt sẵn vào `DEFAULT_UPDATE_REPO` trong `app/build.gradle`) để người dùng bấm **Cập nhật** nâng cấp trực tiếp trên TV.
