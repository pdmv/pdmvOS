# Chuyển động vật lý cho pdmvOS

## Thay đổi

- Giữ nguyên thiết kế kính đã khôi phục, bố cục, font, tính năng và màu.
- Vệt focus menu dùng dao động tử bậc hai Rust thay cho nội suy exponential rồi đặt velocity=0 ở mọi frame. Đổi hướng giữ cả vị trí và vận tốc tức thời.
- Settings và danh sách ẩn mở/thu về vị trí nút cài đặt. Chuyển giữa các menu này morph chiều cao và nội dung trên cùng bề mặt, không đặt lại reveal về 0.
- `SurfaceMotion` dùng pose từ Rust cho panel nổi và alert: chỉ opacity bị giới hạn 0–1; phần hình học giữ độ vượt nhẹ qua cân bằng và strain theo vận tốc. Tại nghỉ pose chính xác y=0, scale=1.
- Menu đóng giữ chữ gắn trên bề mặt đến cuối chuyển động. Nhấn nhanh truyền xung vận tốc cho spring thay vì nhảy value lên 0,68. Nút và tile có thể đi qua giá trị press âm nhẹ để hiển thị hồi lực.
- Nút alert giữ chỉ số nút vừa nhấn qua giai đoạn thả, không cắt rebound ngay khi KEY_UP.
- Hiệu chỉnh focus, header, press release, toast và alert theo khối lượng/cự ly khác nhau. Drawer/scroll vẫn ưu tiên chuyển động có giảm chấn để tránh hàng ứng dụng va vào Dock.

## Mô hình và hiệu năng

Dùng nghiệm giải tích sẵn có của dao động tử tắt dần, không thêm vòng mô phỏng Euler hoặc xử lý bitmap theo frame. `aim` thay đích/lực, không xóa vận tốc. Geometry pose không cấp phát mỗi frame và memoize theo p/v; chỉ thêm biến đổi Canvas đơn giản, không thay vật liệu kính.

Độ nảy được giới hạn; không dùng dao động vô hạn lúc nghỉ. Kết quả số học được kiểm tra ở 30/60/120 Hz, stall frame, đổi hướng và trạng thái nghỉ. Đây là mô hình chuyển động UI, không phải mô phỏng vật liệu liên tục.

## Kiểm tra

- `tools/validate.sh`: Rust và Java kiểm tra overshoot, resting pose, không teleport khi đảo chiều, press rebound, tính hữu hạn và hồi về nghỉ.
- Mode thiết bị `physical-motion`: đo peak thực của menu/dialog/toast, kiểm tra velocity focus, mở lại khi đang đóng và xung nhấn không nhảy vị trí.
- Các mode `rapid-sequence`, `sound-switch` và `launcher-customization` dùng kiểm tra hồi quy thao tác, trạng thái và giao diện thực trên TV.

## Kết quả trên Sony BRAVIA 10.0.0.105

- Bộ kiểm tra cục bộ đạt 40 bài Rust cùng các kiểm tra Java/Python, gồm `CheckPhysicalSurfaces` mới.
- `physical-motion`: đạt. Peak tiến độ spring thực: menu ~1,034; dialog ~1,037; toast ~1,038. Đây là peak của tiến độ, không phải phần trăm phóng to toàn bộ panel.
- `rapid-sequence`, 6 vòng/204 sự kiện: đạt. Tổng frame p95 57,39 ms, draw p95 4,26 ms, callback interval p95 33,32 ms; không xem là đã đạt 60 FPS. Bài đo không quay màn hình.
- `sound-switch` và `launcher-customization`: đạt trên bộ chuyển động mới, gồm ẩn/hiện/cảnh báo, icon nhỏ, giữ thứ tự và bật/tắt âm thanh.
- Định dạng giờ cập nhật accessory trong cùng menu, không dựng lại bề mặt hoặc đặt lại focus spring.
- Nhấn/thả alert giữ chủ sở hữu nút cho cả remote và touch; đổi focus trong lúc giữ OK không được xác nhận một nút khác với nút bắt đầu nhấn.
- Chưa commit/phát hành; bản thử được cài trực tiếp để nghiệm thu cảm nhận chuyển động.

Lượt cuối trên APK đã cài: `physical-motion` đạt cả kiểm tra đổi giờ không dựng lại menu và nhả OK không kích hoạt nút khác; `sound-switch` đạt. Đã đưa launcher ra foreground, giữ cấu hình gốc sau thử nghiệm. Có bản quay thử menu/alert từ TV.
