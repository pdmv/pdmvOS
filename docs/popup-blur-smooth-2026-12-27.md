# Làm mịn kính menu và alert

## Thay đổi

- Bỏ lớp hạt phủ trên vật liệu popup (kind 3), gồm menu và alert. Lớp này trước đây dùng các điểm trắng/đen alpha 1–4 để che phân tầng màu, gây cảm giác nhám.
- Giữ Q8 RGB qua sáu lượt blur và bước nội suy bilinear bằng Rust. Texture được phóng 4 lần mỗi chiều từ ảnh chụp vùng ở 1/8 kích thước; chỉ lượng tử hóa một lần tại texture gần 1/2 độ phân giải giao diện. Sai số làm tròn nhỏ hơn một mức màu, thay vì phủ nhiễu tương phản lên bề mặt đã vẽ.
- Giữ radius, tint, độ phủ, glaze, viền, bố cục và chuyển động hiện có. Các loại vật liệu Dock, pill và toast giữ pipeline của chúng.
- Xử lý ảnh chi tiết trên material worker và cache kết quả. Khung đầu dùng ảnh vùng nhỏ sẵn có; kết quả worker thay thế được cả fallback đã xuất hiện. Không chạy bước nội suy texture lớn trong vòng hoạt ảnh UI.
- Alert dùng cùng worker; mỗi lần mở có epoch để ảnh từ alert cũ không ghi đè alert mới. Không recycle bitmap đã công bố cho HWUI.

## Kiểm tra

- `tools/validate.sh`: 42 kiểm tra Rust và các nhóm Java/Python đạt. Kiểm tra mới bao gồm màu phẳng, ảnh một hàng/cột, sai số/bias dải chuyển và đầu vào không hợp lệ.
- `smooth-popup` trên Sony BRAVIA 10.0.0.105: đạt. Gọi Rust/JNI thực giữ nguyên màu phẳng; menu nâng texture lên 644×444 cho vùng 1284×886; alert 320×204 cho vùng 640×406. Đóng/mở nhanh alert không kẹt trạng thái worker và không bị kết quả cũ ghi đè.
- `glass-banding`: đạt, popup có độ lệch do lớp hạt bằng 0; bốn nhóm vật liệu còn lại giữ dither ổn định.
- `rapid-sequence`: đạt, 6 vòng/204 sự kiện, không kẹt input và không giữ hoạt ảnh lúc nghỉ. Tổng frame p95 58,39 ms, draw p95 3,56 ms; lượt trước khi đổi blur là 57,39 ms và 4,26 ms. Đây là hai lượt đơn, không kết luận tăng tốc hay đạt 60 FPS.
- `sound-switch`: đạt bốn lần bật/tắt bằng remote, vị trí hiển thị khớp cấu hình, tắt có mute và mở lại vẫn đúng trạng thái.
- Ảnh TV: `smooth-settings.png`, `smooth-dialog.png` trong báo cáo `smooth-popup-20261227`.

Bằng chứng cục bộ: `.local/popup-blur-smooth-2026-12-27/`.

Bản cục bộ giữ số phiên bản 4.2.0; chưa commit hoặc phát hành.

Đã đưa launcher ra foreground sau kiểm thử; cấu hình gốc được runner khôi phục.
