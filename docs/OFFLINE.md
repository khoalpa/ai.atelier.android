# Tăng độ phân giải trên thiết bị

Mở ảnh trong Studio, chọn **Tăng độ phân giải** rồi chọn **1×, 1,5×, 2×, 2,5×, 3×, 4×, 6×, 8×** hoặc **Tùy chỉnh**. Mức mặc định là 3×. Ứng dụng ghi nhớ mức vừa chọn. Khi nhập kích thước tùy chỉnh bằng pixel, khóa tỷ lệ ảnh được bật mặc định. Màn hình hiển thị kích thước đầu vào, đầu ra và model được chọn.

Ứng dụng dùng **Real-ESRGAN x2plus** khi cả hai chiều đầu ra tối đa 2×, và **x4plus** cho các mức cao hơn. Mức 1× cải thiện chi tiết ở kích thước gốc. Với đầu ra lớn hơn 4×, ứng dụng chạy AI một lượt rồi nội suy tới kích thước đích. Mỗi model khoảng 67 MB. Chọn **Tải về** hoặc **Nhập tệp** ngay trong công cụ hoặc vào **Cài đặt → Quản lý model**. Sau khi model sẵn sàng, quá trình xử lý có thể chạy ở chế độ máy bay.

Ứng dụng đọc toàn bộ độ phân giải của ảnh sau chỉnh sửa, xử lý từng ô bằng ONNX Runtime trên CPU, giữ màu và alpha từ ảnh nguồn rồi ghi PNG theo dải. Ứng dụng kiểm tra kích thước đầu ra, bộ nhớ và dung lượng trống trước khi chạy. Có thể hủy giữa các ô, so sánh trước/sau và lưu kết quả thành bản nháp mới. Lịch sử lưu kích thước đầu ra để chọn lại khi chạy lại tác vụ.

[Model ONNX và giấy phép BSD 3-Clause](https://huggingface.co/SceneWorks/real-esrgan-onnx)

## Xóa vật thể với Big LaMa

Cài **Big LaMa FP32** từ **Quản lý model** hoặc ngay trong **Xóa vật thể**. Model khoảng 208 MB, được cài riêng từ nguồn tải đã ghim hoặc nhập tệp ONNX có cùng SHA-256. Sau đó có thể chạy ở chế độ máy bay.

Ứng dụng đưa vùng tô và phần nền quanh nó vào Big LaMa ở kích thước 512 × 512 px, giữ tỷ lệ vùng ảnh và ghép các pixel tái tạo vào đúng vùng tô. Màn so sánh ghi phương pháp thực tế và cho lưu kết quả cùng kích thước thành bản nháp mới.

Big LaMa dùng **Vùng cắt chuẩn** theo mặc định. Trong **Tùy chọn nâng cao**, dùng **Vùng cắt thích ứng** để thử vùng cắt ôm sát hơn với vật thể nhỏ. Chế độ thích ứng tính vùng cắt từ nét tô còn lại sau khi tẩy. Màn so sánh ghi phương pháp và thời gian xử lý. Để đối chiếu, dùng cùng bản nháp nguồn và vùng tô cho hai lượt rồi xem kết quả ở **100%**.

Tùy chọn **Phục hồi họa tiết** thử ghép chi tiết độ sáng từ nền còn nguyên vào bên trong vùng xóa sau Big LaMa. Có thể lấy mẫu tự động hoặc chọn một phần nền gần vùng xóa. Mẫu được giới hạn trong vùng ảnh Big LaMa đã đọc. Màn so sánh ghi thời gian của bước này và báo khi không ghép được chi tiết phù hợp.

Trong **Phục hồi họa tiết**, chọn **Mảng ảnh mẫu** hoặc **Real‑ESRGAN**. Cài model Real‑ESRGAN từ màn công cụ hoặc **Quản lý model**. Bản ONNX được ghim SHA-256, cài riêng và chạy ngoại tuyến. Ảnh qua model 4× được đưa về kích thước ban đầu trước khi trộn chi tiết vào vùng tô. [Nguồn bản ONNX và giấy phép BSD 3-Clause](https://huggingface.co/CoderViking/realesr-general-x4v3-onnx)

Với nền lặp theo hai chiều như khăn caro, thử **Tùy chọn nâng cao → Nối họa tiết**. Chọn một khung có vài ô nguyên vẹn gần vùng xóa, bên ngoài vùng tô. Ứng dụng kiểm tra khung ngay khi thả tay và chỉ bật nút **Xóa vật thể** khi mẫu hợp lệ. Khi xử lý, họa tiết chỉ được nối vào các phần nền do Big LaMa tái tạo có độ sáng tương đồng. Các phần còn lại giữ kết quả Big LaMa.

Nguồn model [Gumka LaMa ONNX](https://huggingface.co/gumka/lama-onnx) phân phối bản chuyển đổi của [Carve](https://huggingface.co/Carve/LaMa-ONNX) theo Apache-2.0.

Trong Studio và màn kết quả AI, chọn **100%** để xem một pixel ảnh trên một pixel màn hình. Kéo ảnh để đổi vùng xem. Khi chuyển trước/sau, ứng dụng giữ điểm neo tương đối. Trong Studio, kích thước hiển thị tại đây là kích thước ảnh nguồn và bản xem đã chỉnh sửa. Hộp thoại xuất ảnh sẽ báo nếu thiết bị cần giảm kích thước tệp xuất.

Trong **Hoạt động**, kết quả Inpainting theo mảng cũ vẫn mở được. **Chạy lại bằng Big LaMa** mở màn xem lại vùng tô trước khi tạo kết quả mới.
