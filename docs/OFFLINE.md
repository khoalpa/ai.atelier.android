# Cải thiện ảnh trên thiết bị

Mở bản nháp → **Cải thiện** → **Tăng độ phân giải 3×**. Ứng dụng hiển thị tiến độ theo vùng ảnh và cho phép hủy giữa hai vùng. Khi hoàn tất, chuyển qua lại ảnh trước/sau và lưu kết quả thành bản nháp mới trong Thư viện. Bản nháp gốc giữ nguyên.

ESPCN (Super Resolution opset 10) được đóng gói trong APK. ONNX Runtime dùng CPU để tăng độ phân giải kênh độ sáng. Các kênh màu và alpha được nội suy. Ảnh đầu vào lớn được lấy mẫu xuống tối đa khoảng 1 MP theo bộ nhớ thiết bị, rồi mới tăng 3× so với kích thước xử lý. Màn kết quả hiển thị độ phân giải thực tế. Ứng dụng không khai báo quyền Internet.

Model do ONNX Model Zoo phân phối theo Apache-2.0. Giấy phép có trong assets của APK. [Model và giấy phép](https://huggingface.co/onnxmodelzoo/super-resolution-10)
