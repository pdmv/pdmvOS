# Pha nền Dock, đồng hồ và cụm nút theo ảnh tham chiếu

Giữ nguyên hình dạng capsule/squircle, kích thước, vị trí, chữ, icon, nền wallpaper và các thông số animation. Chỉ chỉnh vật liệu nền ngoài của Dock và các pill ở header trong `GlassMaterial.java` (kind 0 và 2).

- Thay pha trộn còn nhiều chi tiết wallpaper sắc bằng lớp frost gần kín, giữ màu cảnh phía sau. Độ mờ chuyển tiếp theo App List dùng lại texture có sẵn.
- Nén nhẹ vùng sáng và nâng vùng tối bằng cùng một phép biến đổi RGB trung tính; không tô xanh cố định. Cách pha này tạo màu xanh trên cảnh cây/cỏ và màu xanh lam trên trời.
- Thêm ánh sáng mềm theo chiều dọc, mép tối mảnh bên ngoài và lip phản sáng bên trong theo đặc điểm hai ảnh mẫu. Giữ shadow và contour hiện có, cả khi pill đổi độ rộng hoặc kéo giãn.
- Menu, toast, hộp thoại và nền tròn bên trong cụm nút giữ công thức riêng hiện có. Nội dung cảnh phía sau các popup vẫn được capture theo giao diện thực tế mới.

Không thêm texture wallpaper, worker hay vòng lặp animation. Bộ lọc màu tạo một lần; ánh sáng được raster/cache bằng cache decoration có hạn mức sẵn có.

## Đối chiếu

Đã build release, cài đè giữ dữ liệu lên **Sony BRAVIA 4K GB ATV3**, `10.0.0.112:5555`, và chụp Home/focus/pill kéo giãn/menu. Ảnh trong `.local/glass-style/glass-style-v1/`; ảnh trước thay đổi ở `.local/glass-style/before/`.

Mục tiêu là cùng cách pha nền/ánh sáng của mẫu, không so pixel giữa hai cảnh wallpaper khác nhau. Tông màu cuối phụ thuộc cảnh phía sau. Không thay giao diện thành hai nút trong ảnh tham chiếu.

Bằng chứng, APK và thông tin kiểm thử/bàn giao: `.local/glass-style/`. Không ghi đè APK phát hành trong `dist/`, chưa commit/push/phát hành phiên bản mới.

## Kết quả kiểm tra bản cuối

- `visual-compare`: chụp đủ năm trạng thái Home, pill, pill kéo giãn, menu và menu kéo giãn.
- `interaction-caches`, `final-ui`, `rim-regression`, `static-scene`: **PASS** trên thiết bị thật. Bao gồm ánh sáng liền mạch khi đổi độ rộng, tọa độ backdrop khi kéo giãn, recoil/settling, menu/dialog/toast, endpoint Dock và cách ly lớp wallpaper.
- Cấu hình Dock, thứ tự App List và chế độ AirPlay trước/sau thử giống nhau.
- APK kiểm thử: `.local/glass-style/final/pdmvOS.apk`, SHA-256 `82d328c5fe38a488bbedd4539238e38175e7ae24f4dca3d3355457b0dea234f5`.
- Ảnh bàn giao Home thực tế: `.local/glass-style/final/sony-home.png`; đối chiếu APK và trạng thái Activity trong `delivery.json`.
