# Hướng dẫn sử dụng AI Atelier Android

## Nhập và chỉnh sửa ảnh

1. Mở **Studio**, chạm biểu tượng **Mở ảnh** rồi chọn ảnh trên điện thoại.
2. Chọn công cụ **Cắt**, **Xoay/Lật** hoặc **Màu**. Chạm dấu ✓ để áp dụng hoặc × để hủy. Dùng các biểu tượng **Hoàn tác** và **Làm lại** để duyệt các bước đã áp dụng.
3. Trong **Màu**, chọn **Chỉnh theo vùng**, tô phần cần chỉnh và chạm **Xác nhận vùng**. Chỉnh thông số màu rồi chạm **Áp dụng**.
4. Dùng nút so sánh để xem ảnh gốc và ảnh đã chỉnh. Chọn **100%** để kiểm tra theo pixel và kéo ảnh đến vùng cần xem. Có thể mở ảnh toàn màn hình để kiểm tra chi tiết.

Vào **Thư viện** để mở lại bản nháp hoặc ảnh trong tab **Kết quả**.

## Tăng độ phân giải

1. Trong Studio, chọn **Tăng độ phân giải**.
2. Chọn **1×, 1,5×, 2×, 2,5×, 3×, 4×, 6×, 8×** hoặc **Tùy chỉnh**. Mức 1× giữ kích thước gốc. Ở chế độ tùy chỉnh, nhập chiều rộng hoặc chiều cao theo pixel và dùng khóa tỷ lệ để giữ tỷ lệ ảnh.
3. Kiểm tra kích thước đầu vào, kích thước đầu ra và model hiển thị. Nếu thiếu model, dùng **Tải về** hoặc **Nhập tệp**.
4. Chạy tác vụ, xem kết quả trước/sau ở **100%** rồi lưu thành bản nháp mới hoặc xuất ảnh.

## Mở rộng ảnh

1. Trong Studio, chọn **Mở rộng ảnh**. Kéo các điểm ở bốn cạnh khung hoặc chọn một cạnh rồi nhập số px hay phần trăm theo chiều tương ứng của ảnh gốc. Vùng caro cho biết phần nền sẽ được tạo.
2. Chọn **Tự do**, **1:1**, **4:5**, **16:9** hoặc **9:16**. Tỷ lệ định sẵn mở rộng đối xứng theo mặc định. Bật **Dồn về cạnh đã chọn** nếu muốn thêm nền về phía đó và cạnh phù hợp với chiều cần mở rộng.
3. Cài **Big LaMa** nếu cần, rồi chạm **Tạo vùng mở rộng**. Model xử lý trên điện thoại. Ứng dụng ghép lại vùng ảnh gốc ở độ phân giải đầy đủ.
4. Dùng **So sánh** và mức **100%** để kiểm tra mép nối. Chỉnh lại khung rồi tạo tiếp nếu cần, hoặc chạm **Áp dụng** khi đã hài lòng.

## Xóa vật thể và tái tạo nền

1. Trong Studio, mở **Xóa vật thể** và dùng cọ tô kín vật thể. Dùng tẩy để sửa vùng tô, rồi chạm **Xác nhận vùng**. Chạm **Dùng lại vùng vừa chọn** nếu muốn nạp vùng đã lưu trên cùng ảnh.
2. Cài **Big LaMa** nếu cần rồi chạy tác vụ. Dùng **Vùng cắt chuẩn** cho lượt đầu. Với vật thể nhỏ, có thể thử **Vùng cắt thích ứng** trong **Tùy chọn nâng cao**.
3. Để phục hồi chi tiết nền trong lúc xóa, mở **Phục hồi họa tiết** ngay từ Studio hoặc bật tùy chọn này trong **Xóa vật thể**. Với nền lặp đều như khăn caro, có thể thử **Nối họa tiết** bằng cách chọn một vùng mẫu nguyên vẹn ngoài vùng tô.
4. Kiểm tra phần nền và mép vùng xóa trong màn so sánh. Lưu kết quả thành bản nháp mới khi đạt yêu cầu.

Xem [chi tiết về model và cách chọn mẫu nền](OFFLINE.md#xóa-vật-thể-với-big-lama).

## Làm rõ viền da

1. Chọn **Làm rõ viền da** trong Studio. Tải hoặc nhập model **Real-ESRGAN** nếu ứng dụng yêu cầu. Tô dọc đường viền cần làm rõ và dùng tẩy để sửa chỗ tô quá tay.
2. Điều chỉnh **Cường độ** và chuyển **Trước/Sau** để đánh giá ở mức **100%**.
3. Chạm ✓ để áp dụng vào bản nháp. Có thể hoàn tác từ Studio.

## Theo dõi tác vụ và xuất ảnh

- Mở **Hoạt động** để xem tiến độ và trạng thái. Với tác vụ đang chạy, dùng × nếu muốn hủy. Sau khi hoàn tất, dùng biểu tượng so sánh để mở kết quả hoặc biểu tượng chạy lại khi có.
- Từ Studio hoặc màn kết quả, chạm **Xuất ảnh**. Chọn **JPEG** và mức chất lượng, hoặc **PNG** khi cần giữ vùng trong suốt. Hộp thoại mặc định chọn **Kích thước đầy đủ** và hiển thị số pixel của ảnh sau chỉnh sửa. Khi có tùy chọn **Giảm kích thước**, chạm vào để xem kích thước nhỏ hơn trước khi lưu hoặc chia sẻ.
- Chọn **Lưu ảnh** để lưu tệp hoặc **Chia sẻ** để gửi sang ứng dụng khác.

## Cài đặt và cập nhật

- **Giao diện** có chủ đề **Sáng**, **Tối** và **Theo hệ thống**. Trong **Ngôn ngữ**, chọn **Tiếng Việt** hoặc **English**.
- **Quản lý model** cho phép tải model qua mạng hoặc nhập tệp tương ứng từ điện thoại. Sau khi model sẵn sàng, có thể xử lý ảnh trong chế độ máy bay.
- **Thông tin ứng dụng → Cập nhật ứng dụng** mở màn kiểm tra bản mới trên GitHub Releases. Khi có bản phù hợp, chọn **Tải và cài đặt**. Nếu Android yêu cầu cho phép AI Atelier cài ứng dụng, cấp quyền trong màn cài đặt Android, quay lại rồi chạm **Cài đặt**.
