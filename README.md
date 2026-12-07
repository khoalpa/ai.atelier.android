# AI Atelier Android

AI Atelier là ứng dụng chỉnh sửa ảnh trên Android. Studio lưu chỉnh sửa dưới dạng bản nháp. Các công cụ xử lý ảnh chạy ngay trên điện thoại, kể cả khi ngoại tuyến sau khi cài những model cần dùng.

## Tính năng

| Công cụ | Công việc |
| --- | --- |
| Studio | Nhập ảnh, cắt, xoay, lật, chỉnh sáng, tương phản và độ bão hòa. Hoàn tác, làm lại, so sánh và kiểm tra chi tiết ở mức 100%. |
| Tăng độ phân giải | Dùng Real-ESRGAN ở các mức 1×, 1,5×, 2×, 2,5×, 3×, 4×, 6×, 8× hoặc đặt kích thước theo pixel. |
| Xóa vật thể | Tô vùng cần xóa, tái tạo nền bằng Big LaMa và tùy chọn phục hồi hoặc nối họa tiết. |
| Làm rõ viền da | Dùng Real-ESRGAN trên thiết bị. Tô dọc đường viền cần làm rõ, chỉnh cường độ và so sánh trước/sau ngay trong Studio. |
| Thư viện và Hoạt động | Mở lại bản nháp hoặc kết quả, theo dõi tác vụ và chạy lại từ lịch sử khi có tùy chọn. Xuất hoặc chia sẻ JPEG/PNG. |

Xem [Hướng dẫn sử dụng](docs/USER-GUIDE.md) để bắt đầu và [Xử lý ảnh ngoại tuyến](docs/OFFLINE.md) để xem chi tiết về model và các tùy chọn tái tạo nền.

## Build trên Windows

Mở dự án bằng Android Studio với JDK 21 và Android SDK 36. Ứng dụng hỗ trợ Android 8.0 (API 26) trở lên.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

APK debug nằm tại `app/build/outputs/apk/debug/app-debug.apk`. APK chứa ONNX Runtime. Tải hoặc nhập riêng trọng số trên điện thoại qua **Cài đặt → Quản lý model**. Ứng dụng kiểm tra SHA-256 của tệp model khi cài.

- [GitHub Releases](https://github.com/khoalpa/ai.atelier.android/releases)
- [Nghiệm thu và ký APK beta](docs/M3.md)
