## pdmvOS 4.3.0

- Thêm cài đặt riêng cho pdmvOS: switch âm thanh thao tác, định dạng giờ và quản lý ứng dụng ẩn.
- Bổ sung xác nhận trước thao tác ẩn, hiện và gỡ ứng dụng; nút destructive dùng màu đỏ, icon ứng dụng nhỏ được bo góc.
- Làm mịn kính menu/hộp thoại, bỏ lớp hạt nhám; blur Rust giữ độ chính xác màu đến texture đầu ra.
- Chuyển động lò xo giữ quán tính khi đảo chiều; tinh chỉnh focus, nhấn/thả, menu, hộp thoại và toast. Giữ phong cách giao diện hiện tại.
- Tối ưu nhịp frame theo màn hình, ưu tiên tần số quét cao cùng tỷ lệ; spinner chạy theo VSYNC. Cache hệ số lò xo Rust không thay kết quả chuyển động.
- Giới hạn node ngoài màn hình, giải phóng bản ghi capture tạm và chống dựng lại liên tục bộ texture sau áp lực bộ nhớ. Tái sử dụng ảnh còn sống, chỉ dựng lại khi ổn định và đủ tài nguyên.
- Sửa quyền sở hữu thao tác chạm: hủy, kéo sang mục khác hoặc thay bề mặt không kích hoạt nhầm khi nhả tay.
- Cải thiện phục hồi HLS khi rời live window bằng vị trí live mặc định.
- Bổ sung bộ nghiệm thu 19 lượt: hai seed/108 vòng, 3.832 sự kiện với 240 mục giả lập; kiểm tra vòng đời, input, cache, kính và thu hồi bộ nhớ. Các mô hình chuyển động được thử ở 24–360 Hz.

### Phạm vi kiểm chứng

Bản phát triển đã qua 19/19 lượt trên Sony BRAVIA Android 9, 1080p/60 Hz. Chưa nghiệm thu phần cứng 120/144 Hz; drawer trong bài đảo chiều liên tục vẫn có interval p95 khoảng 33 ms. Không tuyên bố luôn đạt 60 FPS hoặc hỗ trợ mọi nguồn AirPlay. Xem [báo cáo độ mượt](fluidity-2026-12-27.md) và [giới hạn AirPlay](testing.md).
