# Việc còn thiếu

Xếp theo mức quan trọng, việc quan trọng nhất ở trên.

1. **Chứng minh tối ưu cho cấp 8.** Bố cục tốt nhất hiện có là 4192.8, còn cận trên mới chỉ là mức trần 4250.4. Cận chia kho theo vùng (xem `README.md`) chỉ tính được khi mọi amp cùng loại, cùng cấp, nên chưa dùng được ở đây. Còn hai hướng chưa thử: mở rộng cách tính cận đó cho trường hợp các vùng amp khác loại nhau, và tìm cách giải nhanh vùng Efficient Energy Amp 24 ô.
2. **Chưa có kết quả cấp 8 trong `results/`.** Thư mục này mới có kết quả của cấp 6 và cấp 10.
3. **Cache khi nâng cấp công trình dần dần.** Khi chạy một cấu hình, tìm trong `results/` các file có cùng loại và cùng số lượng công trình nhưng khác cấp, tính lại năng lượng của bố cục trong đó theo cấp mới, rồi lấy bố cục tốt nhất làm mốc ban đầu. Phần chứng minh tối ưu vẫn phải chạy lại cho từng cấu hình.
4. **Hai quy tắc của mô hình chưa kiểm tra lại trong game.** Quy tắc thứ nhất: một center dùng chung cho mọi refiner kề nó. Quy tắc thứ hai: hệ số amp không cộng dồn. Cả hai dựa trên kinh nghiệm chơi chứ không có trong data game, nên nếu sai thì mọi kết quả đều sai theo.
5. **Repo chưa có remote.** Code và kết quả chỉ nằm trên một máy, chưa có bản sao lưu, trong khi `results/` là dữ liệu để chia sẻ.
6. **Chưa thử xem bấm Ctrl+C thì kết quả có được lưu không.** Với `gradlew run`, có thể Gradle tắt JVM luôn mà không chạy bước lưu lúc thoát. Nếu vậy thì cũng chỉ mất số nút đã duyệt của lượt đang chạy, vì bố cục tốt nhất đã nằm trong file: server ghi file mỗi lần tìm được bố cục tốt hơn, lúc tạm dừng và lúc dừng.
7. **Bộ duyệt chạy một luồng.** Chạy đa luồng thì nhanh lên khoảng bằng số nhân CPU lần, nhưng không giúp gì cho việc chứng minh tối ưu.
8. **Test còn mỏng.** Test mới có ba ca cho solver. Server (tạm dừng, tiếp tục, dừng, ghi file, các API) chỉ mới được thử tay.
9. **Mấy chỗ nhỏ.** Chưa có `.gitattributes`, nên mỗi lần commit git đều cảnh báo LF/CRLF. Project đang bắt buộc JDK 25, trong khi hạ target xuống thì JDK cũ hơn vẫn chạy được. Trên trang web, đổi cấp căn cứ liên tục thật nhanh thì các request `/api/limits` có thể về sai thứ tự, và bảng hiện số liệu của cấp chọn trước đó. Project chưa có thư mục nào để chứa file nháp dùng qua nhiều phiên mà đã nằm sẵn trong `.gitignore`.
