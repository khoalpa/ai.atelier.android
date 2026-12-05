# AI Atelier cho Android

Kế hoạch xây dựng · 05/12/2026

AI Atelier Android là studio chỉnh ảnh trên điện thoại. Người dùng có thể nhập, chỉnh và xuất ảnh ngoại tuyến. Khi ghép nối với AI Atelier trên Windows, họ có thể gửi tác vụ AI, theo dõi tiến độ, so sánh kết quả và lưu phương án đã chọn. Bản phát hành đầu tiên đi theo mô hình này để tận dụng các pipeline AI đã có trên máy Windows.

## Nền tảng Android

Mở thư mục dự án trong Android Studio với JDK 21 và Android SDK 36. Chạy kiểm tra trên Windows bằng `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`.

Xem [cấu hình và biên bản M0](docs/M0.md) và [Studio ngoại tuyến M1](docs/M1.md). Xem [kết nối Windows và tác vụ AI M2](docs/M2.md) và [nghiệm thu beta M3](docs/M3.md).

## Nguồn tham chiếu

Kế hoạch tham chiếu [AI Atelier Windows 3.0.0](https://github.com/khoalpa/ai.atelier/tree/f27c665) tại commit `f27c665` của bản sao ở `D:\project\ai.atelier`. Luồng Studio hiện tại là chọn ảnh → chọn công cụ → tạo phương án → so sánh → xuất. `packages/editor-core` là tham chiếu cho mô hình tài liệu và xuất ảnh, `packages/contracts` cho loại và trạng thái tác vụ, `apps/local-api` cho thư viện và hàng đợi bền vững, `services/ai` cho pipeline và quản lý GPU. Mọi thay đổi phía Windows được thực hiện trong kho Windows và kiểm thử tương thích với giao diện desktop.

## Phạm vi phát hành

| Luồng | MVP | Sau MVP |
| --- | --- | --- |
| Thư viện | Nhập ảnh, ảnh gần đây, bản nháp, lưu và chia sẻ ảnh đã xuất | Album, lọc và tìm kiếm |
| Studio | Cắt, xoay, lật, sáng/tương phản/bão hòa, hoàn tác/làm lại. So sánh ảnh gốc và ảnh chỉnh | Lớp chữ/logo, trình vẽ mask, mở rộng ảnh và xóa vật thể |
| AI | Cải thiện ảnh bằng một tác vụ Windows, hiển thị tiến độ và lỗi, yêu cầu hủy, tải lại kết quả, so sánh và áp dụng phương án | Tạo ảnh từ prompt, tác vụ theo lô, chỉnh chân dung, trang điểm, thay trang phục |
| Cài đặt | Ghép nối/ngắt ghép nối, trạng thái kết nối và model sẵn sàng, dung lượng cache, Anh/Việt và Sáng/Tối/Hệ thống | Thư viện preset, đồng bộ có chọn lọc, thử nghiệm model nhỏ chạy trên thiết bị |

Màn **Thư viện** mở thẳng vào ảnh gần đây và nút **Nhập ảnh**. **Studio** dành phần lớn màn hình cho ảnh, đưa công cụ và nút xuất xuống vùng dễ chạm. **Tác vụ** cho biết ảnh nào đang gửi, chờ, chạy, đã xong hoặc cần xử lý. Ảnh AI trở thành một phiên bản mới sau khi người dùng bấm **Áp dụng**. Ảnh gốc luôn được lưu riêng.

## Kiến trúc đề xuất

- Android dùng Kotlin, Jetpack Compose, ViewModel/StateFlow và coroutines. Bắt đầu với một mô-đun ứng dụng chia gói theo tính năng và tách lớp xử lý ảnh, đồng bộ, lưu trữ để kiểm thử độc lập. Chốt bộ SDK, Gradle và JDK ở M0 theo khả năng tương thích của công cụ và kênh phân phối.
- Dùng Photo Picker để chọn ảnh, sao chép đầu vào vào kho riêng để mở lại bản nháp sau khi ứng dụng khởi động lại. Dùng Room lưu metadata, công thức chỉnh ảnh, trạng thái đồng bộ và mã tác vụ. Lưu thumbnail trong cache, đọc ảnh xem trước ở kích thước phù hợp, giữ độ phân giải nguồn khi xuất trong giới hạn thiết bị. Hỗ trợ JPEG và PNG trong MVP, xuất qua MediaStore và chia sẻ qua giao diện hệ thống. Loại bỏ GPS khỏi metadata ảnh xuất theo mặc định.
- Android trao đổi với một cầu nối Windows bật theo yêu cầu, giới hạn trong mạng nội bộ. API desktop hiện buộc loopback `127.0.0.1` và kiểm tra Host. Giữ thiết kế đó cho API desktop, đồng thời bổ sung giao diện mobile có TLS, ghép nối QR dùng một lần có xác nhận tại Windows, xác thực thiết bị, thu hồi phiên và phân quyền theo tác vụ. QR xác minh danh tính máy chủ trong quá trình ghép nối. Máy chủ kiểm tra kích thước và định dạng ảnh, giới hạn tần suất/hàng đợi và chỉ cung cấp tài nguyên thuộc thiết bị đã ghép nối. Android bảo vệ thông tin xác thực bằng Android Keystore. Người dùng xác nhận trước khi gửi ảnh sang máy tính.
- Cầu nối cung cấp API mobile có phiên bản cho kiểm tra năng lực, nhập ảnh, gửi/hủy/đọc trạng thái tác vụ và tải kết quả. Dịch các yêu cầu sang dịch vụ thư viện và hàng đợi hiện có. Các điểm tham chiếu như `/api/health`, `/api/library-assets` và `/api/jobs` thuộc API desktop. Dùng chung ngữ nghĩa tác vụ từ `packages/contracts` qua đặc tả API và dữ liệu kiểm thử đã khử thông tin cá nhân.
- Ghi yêu cầu vào bộ nhớ bền vững trước khi gửi. Dùng khóa chống tạo trùng theo thiết bị/yêu cầu khi gửi lại sau timeout. Windows giữ trạng thái AI chính, Android lưu bản sao để phục hồi khi mở lại. Mất Wi-Fi được thể hiện là mất kết nối và đối soát khi nối lại. Hủy tác vụ đang chạy phụ thuộc khả năng của pipeline; chỉ báo đã hủy khi Windows xác nhận. WorkManager xử lý các lượt đồng bộ có thể trì hoãn và tiếp tục đồng bộ khi đủ điều kiện mạng.

## Lộ trình

Ước tính 5–7 tuần cho một người triển khai, tính từ khi có máy Windows chạy được workflow cải thiện ảnh và thiết bị Android để nghiệm thu.

| Mốc | Thời lượng | Kết quả để chuyển mốc |
| --- | --- | --- |
| M0 · Chốt nền tảng | 2–3 ngày | Khởi tạo dự án Android và CI build/lint/unit test. Chốt package ID, SDK và ma trận thiết bị. Chạy một ảnh mẫu qua workflow Windows, kiểm tra dữ liệu đầu vào/đầu ra và khả năng hủy. |
| M1 · Studio ngoại tuyến | 1–2 tuần | Hoàn thành nhập, chỉnh, lưu bản nháp, so sánh và xuất. Kiểm tra ảnh xoay EXIF, PNG trong suốt, ảnh lớn và khôi phục sau khi tiến trình bị hệ thống dừng. |
| M2 · Cầu nối và AI | 2 tuần | Ghép nối qua Wi-Fi, kiểm tra model, gửi ảnh, theo dõi, hủy và nhận kết quả. Dùng mock trong CI, kiểm tra một lượt cải thiện ảnh với model thật và xác minh mất mạng/gửi lại. |
| M3 · Nghiệm thu và beta | 1–2 tuần | Nghiệm thu Anh/Việt, chủ đề, quyền truy cập, dung lượng và hiệu năng trên máy thật. Ký và phát hành APK beta qua GitHub Releases sau khi đạt tiêu chí. Xem xét AAB/Google Play sau beta. |

## Tiêu chí nghiệm thu beta

- Trong chế độ máy bay, nhập ảnh có sẵn trên thiết bị, chỉnh sửa, đóng/mở ứng dụng, tiếp tục bản nháp và xuất JPEG/PNG đúng chiều và kích thước đã chọn. Ảnh nguồn giữ nguyên.
- Trên Redmi Turbo 4 Pro và một máy cấu hình thấp hơn hoặc emulator giới hạn RAM, thực hiện trọn luồng với ảnh 12 MP. Dùng ảnh 48 MP để xác minh ứng dụng giảm kích thước có thông báo hoặc báo giới hạn rõ ràng khi thiếu bộ nhớ/dung lượng. Ghi thời gian và mức dùng bộ nhớ thực đo trước khi chốt ngưỡng beta.
- Khi Windows và Android cùng mạng, ghép nối và hoàn thành một tác vụ bằng model thật. Kiểm tra mất Wi-Fi trong lúc gửi/chạy, khởi động lại Android, yêu cầu hủy và tải lại kết quả. Mỗi yêu cầu gửi lại giữ đúng một mã tác vụ.
- Thiết bị chưa ghép nối hoặc đã bị thu hồi bị từ chối. Kiểm tra ảnh hỏng, ảnh vượt giới hạn, model thiếu và Windows ngừng hoạt động. Lỗi cho biết cách tiếp tục và giữ bản nháp.
- CI đạt build, lint, unit test và kiểm thử hợp đồng mobile. APK beta được cài thử trên thiết bị thật. Kho mã chỉ dùng ảnh kiểm thử có quyền phân phối và dữ liệu mẫu, giữ model, khóa ký APK và ảnh người dùng ngoài Git.

## Rủi ro cần xử lý sớm

| Rủi ro | Cách kiểm chứng |
| --- | --- |
| Windows firewall hoặc Wi-Fi chặn thiết bị liên lạc | Thử ghép nối trên mạng nhà và trên mạng có cô lập thiết bị. Hiển thị chẩn đoán kết nối và cho phép ghép nối lại khi địa chỉ máy đổi. |
| Pipeline/GPU hoặc model khác nhau giữa các máy Windows | Trả về trạng thái model và năng lực theo từng máy. Chọn một model chuẩn ở M0, lưu fixture và đo thời gian bằng ảnh mẫu cố định. |
| API Windows thay đổi khi phát triển đồng thời | Chốt hợp đồng mobile có phiên bản và fixture cho từng trạng thái. Kiểm thử tương thích với bản Windows mục tiêu trước beta. |
| Bộ nhớ và dung lượng trên Android | Tách thumbnail, preview và ảnh xuất, đặt giới hạn giải mã, đo trên máy thật và kiểm tra dọn cache mà vẫn giữ bản nháp. |
