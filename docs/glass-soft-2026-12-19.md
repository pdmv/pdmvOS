# Chỉnh nền trong hơn và giảm viền tối

Điều chỉnh tiếp theo phản hồi nền quá đặc/viền tối quá rõ, trên bản glass trước. Giữ nguyên contour, kích thước, vị trí, shadow, chữ/icon và thông số chuyển động của Dock, đồng hồ, cụm nút.

Trong `GlassMaterial.java`, chỉ thay công thức vật liệu kind 0/2:

- Alpha lớp frost từ 0,97 xuống **0,62**; khoảng 38% cảnh gốc tiếp tục truyền qua trước khi phủ ánh sáng nhẹ. Khi chuyển giữa hai mức blur, bù phép ghép source-over để tổng alpha frost luôn là 0,62 thay vì giảm ở giữa chuyển động.
- Biến đổi RGB từ `0,88 × kênh + 12` thành **`0,97 × kênh + 3`**, giữ gần màu và độ tương phản tự nhiên của wallpaper.
- Viền tối từ 88/255 xuống **12/255**, nét từ 0,95 xuống 0,75 logical pixel; phản sáng lip còn 65% cường độ cũ.
- Gradient phủ trên nền giảm từ alpha 18/4/8 xuống **6/2/2**, làm nhẹ cả lớp trắng và lớp tối. Không đổi công thức riêng của menu, toast, hộp thoại hay nút tròn bên trong.

Đã xem ảnh Home thực trên Sony BRAVIA: chi tiết cảnh phía sau Dock truyền qua rõ hơn, đồng hồ/cụm nút hòa với màu trời và viền tối không còn thành đường bao rõ như trước. Ảnh trước: `.local/glass-soft/before/sony-home.png`; ảnh kiểm tra cùng trạng thái: `.local/glass-soft/glass-soft-visual-compare/before-home.png`.

APK, ảnh, báo cáo thiết bị và bàn giao nằm trong `.local/glass-soft/`. Không thay APK phát hành trong `dist/`; chưa commit/push/phát hành.

## Kiểm tra và bàn giao

- Sony BRAVIA 4K GB ATV3: `visual-compare`, `interaction-caches`, `final-ui`, `rim-regression` đều **PASS**. Đã xem ảnh chụp thật; kiểm tra đổi độ rộng, đảo chiều menu, kéo giãn capsule/squircle, điểm cuối Dock và backdrop popup.
- Dock, thứ tự App List và chế độ AirPlay trước/sau thử giống nhau (`preferences-check.json`).
- APK cuối: `.local/glass-soft/final/pdmvOS.apk`, SHA-256 `48e23c0b8b250bda469220da6ebc01ce2876430e7f89f37e88d44ed0c32e191f`.
- `delivery.json` đối chiếu mã băm APK đang cài và trạng thái Home; `final/sony-home.png` là ảnh bàn giao. Dữ liệu QA riêng của lượt này được sao lưu và đối chiếu từng file trước khi dọn khỏi TV.
