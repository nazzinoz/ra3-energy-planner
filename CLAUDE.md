# RA3 Energy Planner

Server Kotlin (Ktor) tìm bố cục process center, refiner và amp cho nhiều năng lượng nhất trong căn cứ New R.I
(Reclamation Algorithm 3, Arknights), rồi lưu bố cục tốt nhất của mỗi cấu hình ra `results/` để chia sẻ.
Cách chạy, cấu trúc và lập luận chi tiết nằm ở `README.md`; file này ghi những gì đọc code không thấy ngay.

## Mô hình

Mọi tính toán đi qua một mô hình duy nhất trong `src/main/kotlin/ra3/Model.kt`; trang web lấy dữ liệu
công trình và cách tính năng lượng từng refiner qua API, không tự tính. Theo mô hình này, refiner hoạt động khi 4 ô kề có đủ
loại process center nó cần, một center dùng chung cho mọi refiner kề nó, refiner nằm trong vùng của nhiều
amp thì chỉ lấy hệ số lớn nhất. Hai quy tắc cuối không có trong data game, user xác nhận dựa trên kinh
nghiệm chơi. Nếu game chạy khác thì sửa đồng thời `evaluateLayout` trong `Model.kt`, `isActive` và
`refinerFactor` trong `Anneal.kt`, `factorAt` và `assignCenters` trong `Search.kt`, và `ZoneBound.kt`
(cùng thư mục `src/main/kotlin/ra3/`). Kết quả cũ trong `results/` khi đó không còn đúng.

Số liệu công trình lấy từ data bản CN (`sandbox_perm_table.json`, `skill_table.json`, `range_table.json`
của repo Kengxxiao/ArknightsGameData, chủ đề `sandbox_2`), tên lấy theo bản Global. Data bản Global trong
repo ArknightsAssets/ArknightsGamedata có tên và mô tả nhưng thiếu bảng cấu hình của RA3. Mô tả tiếng Anh
ghi amp "Doubles Energy", còn số thật trong data là 1.2 tới 1.5.

## Chứng minh tối ưu

Một kết quả chỉ được ghi `proven: true` khi có một cận trên chứng minh được và bố cục chạm đúng cận đó.
Hiện có ba nguồn cận:

- `ceiling`: mức trần, khi mọi refiner nhận hệ số amp lớn nhất.
- `zone-split`: cận chia kho refiner cho các vùng amp, mỗi vùng giải riêng (lập luận ở `README.md`). Chỉ dùng được khi mọi amp cùng loại và cùng cấp.
- `exhaustive`: bộ duyệt theo phương pháp sinh đã chạy hết toàn bộ cây.

Thêm nguồn cận mới thì phải viết được lập luận vì sao nó không bao giờ thấp hơn giá trị tối ưu thật, ghi
lập luận vào `README.md`, và thử với một mốc thấp hơn đáp án để chắc nó không "chứng minh" bừa.

Những kết quả đã biết tới giờ với cấu hình mặc định: cấp 6 tối ưu 1672 (`zone-split`), cấp 10 tối ưu 6690
(`ceiling`), cấp 8 tốt nhất 4192.8 nhưng chưa chứng minh được vì có hai loại amp.

Những hướng đã thử mà không giúp chứng minh:

- Bộ duyệt theo phương pháp sinh trên lưới 31 x 19 có số lá N cỡ 10^80, mỗi giây duyệt được vài triệu nút nên không bao giờ duyệt hết. Chuyển từ Node sang Kotlin chỉ nhanh lên khoảng 1,3 lần ở bước duyệt; đổi sang Rust hay chạy đa luồng thì cũng chỉ nhanh lên theo một hệ số hằng.
- OR-Tools CP-SAT (Java, 16 luồng) tìm ra 1672 ở cấp 6 sau 26 giây, nhưng chạy 2 phút rồi cận trên vẫn nằm ở mức trần.
- Giải chính xác một vùng Efficient Energy Amp (24 ô) bằng quay lui thì chạy 3 phút vẫn chưa xong, kể cả khi thêm cận theo số chỗ kề cho center hay kiểm tra CSP ở mỗi nút.

Hướng còn mở cho cấp 8 là mở rộng cận chia kho cho các vùng khác nhau, và tìm cách giải nhanh vùng 24 ô.

## Kiểm tra sau khi sửa solver

Chạy `.\gradlew.bat test` (khoảng 40 giây). Test phủ ba ca sau, ca nào lệch là có lỗi:

- Ca nhỏ gồm 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1: `Search(...).run()` mà không truyền mốc thì phải duyệt xong, k/N bằng 1 và năng lượng bằng 54.
- Cấp 6 mặc định, không lấy kết quả đã lưu làm mốc: anneal phải ra 1672 và cận chia kho theo vùng cũng phải bằng 1672.
- Cấp 10 mặc định: anneal phải chạm mức trần 6690.

Sửa server thì chạy thêm cấp 6 và cấp 10 qua HTTP: phải ra `provenBy: "zone-split"` và `provenBy: "ceiling"`.

Muốn thử giao diện thì chụp bằng Chrome headless với `--timeout`. Kết nối SSE không bao giờ đóng, nên
`--virtual-time-budget` làm Chrome treo.

## Vận hành

`results/` là dữ liệu user để chia sẻ: không xoá hay sửa tay file trong đó. Server ghi file theo kiểu
nguyên tử (atomic) và không bao giờ ghi đè kết quả có năng lượng cao hơn. Server mà user còn dùng thì mở
trong một cửa sổ riêng bằng
`Start-Process pwsh -UseNewEnvironment -WorkingDirectory <project> -ArgumentList '-NoExit','-Command','.\gradlew.bat run'`;
server chỉ để thử thì chạy nền rồi tắt ngay khi thử xong.

Server đọc `public/` và ghi `results/` theo thư mục làm việc. Muốn thử những cấu hình không cần lưu thì
chép `public/` sang một thư mục nháp, `.\gradlew.bat installDist`, rồi chạy
`java -cp build\install\ra3-energy-planner\lib\* ra3.ServerKt` với thư mục làm việc là thư mục nháp và
`PORT` khác 4317. `java` trong PATH có thể là launcher bật một process java con, nên tắt server thử theo
process đang giữ cổng (`Get-NetTCPConnection -LocalPort <cổng>`), không theo PID của `Start-Process`.
