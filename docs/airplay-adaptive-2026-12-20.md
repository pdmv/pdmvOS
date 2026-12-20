# AirPlay: độ trễ, âm thanh và thích ứng thiết bị

Đợt tiếp theo trên pdmvOS 4.1.8 / 40108. Giữ giao diện Home và chất lượng hình ảnh đã nghiệm thu. Bản làm việc chưa phát hành công khai.

## Đã triển khai

- SurfaceView dùng kích thước nguồn. Quyết định giữ lớp video độc lập dựa trên kích thước panel so với cửa sổ; bỏ nhánh theo model BRAVIA/API 28. Theo dõi thay đổi display, giải phóng listener khi tháo View. Launcher chọn lại display mode khi display thay đổi, vẫn giữ tỷ lệ thiết kế và chính sách ưu tiên độ phân giải/nhịp UI.
- Chọn profile theo khả năng thực của từng decoder, kích thước panel, refresh rate và codec phần cứng/phần mềm. Có các nhịp 60/50/48/30/25/24/20/15, xử lý 59.94 Hz, panel không theo kích thước phổ biến và fallback phần mềm có giới hạn tải. Lỗi truy vấn không được coi là bằng chứng hỗ trợ 1080p60.
- Truyền tên decoder AVC đã chọn sang NDK để tránh truy vấn khả năng codec này rồi mở codec khác. Nếu configure thất bại, thử lựa chọn mặc định của nền tảng và bỏ gợi ý low-latency trước khi báo lỗi.
- HEVC cần vượt qua thử giải mã frame đen tự tạo trên worker và kiểm tra khả năng đáp ứng profile hiện tại trước khi quảng bá. Bỏ chặn toàn bộ API <29. Probe thực hiện khi receiver rảnh; nâng khả năng quảng bá không ngắt phiên đang chạy. Lỗi bộ giải mã HEVC trong phiên thực hạ về AVC cho lần kết nối kế tiếp trong tiến trình. Phép probe là SDR HEVC Main, không chứng nhận Main10/HDR/Dolby Vision hay mọi dòng bit HEVC.
- Video dùng releaseOutputBufferAtTime với CLOCK_MONOTONIC, cửa sổ đưa frame sớm tối đa 12 ms. Driver không chấp nhận sẽ trở lại lịch phát cũ. Giữ buffer jitter 55 ms, thuật toán bỏ frame trễ, độ phân giải, màu sắc và nội dung frame.
- PCM giữ sample rate nguồn được backend hỗ trợ; bỏ ép resample mọi nguồn về 44.1 kHz. Đường callback chấp nhận các sample rate chuẩn 8–192 kHz; đầu ra thực còn phụ thuộc AAudio. Mono được nhân thành stereo, stereo giữ nguyên; output vẫn PCM16 như bản trước.
- Buffer PCM giới hạn theo thời lượng và căn nguyên frame ở mọi sample rate. Flush/đổi quyền sở hữu âm thanh cập nhật revision để bỏ cả PCM đang chờ và sink cũ; callback của phiên cũ không ghi/xóa/đóng phiên mới.
- AAudio yêu cầu low-latency shared, fallback chế độ thường nếu open thất bại. Bắt đầu với hai burst của thiết bị; chỉ tăng khi có underrun mới sau giai đoạn startup. Dùng timestamp đầu ra và số frame đã ghi để đo độ sâu hàng đợi, không giả định write xong là âm thanh đã ra loa. Worker được đánh thức khi PCM đến, giảm thăm dò khi chờ.
- Poll trạng thái video đang hoạt động 16 ms thay cho 32 ms; idle vẫn 150 ms. Các giới hạn API tương ứng chức năng Android vẫn giữ, không dùng tên hãng/model để quyết định luồng riêng.

## Rà soát khả năng AirPlay

Không có cơ sở để kết luận receiver hiện hỗ trợ đầy đủ mọi chuẩn AirPlay hoặc tương đương Apple TV được chứng nhận. Bảng này tách đường phát và mức nghiệm thu.

| Đường/chức năng | Trạng thái |
| --- | --- |
| Phản chiếu màn hình Mac, AVC | Đợt trước nghiệm thu 1080p/4K/màn hình Mac; bản mới nghiệm thu phản chiếu 3024×1964 và clip đồng bộ tiếng/hình |
| Phản chiếu iPhone/iPad | Có đường xử lý; chưa kiểm thử thiết bị iOS thật trong các đợt này |
| HEVC mirroring | Có đường decode và probe thích ứng; cần xác nhận dòng phát thật, không suy từ khả năng phần cứng hoặc phát file |
| URL MP4, HLS TS/fMP4-CMAF | Media3 tích hợp; fixture không bảo vệ đã PASS, gồm tua/retry/tái tạo Surface |
| Safari video | Phát HLS mẫu công khai từ Safari Mac báo không thể kết nối. Log Mac kUnsupportedErr khi thêm phiên, lỗi Stage 1 -71832 trước khi URL tới Media3. Chưa hỗ trợ đầy đủ; WebKit còn yêu cầu URL thay thế cho MSE/MMS |
| YouTube | Phản chiếu màn hình và phát URL nếu nguồn thực sự cung cấp AirPlay; nút Cast/ghép mã TV là đường khác, không được tính là AirPlay đã hỗ trợ. Phản chiếu YouTube đã được người dùng xác nhận hình/tiếng ổn định, đồng bộ khi tua và đổi tab; chưa nghiệm thu AirPlay trực tiếp của app/Safari YouTube |
| RTP audio, AAC-ELD/ALAC qua backend hiện có | Có xử lý; đã sửa sample rate/flush/output. Không suy ra mọi codec/profile/audio route đều được nghiệm thu |
| Đồng bộ A/V HLS/MP4 | Media3 dùng cùng timeline audio/video. Còn cần nghiệm thu thực đầu ra loa/HDMI/Bluetooth |
| Đồng bộ A/V raw mirroring | Callback PCM upstream chỉ đưa samples/flush, không đưa timestamp nguồn. Timestamp AAudio đo sink, chưa thay thế được mốc chung nguồn audio/video; chưa chứng minh khóa đồng hồ A/V và bù drift dài hạn |
| NTP/PTP, multiroom, nhóm loa | Không có nghiệm thu end-to-end; không tuyên bố hỗ trợ đầy đủ |
| HDR10/HLG/Main10 | Thiết bị có thể báo khả năng, phải kiểm tra cả decoder, nội dung và đường xuất; chưa nghiệm thu HDR trong đợt này |
| Dolby Vision, Atmos, multichannel, bit-perfect 24-bit | Chưa hỗ trợ/kiểm chứng đầy đủ; PCM hiện tại vẫn stereo 16-bit |
| FairPlay/DRM, Apple TV app được bảo vệ, chứng nhận Apple | Chưa được xác nhận. Không sửa xác thực, mã hóa hoặc cơ chế bảo vệ nội dung; cần đường tích hợp và quyền sử dụng phù hợp |
| Discovery, reconnect, mode switch, source replacement, seek/flush, lỗi mạng/codec | Có xử lý và bài kiểm thử theo các kết quả dưới; không khẳng định bao phủ mọi tình huống |

## Kết quả kiểm thử đợt này

- Build offline, Gradle assembleRelease/release lint, 39 bài Rust và các bài Java gồm policy thiết bị, script/publication checks: PASS. Có ABI arm64-v8a/armeabi-v7a/x86_64; phần cứng thực mới kiểm tra armeabi-v7a trên Sony.
- Policy: 59.94/50 Hz, 4K30/60, panel 1366×768, codec phần mềm giới hạn 720p30, thiếu capability và dữ liệu không hợp lệ. Đây là kiểm tra logic, không phải chứng nhận thiết bị tương ứng.
- Menu AirPlay/Wi-Fi, toast/dialog/chuyển động/material và dọn overlay: PASS. Bản cài cuối có thêm callback thay đổi display đã build/lint và kiểm tra profile/audio; không có hot-plug HDMI vật lý trong đợt này.
- Video 4K60 trên AirPlaySurface thật: 303 frame/5.0074 giây, khoảng 60.51 fps theo bộ đếm renderer, 0 drop trong cửa sổ đo. Sai số biên thời gian làm số fps hơi trên 60; không phải toàn phiên không drop. MaximumConsecutiveDrops=9 tính cả startup ngoài đoạn đo.
- Silent probe AAudio trên đúng APK cuối: 44.1 kHz, burst 1258 frame, buffer 2516/capacity 3776; 48 kHz, burst 2052, buffer/capacity 4104. Timestamp đo queue cuối probe tương ứng 127460/161000 microsecond. Không suy các snapshot này thành độ trễ đầu-cuối hoặc giới hạn cố định của mọi nội dung.
- HEVC Main frame probe trên Sony Android 9: PASS với OMX.MTK.VIDEO.DECODER.HEVC. Mac thực vẫn chọn AVC; chưa nghiệm thu HEVC mirroring.
- Phản chiếu Mac với video 3024×1964: khoảng 95.6 giây, 4531 frame nguồn / 47.5 fps biến thiên; 4527 frame đưa ra Surface, 2 bỏ trễ; tất cả 4527 dùng timed release. Queue trung bình dưới 1 ms; codec output trung bình 50 ms. Không quy thành phần trăm cải thiện so với phiên khác nội dung/nhịp nguồn.
- Người dùng nghiệm thu clip flash/beep: **Tiếng và hình trùng nhau, phát mượt**. Đây là đánh giá quan sát, không phải phép đo ms bằng camera/đồng hồ chung.
- Audio log vẫn có xrun ở các phiên mở/tắt/chuyển nguồn: 27, 109 và 28 ở ba đoạn sink của phiên thử. Driver Sony từ chối FAST với TRANSFER_SYNC, chuyển về performance NONE. Vì vậy chưa kết luận audio không underrun hoặc low-latency path đã được phần cứng áp dụng. Cần trace cấp PCM/timestamp và chạy dài với âm thanh liên tục để phân biệt thiếu nguồn, pause và thiếu dữ liệu đầu ra.
- Safari AirPlay trực tiếp: người dùng báo alert không thể kết nối; log Mac kUnsupportedErr ở APSenderSessionFactory/Stage 1, receiver chưa vào HLS playback. Không thay đổi cơ chế xác thực, feature flags hoặc giả chứng nhận để ép đường phát này.

- YouTube qua phản chiếu: người dùng xác nhận **Hình/tiếng ổn định, vẫn đồng bộ khi tua và đổi tab**. Khoảng 92 giây: 4239 frame nguồn, 46.0 fps biến thiên; 4227 frame đưa ra Surface, 5 bỏ trễ; 4227 timed release. Queue trung bình dưới 1 ms; codec output trung bình 65 ms. Sink audio báo xrun=57 trong đoạn có tua/chuyển trạng thái; không kết luận không có underrun từ cảm nhận người dùng.
- APK cuối đã cài giữ nguyên version 4.1.8 / 40108; SHA-256 `0a1f0582b70cbbb3ddc892d651184fa1dea4d76af921f1d4a101c4e6d5df5497`. Không thay đổi APK phát hành cũ trong dist, không commit/push. Đã kết thúc phiên đo, dừng web QA localhost và trả Sony về Home/AirPlay sẵn sàng.

## Phương pháp đo và giới hạn

- Clip QA tự tạo: 1080p60, AAC stereo 48 kHz, flash trắng và beep cùng mốc mỗi giây. Dùng kiểm tra cảm nhận lệch tiếng/hình khi phản chiếu từ Mac, không tự đưa ra số ms đầu-cuối.
- Timestamp AAudio đo phần đã xếp hàng tới đồng hồ đầu ra được driver báo; codec output đo từ lúc submit tới dequeue, không phải tổng Mac→photon/loa. Đo đầu-cuối đáng tin cần ghi đồng thời nguồn và TV bằng một đồng hồ/camera hoặc thiết bị đo.
- Thiết bị yếu không thể cho cùng số pixel/fps với thiết bị mạnh. Mục tiêu thích ứng là dùng cùng đường chất lượng, chọn tối đa khả năng có bằng chứng, không giả lập nâng độ phân giải hoặc loại thiết bị chỉ theo model.
- Hiện chỉ có Sony BRAVIA được kiểm thử vật lý. Các bài policy giả lập bao phủ kích thước/refresh/codec khác nhau, không thay thế kiểm thử phần cứng nhiều hãng.

## Nguồn đối chiếu

- [Apple: AirPlay, một số ứng dụng video có thể không hỗ trợ](https://support.apple.com/en-ie/102661)
- [WebKit: MSE/MMS và URL thay thế cho AirPlay](https://webkit.org/blog/15036/how-to-use-media-source-extensions-with-airplay/)
- [Apple: hướng dẫn thiết kế AirPlay và chọn chất lượng theo thiết bị](https://developer.apple.com/design/human-interface-guidelines/airplay)
- [YouTube: Cast/companion trên TV](https://support.google.com/youtube/answer/7640706)
- [Android: AAudio, burst/buffer, timestamp và đồng bộ](https://developer.android.com/ndk/guides/audio/aaudio/aaudio)
- [Media3: live offset và playback clock](https://developer.android.com/media/media3/exoplayer/live-streaming)

Kết quả QA chi tiết lưu cục bộ trong `.local/airplay-adaptive/`; không công khai log phiên hay nội dung màn hình người dùng.
