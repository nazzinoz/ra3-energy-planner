# Việc còn thiếu

Xếp theo mức quan trọng, việc quan trọng nhất ở trên.

1. **Cấu hình có amp khác hệ số chưa chứng minh được.** Ví dụ 3 Energy Amp cấp 2 cùng 2 Efficient Energy Amp cấp 5: bước dựng bố cục theo vùng amp không xếp chạm cận sức chứa vùng trong giới hạn số nút, mà cận đó cũng có thể còn lỏng. Cấu hình mặc định thì không gặp, vì ở mỗi cấp căn cứ mọi amp có cùng hệ số.
2. **Số center chỉ ít nhất với chỗ đặt refiner sẵn có.** `minimizeCenters` (`Centers.kt`) chọn lại center ít nhất cho bố cục, nhưng không dời refiner. Xếp lại refiner mà không làm giảm năng lượng thì có thể bớt center thêm: ví dụ bố cục `packZones` cấp 10 sau khi giảm vẫn cần 54 center, trong khi kết quả đã lưu cùng năng lượng chỉ cần 34. Phần chứng minh tối ưu chỉ nói về năng lượng, không nói về số center.
3. **Cache khi nâng cấp công trình dần dần.** Khi chạy một cấu hình, tìm trong `results/` các file có cùng loại và cùng số lượng công trình nhưng khác cấp, tính lại năng lượng của bố cục trong đó theo cấp mới, rồi lấy bố cục tốt nhất làm mốc ban đầu. Phần chứng minh tối ưu vẫn phải chạy lại cho từng cấu hình.
4. **Cận chia kho theo vùng chạy một luồng.** Trong `exceed` (`ZoneBound.kt`), các cách chia kho cho vùng đầu thử độc lập với nhau và chỉ cần một cách vượt mốc, nên chạy song song được rồi huỷ các nhánh còn lại. Vòng nâng mốc bên ngoài vẫn phải tuần tự, nên lợi bao nhiêu thì phải đo mới biết; hiện cận này mất 4,1 giây ở cấp 6.
5. **Test còn mỏng.** Test phủ solver, cận theo sức chứa vùng và bước dựng bố cục. Server (tạm dừng, tiếp tục, dừng, ghi file, các API) chỉ mới được thử tay.
6. **Chưa có trang tĩnh để chia sẻ kết quả.** Dự định là một trang tĩnh chỉ đọc `results/`, còn solver vẫn chạy trên máy. Nếu sau này muốn chạy cả solver trong browser thì phải viết lại phần song song bằng Web Worker, vì coroutine trên Kotlin/JS và Kotlin/Wasm chỉ chạy một luồng. Khi đó `Search`, anneal và `exceed` chia cây con cho một pool worker, rồi phát `best` mới cho các worker qua `postMessage`.
