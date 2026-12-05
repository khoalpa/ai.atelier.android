# AI Atelier Android

Studio ảnh chạy hoàn toàn trên Android. Có thể nhập và mở lại bản nháp, cắt, xoay, lật, chỉnh màu, hoàn tác, so sánh và xuất JPEG/PNG. Chọn **Cải thiện → Tăng độ phân giải 3×** để chạy model ESPCN ngay trên điện thoại. Kết quả lưu thành bản nháp mới.

Mở dự án bằng Android Studio với JDK 21 và Android SDK 36. Android hỗ trợ từ API 26. Lượt build đầu tải dependency và model ONNX kèm kiểm tra SHA-256. APK cài đặt đã chứa model và xử lý ảnh ngoại tuyến.

- [Cải thiện ảnh ngoại tuyến](docs/OFFLINE.md)
- [Nghiệm thu và ký APK beta](docs/M3.md)
