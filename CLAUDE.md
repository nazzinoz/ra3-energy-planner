# RA3 Energy Planner

Server Kotlin (Ktor) tìm bố cục process center, refiner và amp cho nhiều năng lượng nhất trên bản đồ căn cứ New R.I
(Reclamation Algorithm 3, Arknights), rồi lưu bố cục tốt nhất của mỗi cấu hình ra `.local/results/`.
Cách chạy, cấu trúc và lập luận chi tiết nằm ở `README.md`; file này ghi những gì đọc code không thấy ngay.

## Mô hình

Số liệu công trình và bản đồ nằm ở `data/buildings.json` và `data/boards.json`; Gradle đưa `data/` vào classpath.
App đang được chuyển thành web tĩnh viết bằng TypeScript ở `web/` (npm, Vite, vitest, Preact): chạy bằng
`npm --prefix web run dev`, build ra `web/dist/` bằng `npm --prefix web run build`; server Ktor còn giữ tới khi chuyển xong. Mỗi file
trong `web/src/` là bản port cùng tên của một file trong `src/main/kotlin/ra3/`, cùng thứ tự hàm (đã có `Model`,
`JsonCodec`, `Anneal`, `ZoneBound`, `ZonePack`, `Search`, `Centers`, `CenterReduce`, `AmpConfigs`, `AmpFilter`, `FullZoneFilter`,
`CenterSweep`, `Solver`, `Planner`); sửa một bên thì sửa cả bên kia, và `fixtures/*.json` cùng
`layouts/` phải qua ở cả `FixtureTest` lẫn `npm --prefix web test`. `Planner.ts` chỉ port phần quản lý lượt chạy và quy tắc
ghi kết quả; nó lưu vào IndexedDB qua `Storage.ts` (giới hạn 50 MB, đầy thì tự xoá lượt chạy dở ghi lâu nhất trước) và
lưu thêm trạng thái chạy dở của bước thử cách đặt amp để lần sau chạy tiếp. Các file không có bản Kotlin: `Storage.ts`,
`App.tsx` (giao diện), `bench.ts` (trang `bench.html` đo tốc độ song song, không vào bản build), `Jobs.ts` và `worker.ts`:
chỗ nào bản Kotlin chạy song song bằng coroutine thì bản TS giao từng lượt thành một việc trong `Jobs.ts` cho nhóm worker
(`workerpool`), qua `Runner`. Worker và test chạy thẳng file `.ts` trên Node, nên import tương đối ghi đuôi `.ts` (`tsc`
với `NodeNext` báo khi thiếu) và không dùng cú pháp TS mà Node không xoá được (`erasableSyntaxOnly`).

Mọi tính toán đi qua một mô hình duy nhất trong `src/main/kotlin/ra3/Model.kt`; trang web lấy cách tính năng
lượng từng refiner qua API, không tự tính. Trang chỉ tự kiểm tra cấu hình và vẽ bản đồ, nên `public/index.html` có bản chép
số liệu công trình, bản đồ và các hàm kiểm tra (danh sách ở đầu `Model.kt`): sửa số liệu hay quy tắc kiểm tra bên nào
thì sửa cả bên kia, và server vẫn kiểm tra lại khi nhận lệnh chạy. Theo mô hình này, refiner hoạt động khi 4 ô kề có đủ
loại process center nó cần, một center dùng chung cho mọi refiner kề nó, refiner nằm trong vùng của nhiều
amp thì chỉ lấy hệ số lớn nhất. Hai quy tắc cuối không có trong data game, user đã kiểm tra
trong game. Nếu game chạy khác thì sửa đồng thời `evaluateLayout` trong `Model.kt`, `isActive` và
`refinerFactor` trong `Anneal.kt`, `factorAt` và `assignCenters` trong `Search.kt`, `ZoneBound.kt`,
`ZonePack.kt`, `minimizeCenters` trong `Centers.kt`, `recomputeFactors`, `refresh` và `evaluate` trong `CenterReduce.kt`, `AmpFilter.kt`, `FullZoneFilter.kt` (cùng thư mục `src/main/kotlin/ra3/`), cùng bản TS của chúng trong `web/src/`. Kết quả cũ trong `.local/results/` khi đó không còn đúng.

Mọi bố cục nằm trên bản đồ của cấp căn cứ (`Board`, `BOARDS`, `boardFor` trong `Model.kt`): lưới 31 x 19, chỉ ô
`tile_road` đặt được công trình. Mọi bước có đặt ô (`packZones`, anneal, `CenterReduce.kt`, `minimizeCenters`,
`CenterSweep.kt`, `Search`) nhận `Board` và chỉ đặt lên ô đặt được; `Search` vì thế không cắt nhánh theo đối xứng.
Các cận (`ceiling`, `zone-capacity`, `zone-split`, `PROVEN_CENTER_BOUNDS`) tính trên lưới chữ nhật nên vẫn đúng với
mọi bản đồ. `src/experiments` cũng chạy trên lưới chữ nhật (`RECTANGLE`) vì lý do đó, trừ lệnh `centersweep` chạy
như server. Trang chép 4 mask (`BOARDS`, `boardFor` trong `public/index.html`), server chỉ gửi cấp căn cứ. Khoá kết
quả là `resultKey`: bộ công trình (`inputKey`) cộng tên bản đồ, ví dụ `..._base8`.

Số liệu công trình lấy từ data bản CN (`sandbox_perm_table.json`, `skill_table.json`, `range_table.json`
của repo Kengxxiao/ArknightsGameData, chủ đề `sandbox_2`), tên lấy theo bản Global. Bản đồ lấy từ
`levels/obt/sandbox/sandbox_2/level_sandbox2_0N.json` của cùng repo. Data bản Global trong
repo ArknightsAssets/ArknightsGamedata có tên và mô tả nhưng thiếu bảng cấu hình của RA3. Mô tả tiếng Anh
ghi amp "Doubles Energy", còn số thật trong data là 1.2 tới 1.5.

## Chứng minh tối ưu

Một kết quả chỉ được ghi `proven: true` khi có một cận trên chứng minh được và bố cục chạm đúng cận đó.
Hiện có bốn nguồn cận:

- `ceiling`: mức trần, khi mọi refiner nhận hệ số amp lớn nhất.
- `zone-capacity`: mỗi vùng amp chứa tối đa một số refiner chỉ phụ thuộc bán kính (10 với bán kính 2, 20 với bán kính 3), và refiner cần c loại center phải nằm ở ô kề ít nhất c center. Duyệt mọi tập ô center trong vùng cho ra những tổ hợp vùng nhận được, rồi quy hoạch động chia refiner cho các amp (lập luận ở `README.md`, code ở `ZonePack.kt`). Dùng được với mọi tổ hợp amp.
- `zone-split`: cận chia kho refiner cho các vùng amp, mỗi vùng giải riêng (lập luận ở `README.md`). Chỉ dùng được khi mọi amp cùng loại và cùng cấp.
- `exhaustive`: bộ duyệt theo phương pháp sinh đã chạy hết toàn bộ cây.

Cận chỉ chứng minh được khi có bố cục chạm nó. Bố cục đó thường do `packZones` trong `ZonePack.kt` dựng
ra: các vùng amp đặt rời nhau trên lưới, và tới giờ cấu hình mặc định nào cũng chỉ cần cách đặt này.
Anneal không tìm ra bố cục như vậy: ở cấp 8 nó chỉ ra 4192.8.

Thêm nguồn cận mới thì phải viết được lập luận vì sao nó không bao giờ thấp hơn giá trị tối ưu thật, ghi
lập luận vào `README.md`, và thử với một mốc thấp hơn đáp án để chắc nó không "chứng minh" bừa.

Những kết quả đã biết tới giờ với cấu hình mặc định: cấp 6 tối ưu 1672 (`zone-capacity`, `zone-split`
cũng ra 1672), cấp 7 tối ưu 2182 và cấp 8 tối ưu 4212 (`zone-capacity`), cấp 10 tối ưu 6690 (`ceiling`).

Cấu hình tự đặt có amp khác hệ số cũng chứng minh được theo cùng cách. Ví dụ: refiner tối đa ở căn cứ cấp
10 cùng 3 Energy Amp cấp 2 và 2 Efficient Energy Amp cấp 5 tối ưu 6510 (`zone-capacity`). Căn cứ cấp 6 với
Wood Refiner 8 cái cấp 2 và 4 cái cấp 3, hai Energy Amp cấp 1 và cấp 3, tối ưu 1608,4 (`zone-capacity`):
nếu chỉ đếm số refiner thì cận ra 1610,8, vì nó không biết vùng bán kính 2 chứa 10 refiner thì chỉ chứa
được tối đa 6 refiner cần hai loại center. Chỗ còn hở là cấu hình mà cận lỏng do nó chỉ đếm số center kề
chứ không xét loại center, và cấu hình mà `splitPack` không lấp đầy được các vùng (tới giờ chưa gặp cả hai).

Số center ít nhất có chứng minh riêng: cấu hình mặc định cấp 6 cần đúng 14 center ở 1672, cấp 7 cần đúng 20 ở 2182, cấp 8 cần đúng 27 ở 4212 và cấp 10 cần đúng 24 ở 6690, cả trên lưới chữ nhật lẫn bản đồ thật. Bố cục 24 center của cấp 10 trên bản đồ thật do lệnh `ampreduce ... board` tìm ra (amp đứng yên ở `effAmp:25:11 amp:22:7 amp:19:4 amp:23:3 effAmp:27:6`) rồi đưa vào qua `.local/seeds/`; server tự chạy từ đầu chỉ ra 25. Lập luận ở `README.md`, mục Số center ít nhất. Phần giải bằng máy nằm ở `src/experiments`, một source set riêng dùng OR-Tools CP-SAT mà server không phụ thuộc, chạy bằng `.\gradlew.bat experiment`. Cấp 6 và 7 dùng mô hình theo độ lệch (`offsets`), chỉ dùng được cho cấu hình có đúng 2 amp. Cấp 8 và 10 dùng lệnh `sweep`: duyệt mọi cách đặt amp, lọc bằng `AmpFilter` (và `FullZoneFilter` khi mọi vùng phải đầy), rồi giải từng cách còn lại bằng `fixedAmpsBound`. Lệnh này nhận một cấp căn cứ (cấu hình mặc định) hoặc đường dẫn file kết quả của cấu hình tự đặt. Nó cần biết refiner nào nằm trong vùng ở năng lượng tối ưu, và `coveredAtBound` (`ZonePack.kt`) suy ra điều đó từ cận `zone-capacity`. Khi amp khác hệ số và năng lượng dưới mức trần, nó dùng thêm ràng buộc năng lượng trong CP-SAT và điều kiện vùng của amp hệ số lớn nhất phải đầy (lập luận ở README). Cấu hình 6510 cần đúng 31 center: `sweep` mức 30 chứng minh cận dưới 31, còn bố cục 31 center do server tìm ra trên lưới chữ nhật, dời được lên bản đồ thật và đưa vào qua `.local/seeds/`; server tự chạy từ đầu trên bản đồ thật chỉ ra 32. `AmpFilter`, `FullZoneFilter` và bộ liệt kê `AmpConfigs.kt` nằm ở `src/main` vì server cũng dùng chúng để chọn cách đặt amp thử trước (`CenterSweep.kt`), nhưng server không dựa vào chúng để chứng minh gì. Mô hình và bộ lọc phải luôn là relaxation: bố cục thật nào cũng phải là một lời giải của mô hình với cùng số center, và bộ lọc chỉ được loại cách đặt amp khi chứng minh được nó cần nhiều center hơn giới hạn. Kiểm tra: với độ lệch (3,3), `offsets` phải ra đúng 14 ở cấp 6 và 20 ở cấp 7; `sweep` chạy với giới hạn bằng đáp án (`sweep 8 27`, `sweep 10 24`) phải ra cách khả thi, và cách đặt amp của bố cục đã biết phải qua bộ lọc (lệnh tự in dòng kiểm tra này). Server không chạy CP-SAT, nên cận đã chứng minh được ghi tay vào `PROVEN_CENTER_BOUNDS` trong `Centers.kt`, kèm mốc năng lượng mà cận đúng. Chỉ thêm một mục vào đó khi lệnh in ra dòng cận dưới chung, tức là mọi trường hợp đều OPTIMAL hoặc INFEASIBLE, không còn UNKNOWN.

Những hướng đã thử mà không giúp chứng minh:

- Bộ duyệt theo phương pháp sinh trên lưới 31 x 19 có số lá N cỡ 10^80, nên không bao giờ duyệt hết. Chuyển từ Node sang Kotlin rồi chạy song song bằng coroutine (đã làm) chỉ nhanh lên theo một hệ số hằng; đổi sang Rust cũng vậy.
- OR-Tools CP-SAT (Java, đa luồng) tìm ra 1672 ở cấp 6, nhưng chạy tiếp tới gần gấp năm thời gian đó mà cận trên vẫn nằm ở mức trần.
- Giải chính xác một vùng Efficient Energy Amp (24 ô) bằng quay lui thì chạy vài phút vẫn chưa xong, kể cả khi thêm cận theo số chỗ kề cho center hay kiểm tra CSP ở mỗi nút.
- Số center ít nhất ở cấp 10: muốn chỉ dùng 23 center (bằng cận đơn giản) ở mức trần thì mỗi center phải kề đúng 4 refiner cần loại của nó, và mỗi refiner kề đúng một center mỗi loại nó cần. CP-SAT trên đúng lưới 31 x 19 với ràng buộc đó, amp đặt tự do, chạy 30 phút (kể cả khi đã bỏ đối xứng tịnh tiến) vẫn chưa kết luận có hay không. Mô hình gọn hơn, bỏ biến refiner từng ô và thay bằng điều kiện Hall cho bài ghép nhóm refiner vào ô, chạy 40 phút với gợi ý 25 center thì cận dưới vẫn đứng ở 23. Cố định hai Efficient Energy Amp và để ba Energy Amp tự do cũng chạy 400 giây không ra. CP-SAT chỉ nhanh khi mọi amp cố định, nên `sweep` duyệt vị trí amp bằng code riêng.
- Thứ tự thử cách đặt amp trong `CenterSweep.kt`, đo trên 10376 cách qua bộ lọc ở mức 24 của cấp 10 (đã có kết quả CP-SAT từng cách): xếp theo số liệu của `AmpFilter` thì cách khả thi đầu tiên chỉ đứng hạng 102 và cận lãng phí của mọi cách đều bằng 0, nên không thể chỉ thử vài chục cách đầu mà phải sàng từng cách bằng anneal ngắn. Sàng bằng 1 lượt x 300 nghìn vòng lặp thì cách khả thi và 14 trên 200 cách không khả thi lấy mẫu đều ra 26 center; 2 lượt x 1 triệu vòng lặp thì cách khả thi ra 25, mọi cách không khả thi lấy mẫu ra từ 26 trở lên. Hai lệnh đã dùng để đo (`rank`, `screen`) còn trong commit 83ac63e.
- Bước giảm center kiểu anneal dời từng refiner (bổ sung center cho refiner bị tắt, bỏ center thừa) chỉ xuống 15 center ở cấp 6, kể cả khi thêm bước dời cả vùng amp hay chỉnh tham số. Chọn lại center chính xác bằng `minimizeCenters` sau mỗi bước dời refiner thì quá chậm, chỉ ra 16 tới 21.
- Thuật toán tiến hoá chỉ có đột biến (10 bố cục cha, mỗi cha 9 bản sao, mỗi bản sao m thay đổi ngẫu nhiên, giữ 10 bố cục tốt nhất xếp theo năng lượng rồi số center) thua anneal ở cấp 6 và cấp 8, kể cả khi chạy gấp 9 lần số lần đánh giá: tốt nhất 1619,8 và 4088, anneal ra 1672 và 4164. Nhiều thay đổi mỗi bản sao tốt hơn một thay đổi, đặt center chỉ kề refiner tốt hơn đặt bừa, còn giới hạn refiner và amp vào ô kề thì tệ hơn vì bố cục khởi tạo rải khắp bản đồ. Xếp năng lượng trước số center thì center thừa không bao giờ bị bỏ (cấp 8 còn 40 tới 53 center). Lệnh `evolve` đã dùng để đo còn trong commit 85c0608.

`packZones` xếp mỗi nhóm amp cùng hệ số theo cách chia kho trước (`splitPack`): chọn trước mỗi vùng nhận
bao nhiêu refiner của mỗi mask nhu cầu center, rồi với từng vùng duyệt các tập ô center đã gộp theo đối
xứng, chọn loại center bằng quay lui có cắt nhánh theo điều kiện Hall, cuối cùng mới ghép refiner vào ô.
Cách này không chọn loại refiner cho từng ô nên không sa vào hoán vị loại refiner. Nó chỉ tìm cách xếp chạm
cận; không ra trong giới hạn số nút thì quay về `GroupSearch`.

Trong `GroupSearch`, quay lui chỉ quyết ô nào là refiner loại gì. Loại của center thì thu hẹp dần theo những
gì refiner kề cần, và tới lá mới chọn hẳn. Nếu chọn loại center ngay lúc quay lui, mỗi ô ở vành có 3 nhánh,
và cấp 8 không xếp chạm cận được trong 2 triệu nút. Các vùng nhỏ cũng phải xếp trước: xếp vùng 24 ô trước
thì quay lui sa vào hoán vị loại refiner trong vùng đó mà không ra.

## Kiểm tra sau khi sửa solver

Sửa solver, server hay thêm tính năng thì thêm hoặc sửa test cho hành vi đó trong cùng commit, rồi ghi ca mới vào
danh sách dưới. Chạy `.\gradlew.bat test`. Test phủ những ca sau, ca nào lệch là có lỗi:

- Ca nhỏ gồm 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1: `Search(...).run()` mà không truyền mốc thì phải duyệt xong, k/N bằng 1 và năng lượng bằng 54, cả khi chạy tuần tự lẫn song song. Ca 6 Wood-Stone Refiner cấp 1 và 1 Energy Amp cấp 1 cũng vậy, phải ra 273.6.
- Lỗi ném ra từ `onTick` khi chạy song song phải dừng mọi nhánh và tới được nơi gọi `run()`; đây là đường đi của `ReachedBound` và của lệnh dừng từ server.
- Cấp 6 mặc định, không lấy kết quả đã lưu làm mốc: anneal phải ra 1672 và cận chia kho theo vùng cũng phải bằng 1672.
- Cấp 10 mặc định: anneal phải chạm mức trần 6690.
- Sức chứa vùng bán kính 2 và 3 phải là 10 và 20. Cận `zone-capacity` phải ra 54, 1672, 4212, 6690 ở ca nhỏ, cấp 6, cấp 8, cấp 10; cận nào thấp hơn đáp án đã biết là cận sai.
- `BOARDS` phải có 139, 255, 370, 478 ô đặt được và lồng nhau; `fitToBoard` phải dời được bố cục lên ô đặt được mà giữ năng lượng.
- Fixture dùng chung (`FixtureTest` và `web/test/*.test.ts`, chạy bằng `npm --prefix web test`): bản Kotlin và bản TS phải cho cùng kết quả ở mọi ca của `fixtures/model.json` (chuẩn hoá và kiểm tra đầu vào kể cả câu báo lỗi, đánh giá bố cục, bản vẽ chữ, `fitToBoard`) và `fixtures/solver.json` (sức chứa vùng, cận `zone-capacity` và `packZones` ở các ca có ghi ở danh sách này, `coveredAtBound`, `centerLowerBound`, `minimizeCenters`, số cách đặt amp mà `AmpConfigEnumerator` liệt kê và số dạng chuẩn của chúng, `canonicalKey`, `AmpFilter` và `FullZoneFilter` với cách đặt amp của các bố cục đã biết). Mỗi file trong `layouts/` phải khớp bộ công trình của cấu hình mặc định, đánh giá lại ra đúng năng lượng và số center đã ghi, không refiner nào tắt.
- Bản TS (`web/test/Solver.test.ts`, `web/test/Centers.test.ts`) chạy lại các ca anneal, cận chia kho theo vùng, bộ duyệt, `minimizeCenters`, `reduceCenters` và `reduceCentersAtAmps` ở danh sách này, trừ phần bộ duyệt chạy song song. Các lượt anneal và giảm center chạy trên nhóm `worker_threads` (`web/test/pool.ts`, cỡ bằng số luồng CPU).
- `runSolver` bản TS (`web/test/Solver.test.ts`): ca nhỏ 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1 phải kết thúc với `done`, `provenBy: "ceiling"`, năng lượng 54. Với cấp 6 mặc định, tạm dừng phải huỷ mọi việc đang chạy, không gửi message mới và giữ đồng hồ `now()` đứng yên; tiếp tục thì giao việc lại; dừng thì `runSolver` ném `Cancelled`, không còn việc nào chạy và không gửi `done` hay `error`.
- `Planner` và `Storage` bản TS (`web/test/Planner.test.ts`, IndexedDB thay bằng kho trong bộ nhớ): `mergeResult` giữ quy tắc ghi của `saveResult`; ghi vượt 50 MB thì xoá lượt chạy dở ghi lâu nhất trước, không bao giờ tự xoá kết quả, xoá hết vẫn thiếu thì ném `StorageFull` mà không xoá gì, ghi đè một mục không tính dung lượng cũ của nó; nhập kết quả thì tính lại năng lượng, chỉ giữ `proven` khi năng lượng trong file khớp, bỏ qua bố cục sai bộ công trình hay nằm ngoài bản đồ; cấp 10 mặc định không có kết quả đã lưu phải lấy bố cục trong `layouts/` và ghi ra 24 center ở 6690; tạm dừng thì ghi bố cục tốt nhất, cấu hình lỗi bị từ chối mà lượt đang tạm dừng vẫn giữ nguyên, dừng xong ngay cả khi đang tạm dừng.
- `packZones` phải dựng được bố cục hợp lệ, nằm gọn trên bản đồ của cấp căn cứ, ra đúng 1672, 4212, 6690 ở cấp 6, 8, 10, và 6510 ở cấu hình refiner tối đa căn cứ cấp 10 cùng 3 Energy Amp cấp 2 và 2 Efficient Energy Amp cấp 5. Cả lượt chạy cấp 8 phải kết thúc với `provenBy: "zone-capacity"`.
- Cùng loại mà khác cấp (8 Wood Refiner cấp 2, 6 Wood Refiner cấp 5, 4 Stone Refiner cấp 3, một Energy Amp cấp 1 và một Energy Amp cấp 5): cận `zone-capacity` và `packZones` phải ra 622,8, và cả lượt chạy phải kết thúc với `provenBy: "zone-capacity"`. `normalizeInput` phải gộp các dòng cùng loại, cùng cấp và giữ nguyên key của cấu hình mỗi loại một cấp. Thiếu màn RA thì lấy `defaultStage`.
- `validateInput` phải nhận cấu hình trang tự điền ở mọi cấp căn cứ 2 tới 12, và chặn màn RA thấp hơn `defaultStage` (chỉ báo đúng lỗi đó), công trình chưa mở bán, tổng số lượng một loại vượt giới hạn (tính chung mọi cấp), cấp vượt cấp tối đa của căn cứ.
- Hai amp cùng bán kính khác hệ số (căn cứ cấp 6, Wood Refiner 8 cái cấp 2 và 4 cái cấp 3, Energy Amp cấp 1 và cấp 3, còn lại mặc định): cận `zone-capacity` và `packZones` phải ra 1608,4, và cả lượt chạy phải kết thúc với `provenBy: "zone-capacity"`. Cận ra 1610,8 là đã mất phần đếm số center kề.
- `coveredAtBound` phải ra năng lượng bằng cận `zone-capacity` ở cấp 6, 7, 8, 10, bỏ đúng 4 Wood Refiner ở cấp 8 (mọi vùng đầy), giữ mọi refiner ở cấp 10, với cấu hình 6510 giữ đủ 60 refiner và báo hai vùng Efficient Energy Amp phải đầy, trong đó 24 refiner cần từ hai loại center và 8 refiner cần ba loại, và khi refiner khác loại cùng giá trị thì chỉ giữ phần chắc chắn được phủ.
- `FullZoneFilter` khi chỉ vùng Efficient Energy Amp phải đầy: cách đặt amp của bố cục 32 center (cấu hình 6510) phải qua bộ lọc ở mức 32 với cận lãng phí 24, và hai vùng Efficient Energy Amp chồng lên nhau phải bị loại.
- `minimizeCenters` phải gộp center của hai Wood Refiner cách nhau một ô thành một, và giữ nguyên năng lượng của bố cục `packZones` ở cấp 6, 8, 10 mà không thêm center.
- `centerLowerBound` phải ra 11, 20, 23 ở cấp 6, 8, 10; cao hơn là cận sai, vì cận này phải đúng với mọi bố cục có tất cả refiner hoạt động. Bản nhận cả năng lượng phải ra 14 ở cấp 6 với 1672, 20 ở cấp 7 với 2182, 27 ở cấp 8 với 4212, 24 ở cấp 10 với 6690 và 31 ở cấu hình 6510, còn dưới mốc thì bằng cận đơn giản.
- `reduceCenters` chạy trên bố cục `packZones` ở cấp 6, 7, 8, 10 phải giữ mọi refiner hoạt động, năng lượng không giảm, không nhiều center hơn `minimizeCenters`, ra đúng 14 center ở cấp 6 và 20 ở cấp 7, và ở cấp 10 không quá 34 center (số center của kết quả đã lưu trước khi có bước này). Bước này dừng theo số vòng lặp nên kết quả không đổi giữa các lần chạy; chỉ khi máy quá chậm, chạm giới hạn 15 giây mỗi lượt, thì kết quả mới phụ thuộc tốc độ máy.
- `Planner` và server (`PlannerTest`, `ServerTest`, ghi vào thư mục tạm): lượt chạy xong phải ghi file kết quả mà `listResults`, `readResult` và API đọc lại được, không ghi đè kết quả có năng lượng cao hơn; cấu hình lỗi trả 400 mà lượt đang chạy vẫn chạy tiếp; tạm dừng thì ghi bố cục tốt nhất; dừng phải xong ngay cả khi đang tạm dừng; client SSE mới phải nhận sự kiện `state` trước tiên; không có kết quả đã lưu hay bố cục mồi thì cấp 10 mặc định phải lấy bố cục trong `layouts/` và ghi ra 24 center ở 6690. Trạng thái trong snapshot đổi thành `done` trước lần ghi file cuối, nên test muốn đọc file cuối thì chờ sự kiện `state` báo `done` chứ không hỏi vòng snapshot.
- `reduceCentersAtAmps` trên lưới chữ nhật với amp đứng yên ở cách đặt `effAmp:0:0 amp:4:2 amp:1:5 amp:-2:8 effAmp:-4:4` của cấp 10, xuất phát từ `denseCenters`, phải ra đúng 24 center ở 6690. Cách đặt này không nằm gọn trên bản đồ thật.

Sửa server thì chạy thêm cấp 6, 8, 10 qua HTTP: phải ra `provenBy` lần lượt là `zone-capacity`,
`zone-capacity` và `ceiling`. Cấu hình amp khác hệ số ở trên phải ra `zone-capacity` với 6510. Cấp 6 và cấp 7
phải ra `centersProven: true` với 14 và 20 center, cấp 8 và cấp 10 cũng vậy với 27 và 24 center (kết quả đã lưu có
sẵn bố cục đó, server chỉ giữ lại). Chạy ở thư mục nháp không có kết quả đã lưu, bố cục mồi hay `layouts/`
thì cấp 8 vẫn phải ra 27 center nhờ bước thử cách đặt amp (`CenterSweep.kt`, source `center-sweep`, khoảng 5 phút),
còn cấp 10 ra 25 sau 20 phút của bước đó. Lượt chạy chỉ ghi `proven` sau bước thử cách đặt amp, nên muốn kiểm tra
nhanh một cấu hình thì xem `upperBound` bằng `energy` rồi dừng lượt. Sửa bước đó thì chạy `.\gradlew.bat experiment --args="centersweep 10"` (cấp 8 thì `centersweep 8 noreduce`, để bước đó
chạy từ một bố cục còn nhiều center).

Muốn thử giao diện thì chụp bằng Chrome headless với `--timeout`. Kết nối SSE không bao giờ đóng, nên
`--virtual-time-budget` làm Chrome treo. `--dump-dom` và `--screenshot` chạy ngay khi trang load xong; muốn
thử thao tác trên trang thì dựng một trang thử ở thư mục nháp, nhúng `index.html` trong iframe để thao tác
bằng JS, và nhúng thêm `<iframe src="/events" hidden>` để trang không bao giờ load xong, nhờ vậy Chrome chờ
tới `--timeout` rồi mới lấy kết quả. Thao tác hẹn bằng `setTimeout` ngay khi script chạy, vì `onload` của iframe
`index.html` không tới. Mỗi lần chụp dùng một `--user-data-dir` riêng: dùng lại thư mục của lần trước thì Chrome
có thể treo. Trang web ở `web/` không có `/events`: chép trang thử vào `web/dist/` sau khi build, phục vụ bằng
`vite preview`, và thay iframe `/events` bằng `<img hidden>` trỏ tới một server Node chỉ nhận kết nối mà không bao giờ
trả lời (`require('http').createServer(()=>{}).listen(<cổng>)`).

## Vận hành

`.local/results/` là kết quả user đã chạy trên máy này, không track trong git: không xoá hay sửa tay file trong đó.
`layouts/` (có track) là bản chép bố cục của cấu hình mặc định cấp 2 tới 12 từ đó, sinh bằng
`.\gradlew.bat experiment --args="layouts"`: kết quả cấu hình mặc định đổi, hay số liệu công trình hoặc bản đồ đổi, thì chạy lại lệnh này. Server
lấy bố cục trong `layouts/` làm bố cục mồi khi `.local/seeds/` không có file của khoá đó. Server ghi file theo kiểu
nguyên tử (atomic) và không bao giờ ghi đè kết quả có năng lượng cao hơn. Bố cục tốt hơn tìm được ngoài server
(ví dụ bằng `src/experiments`) thì đưa vào qua `.local/seeds/<khoá>.json` rồi chạy cấu hình đó, để server tự ghi;
bố cục mồi ở toạ độ nào cũng được, server tự dời, xoay, lật cho nằm gọn trên bản đồ (`fitToBoard`). Server mà user còn dùng thì mở
trong một cửa sổ riêng bằng
`Start-Process pwsh -UseNewEnvironment -WorkingDirectory <project> -ArgumentList '-NoExit','-Command','.\gradlew.bat run'`;
server chỉ để thử thì chạy nền rồi tắt ngay khi thử xong.

Server đọc `public/` và ghi `.local/results/` theo thư mục làm việc. Muốn thử những cấu hình không cần lưu thì
chép `public/` sang một thư mục nháp, `.\gradlew.bat installDist`, rồi chạy
`java -cp build\install\ra3-energy-planner\lib\* ra3.ServerKt` với thư mục làm việc là thư mục nháp và
`PORT` khác 4317. `java` trong PATH có thể là launcher bật một process java con, nên tắt server thử theo
process đang giữ cổng (`Get-NetTCPConnection -LocalPort <cổng>`), không theo PID của `Start-Process`.

Thời gian chạy và tốc độ đo được tuỳ vào máy, nên ghi ở `.local/measurements.md` của máy đó (kèm máy, ngày
đo, commit), không ghi vào tài liệu có track trong git.
