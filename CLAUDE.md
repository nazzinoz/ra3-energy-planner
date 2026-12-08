# RA3 Energy Planner

Đọc `README.md` trước: nó tóm tắt trang làm gì, cấu trúc thư mục, cách chạy, và tài liệu nào trong `docs/` ghi gì.
File này chỉ ghi quy tắc agent phải theo khi làm việc trong repo.

## Code

File nào trong `web/src/` có bản Kotlin thì là bản port của file cùng tên trong `src/experiments/kotlin/ra3/` (danh
sách ở README, mục Cấu trúc), giữ cùng thứ tự hàm. Sửa một bên thì sửa cả bên kia, và `fixtures/*.json` cùng
`layouts/` phải qua cả `FixtureTest` lẫn `npm --prefix web test`. Chỗ nào bản Kotlin chạy song song bằng coroutine thì
bản TS gói mỗi phần chạy song song đó thành một việc trong `Jobs.ts`, rồi giao qua `Runner` cho nhóm worker
(`workerpool`). Worker và test chạy thẳng file `.ts` trên Node, nên import tương đối ghi đuôi `.ts` (`tsc` với
`NodeNext` báo khi thiếu) và không dùng cú pháp TS mà Node không lược bỏ được (`erasableSyntaxOnly`).

Bước nào có đặt ô thì nhận `Board` và chỉ đặt lên ô đặt được (xem `docs/model.md`). Lệnh thí nghiệm mới chạy trên
lưới chữ nhật (`RECTANGLE`), trừ khi nó phải chạy như trang.

## Mô hình

Mô hình mô tả ở `docs/model.md`. Hai quy tắc trong đó không có trong data game mà do user kiểm tra trong game: một
center dùng chung cho mọi refiner kề nó, và refiner nằm trong vùng của nhiều amp chỉ lấy hệ số lớn nhất. Nếu game chạy
khác thì sửa đồng thời `evaluateLayout` trong `Model.kt`, `isActive` và `refinerFactor` trong `Anneal.kt`, `factorAt`
và `assignCenters` trong `Search.kt`, `ZoneBound.kt`, `ZonePack.kt`, `minimizeCenters` trong `Centers.kt`,
`recomputeFactors`, `refresh` và `evaluate` trong `CenterReduce.kt`, `AmpFilter.kt`, `FullZoneFilter.kt` (cùng thư mục
`src/experiments/kotlin/ra3/`), cùng bản TS của chúng trong `web/src/`. Kết quả cũ trong `layouts/` và trong IndexedDB
khi đó không còn đúng.

Số liệu lấy theo README, mục Nguồn số liệu. Repo nguồn không ghi license; user đã được người duy trì repo (ashleney)
đồng ý cho dùng, còn bản quyền nội dung game thuộc Hypergryph / Yostar nên `LICENSE` loại trừ `data/`.

## Chứng minh tối ưu

Một kết quả chỉ được ghi `proven: true` khi có một cận trên chứng minh được và bố cục chạm đúng cận đó. Các nguồn cận
và lập luận nằm ở `docs/bounds.md`, chứng minh số center ít nhất ở `docs/min-centers.md`. Trước khi đề xuất một hướng
tìm hay hướng chứng minh mới, đọc `docs/failed-approaches.md`.

Thêm nguồn cận mới thì phải viết được lập luận vì sao nó không bao giờ thấp hơn giá trị tối ưu thật, ghi lập luận vào
`docs/bounds.md`, và thử với một mốc thấp hơn đáp án để chắc nó không "chứng minh" bừa.

Mô hình CP-SAT và bộ lọc dùng để chứng minh số center phải luôn là relaxation: bố cục thật nào cũng phải là một lời
giải của mô hình với cùng số center, và bộ lọc chỉ được loại cách đặt amp khi chứng minh được nó cần nhiều center hơn
giới hạn. Trang không chạy CP-SAT, nên cận đã chứng minh được ghi tay vào `PROVEN_CENTER_BOUNDS` trong `Centers.kt` và
`Centers.ts`, kèm mốc năng lượng mà cận đúng. Chỉ thêm một mục vào đó khi lệnh in ra dòng cận dưới chung, tức là mọi
trường hợp đều OPTIMAL hoặc INFEASIBLE, không còn UNKNOWN.

## Kiểm tra

Sửa solver hay thêm tính năng thì thêm hoặc sửa test cho hành vi đó trong cùng commit, rồi ghi ca mới vào danh sách
ở `docs/testing.md`. Đọc `docs/testing.md` trước khi sửa solver, `Solver.ts`, `Planner.ts`, bước thử cách đặt amp, mô
hình CP-SAT hay giao diện: nó ghi mỗi loại thay đổi cần kiểm tra thêm gì.

Trước khi chạy việc nặng (`.\gradlew.bat test`, `npm --prefix web test`, `Centers.test.ts`, lệnh thí nghiệm dài), báo
user tắt các app khác và chờ user xác nhận: máy bận thì các lượt anneal chạm giới hạn thời gian và test ra sai số center.
Chạy test nặng trong môi trường của agent thì Claude Code có thể bị tắt vì máy thiếu RAM; mở cửa sổ riêng bằng
`Start-Process pwsh -UseNewEnvironment` rồi ghi log ra file.

## Vận hành

Thư mục `.local/results/` trên máy này chứa kết quả do server Kotlin cũ ghi ra và không track trong git. Không xoá hay
sửa tay file trong đó; muốn dùng thì nhập vào trang bằng nút "Nhập từ file".

Thời gian chạy và tốc độ đo được tuỳ vào máy, nên ghi ở `.local/measurements.md` của máy đó (kèm máy, ngày
đo, commit), không ghi vào tài liệu có track trong git.

Push lên `main` là deploy (README, mục Deploy). Kiểm tra bản deploy mới bằng cách gọi thẳng URL
https://ra3-energy-planner.nazzinoz.workers.dev. Trong khoảng một phút đầu sau deploy, máy chủ biên của Cloudflare có
thể còn trả bản cũ cho những URL đã nằm trong cache, header có `CF-Cache-Status: HIT`. Cache tính theo từng URL, nên
một URL đã ra bản mới không chứng minh các URL khác cũng vậy. Build log xem ở dashboard, tab Deployments của Worker,
mục View build history.
