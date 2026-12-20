## pdmvOS 4.2.0

- Tối ưu điều hướng nhanh, hiệu ứng focus, mở/về ứng dụng, artwork và bộ đệm; giữ bố cục và kiểu giao diện đã có.
- Nền kính dùng chung cho Dock, đồng hồ, cụm nút, toast, menu và hộp thoại; làm mềm viền và chống phân tầng màu. Menu/hộp thoại giữ mức che nền riêng.
- Cải thiện độ sắc nét và khử răng cưa của biểu tượng, giữ tỷ lệ ảnh ứng dụng và chuẩn bị ảnh chi tiết khi thiết bị đủ tài nguyên.
- AirPlay chọn profile theo panel và codec; video có thể đạt 4K trên thiết bị/nguồn phù hợp. HEVC được thử giải mã trước khi quảng bá, có fallback khi lỗi.
- Giữ AirPlay toàn màn hình khi toast hiện; nền toast lấy từ video. Cải thiện lịch xuất khung hình, flush âm thanh và tần số nguồn.
- Tích hợp Media3 1.11.1 cho video URL/HLS, hỗ trợ MPEG-TS và fMP4/CMAF, xử lý tua, retry và thay Surface trên worker.
- Giảm quét lại danh sách ứng dụng khi trở về Home liên tiếp, vẫn cập nhật theo sự kiện package và đối chiếu định kỳ. Giải phóng tài nguyên AirPlay khi Activity bị hủy.
- Đồng bộ công cụ build, kiểm tra release/lint và gói nguồn có khóa phụ thuộc; hỗ trợ Android 8+ và ba ABI ARM64/ARMv7/x86_64.

### Phạm vi AirPlay

Phản chiếu Mac, đồng bộ flash/beep và YouTube qua phản chiếu đã được thử trực tiếp trên Sony BRAVIA. Safari AirPlay video trực tiếp trên Mac hiện báo lỗi tạo phiên; chưa tuyên bố hỗ trợ đầy đủ mọi nguồn/chuẩn AirPlay. iOS, HDR/Atmos, multiroom và nội dung có bảo vệ chưa được nghiệm thu đầy đủ. Log âm thanh vẫn có underrun ở một số lần chuyển trạng thái; chưa có phép đo độ trễ đầu-cuối bằng đồng hồ/camera chung. Xem [kiểm thử và giới hạn](testing.md).
