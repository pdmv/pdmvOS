# Nền glass: tăng nhẹ độ mờ, giữ màu và viền nhẹ

Điều chỉnh tiếp bản `glass-soft` theo phản hồi nền hơi quá trong:

- Dock, đồng hồ và nền cụm nút dùng frost có sẵn mức 2 (radius nguồn 6 thay vì 5 ở Home), alpha **0,70** thay vì 0,62. Tăng nhẹ mức làm mềm cảnh phía sau; còn 30% cảnh gốc truyền qua trước lớp ánh sáng nhẹ.
- Giữ nguyên RGB `0,97 × kênh + 3`, gradient 6/2/2, viền tối 12/255 và cường độ phản sáng của bản nhẹ. Không trở lại lớp pha 0,97/RGB 0,88 + 12 của bản bị phản hồi là quá đặc.
- Giữ nguyên hình dáng, kích thước, chữ/icon, shadow, animation. Không đổi vật liệu riêng của menu/toast/dialog.
- Một pass lấy mẫu frost, mức pha cố định khi drawer chuyển động; không thêm bitmap/worker/cache.

Bằng chứng trên Sony BRAVIA và APK: `.local/glass-balanced/`. Ảnh trước trong `before/`; bản cuối trong `final/`. Chưa commit/push/phát hành; `dist/` giữ nguyên.

Đã xem ảnh Home trên Sony; `visual-compare`, `interaction-caches`, `final-ui` đều **PASS** trên APK cuối. Kiểm tra gồm ảnh thường/focus/kéo giãn, ánh sáng khi đổi độ rộng, tọa độ backdrop và tương tác menu/dialog/toast. APK SHA-256: `0364d3be853d8313a25c9b607aca8b03d12becc37cba76b206ab7ce607154311`; đối chiếu APK cài trong `delivery.json`, ảnh bàn giao tại `final/sony-home.png`.
