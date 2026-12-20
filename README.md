# RA3 Energy Planner

![RA3 Energy Planner](web/public/og-image.png)

Trang web tìm cách sắp xếp process center, refiner và amp trong căn cứ New R.I của chế độ Reclamation Algorithm 3
(Relaunch Anchor) trong game Arknights để tạo ra nhiều năng lượng nhất. Bố cục nằm trên bản đồ của cấp căn cứ đang chọn. Bản
đồ lấy từ data game: lưới 31 x 19, trong đó chỉ một số ô đặt được công trình, và mỗi công trình chiếm 1 ô. Mọi
tính toán chạy ngay trong trình duyệt: trang chia việc cho một nhóm Web Worker và hiện tiến độ theo thời gian thực. Trang lưu bố
cục tốt nhất mà nó tìm được cho mỗi cấu hình vào IndexedDB của trình duyệt.

Trang chạy tại https://ra3-energy-planner.nazzinoz.workers.dev. Chỉ muốn xem bố cục tốt nhất cho cấu hình mặc định
của từng cấp căn cứ, hay cho cấu hình khi đã qua RA-8 hoặc RA-15, thì mở [`layouts/`](layouts/README.md).

## Chạy

Trang nằm ở `web/`, viết bằng TypeScript. Cần Node.js và npm; cài thư viện một lần bằng `npm --prefix web install`.

```
npm --prefix web run dev
```

Rồi mở địa chỉ Vite in ra. `npm --prefix web run build` build ra thư mục tĩnh `web/dist/`. Thư mục này đặt trên
host nào cũng chạy được, ở gốc domain hay ở một đường dẫn con đều được. Chạy test bằng `npm --prefix web test`.

Nếu cấu hình đang chọn có bố cục mẫu trong `layouts/` thì trang hiện sẵn bố cục đó, chưa cần bấm "Chạy". Khi bạn đang
xem một lượt chạy, một kết quả đã lưu hay một bố cục được chia sẻ thì phải đổi cấp căn cứ, trang mới chuyển sang bố cục
mẫu. Còn đổi màn RA hay số lượng công trình thì trang vẫn giữ bố cục đang xem. Bấm vào một
refiner trên bản đồ để xem năng lượng của nó, bấm vào amp để xem vùng mà amp đó tác dụng.

Trên trang, chọn cấp căn cứ và màn RA cao nhất đã qua; bảng công trình tự điền số lượng tối đa và cấp
cao nhất mà căn cứ cho phép. Sửa số lượng và cấp công trình cho khớp với căn cứ của bạn rồi bấm "Chạy". Cấu hình nào không
thể có trong game thì trang báo lỗi ngay lúc nhập và khoá nút "Chạy". Các trường hợp đó là: màn RA thấp hơn màn mà
cấp căn cứ đó yêu cầu, công trình chưa mở bán, tổng số lượng một loại công trình (tính chung mọi cấp công trình) vượt giới hạn, hoặc cấp
công trình cao hơn cấp mà căn cứ cho phép. Đổi cấp căn cứ thì trang chuyển sang bản
đồ của cấp đó và hiện bố cục mẫu trên đó. Ô nào không đặt được công trình thì tô xám.
Bấm "Tạm dừng" thì trang huỷ mọi phần việc worker đang chạy; bấm "Tiếp tục" thì trang giao lại các phần việc đó cho
worker, và phần nào cũng chạy lại từ đầu. Bấm "Dừng" thì lượt chạy kết thúc luôn. Bấm "Chạy" lần nữa thì lượt cũ dừng
lại, kết quả của nó được lưu trước khi lượt mới bắt đầu.

Trang có tiếng Việt và tiếng Anh. Lần đầu mở, trang chọn ngôn ngữ theo trình duyệt; chọn lại ở menu cờ góc trên bên
phải thì trang nhớ lựa chọn đó. Giao diện sáng hay tối thì mặc định theo hệ thống; chọn lại ở menu giao diện cạnh menu cờ thì
trang cũng nhớ lựa chọn đó. Cạnh hai menu đó có nút chia sẻ link trang chủ và nút mở repo GitHub. Nút chia sẻ
này và nút "Chia sẻ bố cục" bên dưới mở hộp chia sẻ của hệ điều hành; nếu trình duyệt không có hộp đó, hoặc mở hộp đó
bị lỗi, thì hai nút này copy link.

Nút "Chia sẻ bố cục" tạo link chứa cấp căn cứ và bố cục đang xem, trong phần `#layout=` của URL. Trang suy ra bộ công
trình của cấu hình từ bố cục, còn màn RA thì đặt ở màn thấp nhất mà cấu hình đó cần. Người nhận mở link thì trang điền
cấu hình vào bảng và hiện bố cục dưới dạng bản nháp. Việc này giống nhập một kết quả từ file, chỉ khác là trang chưa
ghi gì vào dữ liệu đã lưu. Trang tự tính lại năng lượng và số center, rồi so các số đó với kết quả đã lưu của cùng cấu hình.
Người nhận vẫn dời, xoay, lật được bố cục. Bấm "Huỷ" thì trang bỏ hết các phép dời, xoay, lật đã làm; nếu chưa làm
phép nào thì bấm "Huỷ" sẽ bỏ luôn bản nháp. Bấm "Lưu" thì trang ghi bố cục đó thành kết quả nếu chưa có kết quả, hoặc
nếu bố cục tốt hơn kết quả đã lưu (năng lượng cao hơn, hay cùng năng lượng mà ít center hơn). Cùng năng lượng và cùng
số center thì trang thay bố cục của kết quả đã lưu. Nếu kết quả đã lưu tốt hơn thì nút "Lưu" bị khoá. Cờ `proven`
không đi theo link. Nếu link hỏng, hoặc bố cục trong link có hai công trình (kể cả center) nằm chung một ô, hoặc có refiner
chưa hoạt động, thì trang báo lỗi phía trên bản đồ.

Nếu bạn đã tìm được bố cục ở chỗ khác, chẳng hạn bố cục do lệnh `fixed` trong `src/experiments` in ra, thì dán JSON
của nó vào ô "Bố cục mồi" rồi chạy cấu hình ứng với bố cục đó. JSON có thể là chính bố cục, hoặc bố cục bọc trong
`{"layout": ...}`. Bố cục mồi đặt ở toạ độ nào cũng được, nhưng không được có hai công trình (kể cả center) nằm
chung một ô. Trang thử dời, xoay và lật bố cục để nằm gọn trên các ô đặt được của bản đồ (`fitToBoard`). Thử mọi cách mà bố cục
vẫn không vừa thì trang bỏ bố cục đó. Khi bắt đầu chạy, trang dùng cả bố cục mồi lẫn kết quả đã lưu làm điểm xuất phát, và xét bố cục mồi
trước. Trang cũng tìm cách giảm số center trong bố cục mồi như với các bố cục khác, rồi lưu bố cục theo quy tắc ở mục
Kết quả đã lưu. Nếu năng lượng của bố cục mồi đã chạm cận trên và số center đã chạm cận dưới thì trang lưu luôn, không
tìm thêm. Trong `layouts/` có sẵn bố cục mẫu cho cấu hình mặc định của mỗi cấp căn cứ, và
cho cấu hình khi đã qua RA-8 (căn cứ cấp 2 tới 5) hoặc RA-15 (căn cứ cấp 6, 7). Khi chạy một cấu hình có bố cục mẫu mà không có bố cục
mồi, trang lấy bố cục mẫu đầu tiên của cấu hình đó làm bố cục mồi. Nhờ vậy, dù chưa chạy lần nào trên trình duyệt đó, trang vẫn ra ngay
bố cục tốt nhất đã biết.

Phần Kotlin ở `src/experiments` dùng chung mô hình với trang, và dùng OR-Tools CP-SAT để chứng minh số center ít
nhất cần có. Phần này cần JDK 17 trở lên; Gradle wrapper tự tải Gradle và thư viện ở lần chạy
đầu. Chạy test bằng `.\gradlew.bat test` (macOS hay Linux thì `./gradlew test`), chạy thí nghiệm bằng
`.\gradlew.bat experiment --args="..."` (danh sách lệnh ở đầu `Experiments.kt`).

## Cấu trúc

Số liệu công trình và bản đồ nằm ở `data/buildings.json` và `data/boards.json`, dùng chung cho cả hai phần: Gradle
đưa `data/` vào classpath, còn trang import lúc build. Trang nằm ở `web/` (npm, Vite, vitest, Preact). Toàn bộ code
Kotlin nằm ở source set `src/experiments`, package `ra3` cho mô hình và các cận, `ra3.experiments` cho các lệnh thí
nghiệm; test Kotlin (`src/test`) chạy trên cùng code đó. Phần Kotlin chỉ dùng để chứng minh, trang không cần nó.

Các file sau trong `web/src/` là bản port của file cùng tên trong `src/experiments/kotlin/ra3/`: `Model`,
`JsonCodec`, `Anneal`, `ZoneBound`, `ZonePack`, `Search`, `Centers`, `CenterReduce`, `AmpConfigs`, `AmpFilter`,
`FullZoneFilter`, `CenterSweep`. Các file chỉ có bản TS là `Solver.ts` (một lượt chạy), `Planner.ts` (quản lý lượt
chạy và quy tắc ghi kết quả), `Storage.ts` (IndexedDB), `App.tsx` (giao diện), `I18n.ts` (chữ tiếng Việt và tiếng Anh), `Theme.ts` (giao diện sáng, tối hay theo hệ thống), `Errors.ts` (mã lỗi người
dùng thấy), `ShareLink.ts` (link chia sẻ bố cục), `Transform.ts` (dời, xoay, lật bố cục trên trang), `Jobs.ts` và `worker.ts` (chia việc
cho nhóm worker), và `bench.ts` (trang `bench.html` đo tốc độ song song, không có trong bản build).

`web/public/` chứa icon của trang và `og-image.png`. File `og-image.png` là ảnh mà mạng xã hội hiển thị kèm theo khi có
người chia sẻ link. Các thẻ `og:` trong `web/index.html` ghi địa chỉ đầy đủ của trang, có cả domain, nên đổi domain thì
phải sửa cả các thẻ đó.

`fixtures/` chứa các ca test dùng chung cho cả bản Kotlin lẫn bản TS. `layouts/` chứa bố cục mẫu đã chứng minh là tối
ưu cho cấu hình mặc định của cấp 2 tới 12, và cho cấu hình khi đã qua RA-8 (cấp 2 tới 5) hoặc RA-15 (cấp 6, 7). Trang đóng gói các bố cục này để dùng làm bố cục mồi.
Trang cũng lấy bố cục đầu tiên trong mỗi file làm bố cục mẫu hiện sẵn cho cấu hình của file đó.

## Cách hoạt động

Mỗi lượt chạy tính cận trên năng lượng, rồi tìm bố cục bằng ba cách: dựng bố cục theo vùng amp, simulated annealing,
và duyệt theo phương pháp sinh. Bố cục nào chạm cận trên thì lượt chạy kết thúc và kết quả được đánh dấu là tối ưu.
Mỗi lần tìm ra bố cục tốt hơn, trang tìm cách giảm số center của bố cục đó rồi mới lưu. Chi tiết nằm trong `docs/`:

- [`docs/model.md`](docs/model.md): bản đồ căn cứ, khi nào refiner hoạt động, center và amp tác dụng ra sao.
- [`docs/search.md`](docs/search.md): các giai đoạn của một lượt chạy, bước dựng theo vùng amp, bộ duyệt, bước giảm center và bước thử cách đặt amp.
- [`docs/bounds.md`](docs/bounds.md): mức trần, cận theo sức chứa vùng, cận chia kho theo vùng, cận có được nhờ duyệt hết cây, và các mức năng lượng tối ưu đã chứng minh.
- [`docs/min-centers.md`](docs/min-centers.md): chứng minh số center ít nhất bằng CP-SAT (lệnh `offsets`, `sweep`) và các số đã biết.
- [`docs/failed-approaches.md`](docs/failed-approaches.md): những hướng đã thử mà không giúp được gì.
- [`docs/testing.md`](docs/testing.md): các ca test, cách kiểm tra trên trang và cách chụp giao diện.

## Kết quả đã lưu

Mỗi cấu hình có một kết quả trong IndexedDB của trình duyệt. Trình duyệt nào giữ kết quả của riêng trình duyệt đó,
và xoá dữ liệu trình duyệt thì mất hết kết quả. Nút "Xuất ra file" ghi mọi kết quả ra một file JSON, nút "Nhập từ
file" đọc lại. Khi nhập, trang chỉ tin phần cấu hình và bố cục, còn năng lượng thì tính lại. Cờ
`proven` và cận trên trong file chỉ được giữ khi đủ ba điều: năng lượng ghi trong file khớp với số tính lại, file có
ghi `provenBy`, và cận trên không thấp hơn năng lượng tính lại mà cũng không cao hơn mức trần. Kết quả nào có bố cục không khớp bộ công trình, nằm ngoài bản đồ
hay có hai công trình (kể cả center) nằm chung một ô thì trang bỏ qua. Nếu kết quả đang lưu có cận trên thấp hơn cận trên
trong file thì nhập xong trang vẫn giữ cận trên đang lưu. Khoá của mỗi kết quả ghép từ số lượng và cấp của từng công trình, cuối cùng là tên bản đồ, ví dụ
`wood-12x5_stone-12x5_..._effAmp-2x5_base8`. Tên bản đồ được đặt theo cấp căn cứ thấp nhất dùng bản đồ đó
(`base2`, `base4`, `base6`, `base8`), nên các cấp căn cứ dùng chung bản đồ cũng dùng chung kết quả.

Trang ghi kết quả mỗi khi tìm ra bố cục tốt hơn, khi bấm "Tạm dừng", khi lượt chạy dừng (bấm "Dừng" hoặc bấm "Chạy"
lần nữa) và khi lượt chạy xong. Kết quả mới ghi đè
kết quả đã lưu khi năng lượng cao hơn. Nếu năng lượng bằng nhau thì giữ bố cục cần ít center hơn; nếu số center cũng
bằng nhau thì giữ bố cục đã lưu.

Khi xem một kết quả đã lưu, bạn có thể dời, xoay trái, xoay phải, lật ngang và lật dọc cả bố cục bằng các nút tương
ứng. Các phép này không đổi năng lượng hay số center, chỉ đổi chỗ đặt trên bản đồ, nên bạn dùng chúng để chọn một bố
cục nhìn vừa mắt. Nếu `layouts/` có bố cục mẫu cho cấu hình đó, cùng năng lượng và cùng số center với kết quả, thì
hai nút mũi tên cạnh chữ "Bố cục mẫu" chuyển lần lượt qua từng bố cục mẫu để xem. Xoay và lật giữ nguyên tâm của bố cục,
nên bố cục có thể tràn ra ngoài bản đồ; khi đó trang vẽ thêm cả phần tràn ra ngoài. Bấm các nút này, kể cả hai nút
chuyển bố cục mẫu, thì trang chỉ đổi bố cục hiện trên màn hình, chưa ghi gì vào kết quả đã lưu. Chuyển sang bố cục mẫu
khác chỉ để xem, nên nút "Lưu" chưa bật. Nút này chỉ bật khi bạn đã dời, xoay hay lật bố cục gốc. Bố cục gốc là bố cục
mẫu vừa chuyển tới, hoặc bố cục đã lưu nếu bạn chưa chuyển sang mẫu nào. Nút "Huỷ" thì bật khi bản đồ đang hiện một bố
cục khác bố cục đã lưu, kể cả khi bạn chỉ chuyển sang mẫu khác. Công trình nào đè lên ô không đặt được hay nằm ngoài bản
đồ thì có viền đỏ, và lúc đó nút "Lưu" bị khoá. Bấm "Lưu" thì bố cục trên màn hình thay cho bố cục của kết quả, còn
"Huỷ" thì quay về bố cục đã lưu. Bố cục bạn lưu theo
cách này không bị lượt chạy sau ghi đè, trừ khi lượt đó tìm ra bố cục tốt hơn. Trong kết quả còn có số node đã duyệt và
vị trí k/N trong bộ duyệt, tức là bố cục thứ k trên tổng số N (xem [`docs/search.md`](docs/search.md)). Lượt chạy nào
cũng duyệt lại từ đầu, nên hai số này là của lượt chạy gần nhất. Trang còn lưu trạng thái chạy dở của bước thử các cách
đặt amp. Trang giới hạn dung lượng dữ liệu ở mức 50 MB. Nếu ghi vượt mức đó thì trang tự xoá các trạng thái chạy dở cũ nhất
trước, chứ không bao giờ tự xoá kết quả. Xoá rồi mà vẫn thiếu chỗ thì trang mở bảng để bạn tự chọn mục cần xoá.

Mỗi kết quả chứa bố cục (`layout`), bản vẽ bằng chữ để dán vào tin nhắn (`layoutText`), năng lượng, mức
trần (`ceiling`), cận trên tốt nhất (`upperBound`) và nguồn của nó (`upperBoundSource`), `proven` và
`provenBy`, cùng các giả định của mô hình. `provenBy` là `ceiling` nếu chạm mức trần, `zone-capacity` nếu
chạm cận theo sức chứa vùng, `zone-split` nếu chạm cận chia kho theo vùng, `exhaustive` nếu đã duyệt hết. Trong kết quả còn có số center của bố cục (`centers`), cận dưới cho số center
(`centersLowerBound`) và `centersProven`. `centersProven` là `true` khi mọi refiner hoạt động và số center bằng cận
dưới. Nếu cấu hình có trong bảng `PROVEN_CENTER_BOUNDS` và năng lượng đạt mức bảng ghi cho cấu hình đó, thì cận dưới
lấy luôn số trong bảng. Số đó là cận đã chứng minh riêng cho cấu hình này. Nếu không thì cận dưới là cận đơn giản, tính
từ chỗ mỗi loại center có bao nhiêu refiner cần tới nó (xem [`docs/min-centers.md`](docs/min-centers.md)).

## Deploy

Trang chạy trên Cloudflare Workers dạng static assets. Worker `ra3-energy-planner` liên kết với repo GitHub
`nazzinoz/ra3-energy-planner` qua Workers Builds. Khi có push lên `main`, Cloudflare chạy build command
`npm --prefix web ci && npm --prefix web run build`, rồi chạy `npx wrangler deploy`. Root directory của build là gốc repo
chứ không phải `web/`, vì lúc build Vite import cả `data/` và `layouts/` ở thư mục cha. `wrangler.jsonc` ở gốc repo
chỉ cho upload `./web/dist`, nên chỉ những gì Vite đưa vào bản build mới lên trang.

## Nguồn số liệu

Số liệu và bản đồ lấy từ repo
[ArknightsAssets/ArknightsGamedata](https://github.com/ArknightsAssets/ArknightsGamedata). Số liệu lấy
theo bản CN (thư mục `cn/`, phần `sandbox_2`), vì thư mục `en/` của repo này chưa có bảng cấu hình của RA3. Còn tên công
trình thì lấy theo bản EN (thư mục `en/`). Lần đối chiếu ngày 20/12/2026 với data của bản EN cho thấy
số liệu và bản đồ của trang khớp hoàn toàn. Giá, số lượng tối đa
có thể đặt và điều kiện nâng cấp nằm trong `sandbox_perm_table.json`. Số liệu năng lượng và hệ số amp nằm trong `skill_table.json`, còn phạm vi của amp nằm trong
`range_table.json`. Toàn bộ số liệu vừa kể được gom vào `data/buildings.json`. Bản đồ căn cứ nằm trong
`data/boards.json`, lấy từ `levels/obt/sandbox/sandbox_2/level_sandbox2_0N.json` của bản CN.

Cảm ơn [ashleney](https://github.com/ashleney) đã duy trì repo ArknightsAssets/ArknightsGamedata.

Tên "Arknights" và mọi nội dung trong game thuộc về Hypergryph / Yostar. Đây là một công cụ do fan làm,
không liên quan tới hai công ty này.

## License

Mã nguồn (`web/`, `src/`), ca test trong `fixtures/`, bố cục trong `layouts/`, tài liệu trong `docs/`, và config với
tài liệu ở thư mục gốc đều phát hành theo [MIT-0](LICENSE). License này không áp dụng cho `data/`, vì đó là số
liệu và bản đồ lấy từ data game. License này cũng không áp dụng cho Gradle wrapper (`gradlew`, `gradlew.bat`,
`gradle/wrapper/`), vì Gradle wrapper theo Apache License 2.0 của Gradle.
