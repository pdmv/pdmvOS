# Toast trên màn hình AirPlay

Theo yêu cầu mới nhất: giữ AirPlay toàn màn hình, không co/phóng khi toast hiện hoặc ẩn. Giữ nguyên hình dáng, màu, độ đục và chống phân tầng của vật liệu kính dùng chung.

## Sửa lỗi

- Toast AirPlay lấy ảnh từ SurfaceView video bằng PixelCopy, không dùng đường capture cây View của launcher. Khung hình lấy mẫu có cạnh dài tối đa 480 pixel; chỉ phần nền toast được làm mờ.
- Cung cấp cùng nền video bên dưới lớp phủ kính trong suốt, để phần độ trong còn lại không xuyên xuống launcher. Không đổi thông số coating, độ đục hay tint.
- Chỉ cập nhật mẫu khi toast hiện, tối đa khoảng 8 lần/giây, một job tại một thời điểm; blur chạy trên worker. Giữ nguyên video gốc và buffer theo độ phân giải nguồn.
- Token vòng đời loại bỏ callback cũ sau khi đóng/chuyển phiên, kể cả ID phiên được tái sử dụng. Dọn mẫu đã giữ khi thoát AirPlay. Nếu chưa có frame hoặc PixelCopy không đọc được Surface, dùng nền trung tính thay vì tái sử dụng ảnh launcher/phiên cũ; không can thiệp Surface được bảo vệ.
- SurfaceView giữ vị trí và tỷ lệ toàn màn hình khi toast hiện/ẩn, bảo toàn tỷ lệ nội dung và vùng letterbox. Không đổi audio, codec, timestamp hoặc đường truyền.

## Kiểm thử

Bài kiểm thử chạy trên chính AirPlaySurface của MainActivity, Sony BRAVIA 4K GB ATV3, dùng clip 4K60 màu magenta tự tạo để phân biệt chắc chắn nền video với launcher. Kiểm tra PixelCopy đúng phiên, màu bitmap nền, lớp nền dưới kính, hình học video không đổi, buffer vẫn 3840×2160, cùng các thao tác pause/tua/retry/tái tạo Surface.

Kết quả trên Sony: PASS. Video giữ scale X/Y = 1 khi toast hiện và ẩn; buffer 3840×2160. PixelCopy lấy 27 mẫu trong bài thử, màu tâm backdrop `#E000BF` khớp clip magenta, có lớp nền dưới kính. Cửa sổ đo 5.0017 giây có 300 frame, khoảng 59.98 fps, 0 drop; không suy thành toàn phiên không drop.

Toast/menu/dialog trên Home (popup-profile): PASS. Build offline, Gradle release/lint và bộ validate: PASS. APK thử nghiệm SHA-256 `247333b56a030badffe98a9f299fbc2db6bffa6483325c3d472e22874cbde031`. Bằng chứng riêng trong `.local/airplay-toast/`; bản làm việc chưa phát hành công khai.
