# Toast dùng chung kiểu nền Dock

Nền toast dùng cùng màu pha, độ phủ frost và decoration của Dock hiện tại (bản đã giảm 10% độ đục và làm nhẹ viền đen). Kind toast vẫn giữ riêng để lấy ảnh cảnh thật phía sau, gồm cả tile/menu; decoration được ánh xạ sang kind Dock và dùng chung cache bitmap.

- Chung bộ lọc RGB, công thức độ phủ 0,873 ở Home / 0,90 ở App List, glaze, gradient, viền đen 64/255 và phản sáng của Dock.
- Blur capture toast từ radius 12 xuống 5 để gần mức frost Home của Dock; cả frame đầu và cập nhật worker dùng cùng hằng số. Giữ tọa độ capture và phần đệm hiện có.
- Giữ nguyên hình capsule, vị trí, chữ/icon, chuyển động hiện/ẩn và đổi độ rộng/nội dung.
- Giữ cache ba mảnh cho capsule đổi độ rộng. Kết quả capture vẫn được cập nhật theo cảnh, không thay bằng ảnh wallpaper khi có menu/tile phía sau.

Bằng chứng, APK và kiểm tra thiết bị tại `.local/toast-shared/`; báo cáo host tại `validate.log`. Kiểm thử thiết bị có kiểm tra toast và Dock thực sự dùng cùng bitmap decoration, kiểm tra cache khi đổi độ rộng và đối chiếu blur với cảnh hiển thị thực tế. Chưa commit/push/phát hành, không ghi đè APK `dist/`.

Kiểm tra cuối: `final-ui`, `toast-worker`, `interaction-caches` đều **PASS** trên Sony. Bộ kiểm tra host cũng PASS. Toast/Dock dùng chung bitmap decoration; sai khác alpha tối đa 1/255 khi ghép cache ba mảnh. Đã kiểm tra một tác vụ blur đang chờ, loại kết quả cũ sau trim và phục hồi renderer. APK SHA-256: `ff6bb73ed0d3aa84ffe9d8fed9d3f4dbd860aae58c8de2ae08c673bdebfe238e`; bàn giao và đối chiếu APK đang cài tại `.local/toast-shared/delivery.json`.
