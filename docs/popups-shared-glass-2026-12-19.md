# Menu và hộp thoại dùng kiểu glass chung, đục hơn

Menu và hộp thoại (material kind 3) dùng chung coating của Dock/toast: cùng bộ lọc RGB, glaze, gradient ánh sáng, viền tối đã làm nhẹ (64/255) và phản sáng. Giữ hình bo góc tròn hiện có của popup; việc chọn coating tách khỏi hình học để không đổi sang squircle Dock.

Độ phủ frost popup là **97%**, cao hơn **87,3%–90%** của Dock/toast. Vẫn lấy vùng cảnh thật phía sau menu/hộp thoại; giữ blur, bố cục, chữ/icon, vị trí và animation. Menu tiếp tục nhân độ phủ với frostMix khi chuyển cảnh.

Decoration sử dụng cache hiện có, giới hạn 4 MiB/32 entry và không recycle bitmap còn có thể được RenderThread tham chiếu. Các nút/hàng tương tác bên trong giữ kiểu riêng hiện có.

Kiểm thử bổ sung: so sánh pixel coating Dock và popup trên cùng contour; xác nhận độ phủ popup lớn hơn; so sánh tọa độ lấy mẫu và alpha/màu với kết quả render bộ lọc trực tiếp. Bằng chứng và APK nằm trong `.local/popups-shared/`, gồm `validate.log`, `checks.json` và `delivery.json`.

Chưa commit/push/phát hành, không thay APK `dist/`.

Một lượt `input-menu-morph` ban đầu thất bại vì test cũ yêu cầu tâm popup ở (960, 540). Đo bổ sung cho thấy progress=1, velocity=0, clarity=1 và tâm hiển thị (1600, 379) trùng chính xác tâm đích (1600, 379) của bố trí đang dùng. SHA-256 `MainActivity.java` vẫn giống bản toast trước đó: không có thay đổi vị trí popup. Test đã sửa để kiểm tra điểm cuối đúng target hiện có, vẫn giữ mốc chờ 850 ms, ngưỡng sai số 0,05 px và kiểm tra animation thu về nút nguồn vào. Các lỗi/trace ban đầu được giữ trong bằng chứng.

Kết quả chốt: `final-ui`, `menu-morph`, `input-menu-morph`, `interaction-caches` đều PASS; `final-summary.json` tổng hợp và giữ chú thích lỗi test ban đầu. Đã xem ảnh menu và hộp thoại thực trên Sony. APK SHA-256: `b9110ab8a79f31f23da2b35271b868fa79461f8998ed9ceaabc477056d8f912b`.
