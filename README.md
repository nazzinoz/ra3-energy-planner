# RA3 Energy Planner

Trang web tìm bố cục process center, refiner và amp cho nhiều năng lượng nhất trong căn cứ New R.I của
Reclamation Algorithm 3 (Relaunch Anchor, Arknights). Bố cục nằm trên bản đồ căn cứ của cấp đang chọn, lấy từ
data game: lưới 31 x 19, trong đó chỉ một phần ô đặt được công trình, và mỗi công trình chiếm 1 ô. Mọi tính toán
chạy ngay trong trình duyệt, chia cho một nhóm Web Worker, và trang hiện tiến độ theo thời gian thực. Bố cục tốt
nhất tìm được cho mỗi cấu hình được lưu trong IndexedDB của trình duyệt.

Chỉ muốn xem bố cục tốt nhất cho cấu hình mặc định của từng cấp căn cứ thì mở [`layouts/`](layouts/README.md).

## Chạy

Trang nằm ở `web/`, viết bằng TypeScript. Cần Node.js và npm; cài thư viện một lần bằng `npm --prefix web install`.

```
npm --prefix web run dev
```

Rồi mở địa chỉ Vite in ra. `npm --prefix web run build` build ra thư mục tĩnh `web/dist/`. Thư mục này đặt trên
host nào cũng chạy được, ở gốc domain hay ở một đường dẫn con đều được. Chạy test bằng `npm --prefix web test`.

Trên trang, chọn cấp New R.I và màn RA cao nhất đã qua; bảng công trình tự điền số lượng tối đa và cấp
cao nhất mà căn cứ cho phép. Sửa số lượng và cấp cho khớp với căn cứ của bạn rồi bấm "Chạy". Cấu hình nào không
thể có trong game thì trang báo lỗi ngay lúc nhập và khoá nút "Chạy". Các trường hợp đó là: màn RA thấp hơn màn mà
cấp căn cứ bắt buộc, công trình chưa mở bán, tổng số lượng một loại (tính chung mọi cấp) vượt giới hạn, hoặc cấp
công trình vượt cấp tối đa của căn cứ. Đổi cấp căn cứ thì trang hiện bản đồ của cấp đó, ô không đặt được tô xám.
Bấm "Tạm dừng" thì mọi việc đang chạy bị huỷ; bấm "Tiếp tục" thì những việc đó được giao lại và mỗi việc chạy lại
từ đầu. Bấm "Chạy" lần nữa thì lượt cũ dừng lại, kết quả của nó được lưu trước khi lượt mới bắt đầu.

Phần Kotlin ở `src/experiments` dùng chung mô hình với trang, và dùng OR-Tools CP-SAT để chứng minh số center ít
nhất (xem mục Số center ít nhất). Phần này cần JDK 17 trở lên; Gradle wrapper tự tải Gradle và thư viện ở lần chạy
đầu. Chạy test bằng `.\gradlew.bat test` (macOS hay Linux thì `./gradlew test`), chạy thí nghiệm bằng
`.\gradlew.bat experiment --args="..."` (danh sách lệnh ở đầu `Experiments.kt`).

## Cách tìm

Mỗi lượt có ba giai đoạn. Giai đoạn đầu tính cận theo sức chứa vùng (xem mục bên dưới), rồi tìm một mốc
ban đầu, tức là năng lượng của bố cục tốt nhất tìm được tới lúc đó, theo hai cách: dựng bố cục theo vùng
amp, và chạy simulated annealing 8 lần. Mốc càng cao thì các giai đoạn sau bỏ được càng nhiều nhánh. Nếu
cấu hình đã có kết quả lưu từ trước, kết quả đó cũng được dùng làm mốc. Mốc nào chạm cận thì lượt chạy kết
thúc ngay, kết quả được đánh dấu là tối ưu.

Bước dựng bố cục xếp vùng của các amp sát nhau mà không chồng lên nhau, quanh mỗi vùng có một vòng ô ngay
bên ngoài để làm center. Mỗi vùng cùng vòng ô đó được đặt vào chỗ đầu tiên (theo hàng rồi cột) mà mọi ô đều đặt
được công trình, vùng lớn trước. Nó chia amp thành từng nhóm cùng hệ số và xếp nhóm hệ số cao trước, để refiner có
năng lượng gốc cao vào vùng của amp hệ số cao. Trong mỗi nhóm, nó thử lấp đầy các vùng bằng những refiner có
năng lượng gốc cao nhất còn lại. Trước hết nó chia số refiner đó cho từng vùng, đếm theo loại center mỗi
refiner cần. Với mỗi vùng, nó thử các cách chọn ô làm center (bỏ qua những cách chỉ khác nhau qua phép xoay
hay lật), chọn loại cho từng center, rồi mới ghép refiner vào những ô còn lại. Không lấp đầy được thì nó
quay về quay lui theo từng ô, vùng nhỏ trước, vì vùng lớn còn nhiều chỗ nên dễ nhận phần còn lại. Refiner
không còn chỗ trong vùng nào thì được đặt ra ngoài, mỗi cái kèm những center nó cần. Cả hai cách đều có giới
hạn số nút, nên bước này có thể không tìm ra cách xếp chạm cận, dù thật ra có cách xếp như vậy.

Giai đoạn hai tính cận chia kho theo vùng. Giai đoạn này chỉ chạy khi mọi amp cùng loại, cùng cấp, và
chạy tối đa 2 phút. Cách tính có ở mục "Cận chia kho theo vùng" bên dưới. Nếu mốc chạm cận này thì lượt chạy kết thúc
luôn, kết quả được đánh dấu là tối ưu.

Giai đoạn cuối duyệt theo phương pháp sinh, tức là sinh lần lượt từng bố cục. Bộ duyệt đi qua từng
ô đặt được, hết hàng này sang hàng kia, trong mỗi hàng thì đi từ cột đầu tới cột cuối. Ở mỗi ô, nó thử đặt từng loại
refiner hay amp còn lại, hoặc để ô đó trống; ô trống là chỗ đặt được process center. Tới cuối mỗi nhánh
mới chọn loại cho từng center. Bản đồ không giữ nguyên khi dời, xoay hay lật, nên bộ duyệt không bỏ qua bố cục nào
theo đối xứng. Nó bỏ qua hai loại nhánh:

- Nhánh chắc chắn không vượt được mốc: lấy mức trần (xem định nghĩa ở dưới) trừ đi phần năng lượng chắc chắn đã mất mà vẫn không cao hơn mốc. Phần chắc chắn mất là phần của những refiner mà bộ duyệt đã chốt hết các ô xung quanh, nhưng không có amp mạnh nhất nào phủ tới.
- Nhánh có refiner không còn đủ ô kề trống cho các loại center nó cần.

Trang hiển thị bố cục thứ k trên tổng số N, kèm phần trăm cây đã duyệt xong. N là số cách đặt toàn bộ
refiner và amp vào các ô đặt được, chưa bỏ nhánh nào. Mỗi nhánh bị bỏ qua được tính là đã xong, nên k
nhảy cả đoạn. Với cấu hình lớn, N cỡ 10^80 trở lên, lớn tới mức không bao giờ duyệt hết được. Trên trang, bộ
duyệt chạy tuần tự trong một worker.

Trước khi hiện lên trang và lưu lại, mỗi bố cục tốt nhất mới được giảm số center. Bước cơ bản giữ nguyên
chỗ của refiner và amp, chọn lại center sao cho refiner nào cũng vẫn đủ loại center nó cần, với số center ít
nhất. Năng lượng vì thế không đổi. Bước này chia refiner thành từng cụm không chung ô trống kề nào rồi giải mỗi
cụm bằng nhánh cận, có giới hạn số nút; hết giới hạn thì giữ cách tốt nhất đã tìm được, không bao giờ nhiều
center hơn bố cục gốc. Số center ra ở đây chỉ ít nhất với chỗ đặt refiner sẵn có.

Bố cục từ kết quả đã lưu, từ bước dựng theo vùng amp và từ simulated annealing còn qua thêm một bước dời
cả refiner lẫn amp (`CenterReduce.kt`). Bước này chạy simulated annealing trên tập center và vị trí amp, bắt
đầu từ chính bố cục đó. Mỗi lần biến đổi thì thêm, bỏ hay dời một center, đổi loại một center, hoặc dời một
amp cùng các center quanh nó đi một ô. Trạng thái của simulated annealing không gồm refiner: sau mỗi lần biến
đổi, refiner được xếp lại tối ưu vào các ô trống kề center. Refiner đặt được vào ô nào kề đủ các loại center
nó cần, và đặt ở đó thì nó cho năng lượng gốc nhân với hệ số amp của ô. Các ô chỉ khác nhau ở tập loại center
kề và hệ số amp, nên việc xếp refiner quy về một bài toán vận tải nhỏ, giải chính xác bằng luồng chi phí nhỏ
nhất. Năng lượng được phép tụt tạm thời, nhưng chỉ bố cục có năng lượng không thấp hơn bố cục ban đầu mới được
nhận làm kết quả.

Bước này chạy 3 vòng nối tiếp, mỗi vòng 16 lượt song song bắt đầu từ bố cục tốt nhất của vòng trước. Mỗi lượt
dừng sau một số lần lặp cố định, nên kết quả không phụ thuộc tốc độ máy; giới hạn 15 giây mỗi lượt chỉ để
phòng khi máy quá chậm. Với cấu hình mặc định, bố cục dựng theo vùng amp đi từ 28 xuống 14 center ở cấp 6 (đúng
bằng số ít nhất, xem mục Số center ít nhất), từ 53 xuống 30 ở cấp 8 (số ít nhất là 27), từ 63 xuống 26
ở cấp 10 (cận dưới là 24). Bộ duyệt có thể
trả về bố cục mới liên tục, nên bố cục từ bộ duyệt chỉ qua bước chọn lại center ở đoạn trên.

Bước dời amp chỉ dời amp từng ô một, nên hay mắc ở một cách đặt amp không đạt số center ít nhất, như 26 center ở
cấp 10. Vì vậy, khi năng lượng đã chứng minh tối ưu mà số center vẫn còn trên cận dưới (xem đoạn sau), lượt chạy
thử thêm nhiều cách đặt amp (`CenterSweep.kt`) trước khi kết thúc lượt chạy. Những refiner đang nằm trong vùng
amp được coi là phải nằm trong vùng. Bước này xét lần lượt từng mức N, bắt đầu từ cận dưới. Ở mỗi mức, nó liệt kê
mọi cách đặt amp mà các vùng chạm nhau, giữ những cách qua được bộ lọc ở mục Số center ít nhất với giới hạn N
center, rồi xếp chúng theo số ô có g = 0 giảm dần. Mỗi cách đặt được thử bằng hai lượt simulated annealing ngắn,
amp đứng yên, center xuất phát dày đặc quanh các amp. Lượt ngắn nào ra không quá số center tốt nhất hiện có thì
cách đặt đó được chạy tiếp simulated annealing đầy đủ, 16 lượt x 3 vòng. Bố cục tốt nhất xuống tới N thì bước này
dừng, vì các mức dưới N đã thử hết; hết thời gian tối đa nhập trên trang (mặc định 20 phút, không tính lúc tạm
dừng) thì cũng dừng. Trạng thái của bước này được lưu lại, nên lần sau bấm "Chạy tiếp" với cùng cấu hình thì nó
làm tiếp từ chỗ đã dừng, kể cả khi lần trước dừng giữa lúc liệt kê. Bộ lọc ở đây chỉ để chọn
cách đặt nào thử trước, nên bước này không chứng minh được số center ít nhất. Cách đặt mà các vùng tách thành
nhiều nhóm xa nhau thì không được thử. Mỗi cách đặt (toạ độ tương đối) được dời, xoay hoặc lật lên bản đồ, ở chỗ
có nhiều ô đặt được nhất trong vùng và vành ngoài. Với cấu hình mặc định cấp 10 không có kết quả đã lưu hay bố cục
mồi, 20 phút của bước này chỉ đưa bố cục từ 26 xuống 25 center.

Số center có một cận dưới đơn giản. Mỗi center chỉ có 4 ô kề, nên kích hoạt được tối đa 4 refiner. Vì vậy,
muốn mọi refiner đều hoạt động thì với mỗi loại center, bố cục cần ít nhất bằng số refiner cần loại đó chia 4,
làm tròn lên. Cộng ba loại lại là ra cận. Cấu hình mặc định cấp 6, 8, 10 có cận lần lượt là 11, 20, 23,
trong khi số center ít nhất thật là 14, 27, và ở cấp 10 là ít nhất 24. Cận này lỏng; mục "Số center ít nhất" ở dưới chứng minh các số
đó. Cận chứng minh riêng như vậy được ghi vào bảng `PROVEN_CENTER_BOUNDS`
trong `Centers.kt`, theo khoá cấu hình và mốc năng lượng mà cận đúng.

Chỉ khi năng lượng cao hơn thì kết quả mới ghi đè lên kết quả đã lưu. Năng lượng bằng nhau thì giữ bố cục nào cần
ít center hơn.

Có bố cục tìm được ở chỗ khác, ví dụ bố cục mà lệnh `fixed` trong `src/experiments` in ra, mà muốn đưa vào trang thì
dán JSON của nó vào ô "Bố cục mồi" rồi chạy cấu hình đó. JSON là bản thân bố cục, hoặc bố cục bọc trong
`{"layout": ...}`. Bố cục mồi đặt ở toạ độ nào cũng được: trang thử dời, xoay và lật để nó nằm gọn trên các ô đặt
được của bản đồ, không cách nào nằm gọn thì bỏ. Trang ưu tiên bố cục mồi hơn kết quả đã lưu, cho nó qua bước giảm
center như mọi nguồn khác, rồi ghi theo quy tắc ở đoạn trên. Cấu hình mặc định của mỗi cấp căn cứ có bố cục mẫu
trong `layouts/`; không có bố cục mồi thì trang lấy bố cục mẫu đó làm bố cục mồi. Nhờ vậy trình duyệt chưa chạy
lần nào cũng ra ngay bố cục tốt nhất đã biết.

Mức trần là năng lượng khi mọi refiner đều hoạt động và được nhân hệ số amp lớn nhất; không bố cục nào
vượt được mức này. Có bốn cách để một kết quả được đánh dấu là tối ưu: năng lượng chạm mức trần, như ở
cấp 10; năng lượng chạm cận theo sức chứa vùng, như ở cấp 6 và cấp 8; năng lượng chạm cận chia kho theo
vùng; hoặc bộ duyệt duyệt hết cây. Cấu hình nào chưa chứng minh được thì trang ghi rõ năng lượng hiện tại
còn cách cận trên bao nhiêu.

## Cận theo sức chứa vùng

Trong mục này, "năng lượng gốc" của refiner là năng lượng khi chưa nhân hệ số amp. Gán mỗi refiner được phủ
cho amp có hệ số lớn nhất trong các amp phủ nó. Khi đó năng lượng của bố cục bằng tổng năng lượng gốc,
cộng thêm phần của từng amp: lấy tổng năng lượng gốc của các refiner gán cho amp đó nhân với (hệ số - 1).

Xét riêng một amp. Các refiner gán cho nó nằm trong vùng hình thoi quanh nó, và refiner nào cũng cần ít
nhất một center kề. Giả sử trong vùng, ô nào không đặt refiner thì đều là center, trừ ô amp ở giữa, và cả
vòng ô sát bên ngoài vùng cũng là center. Như vậy điều kiện này chỉ có thể dễ thoả hơn thực tế chứ không khó
hơn được. Với điều kiện dễ hơn đó, vùng đặt được tối đa bao nhiêu refiner thì số đó gọi là sức chứa của
vùng. Sức chứa chỉ phụ
thuộc bán kính, và bộ tính cận tìm nó bằng cách duyệt hết mọi cách chọn ô. Vùng bán kính 2 (Energy Amp)
chứa tối đa 10 refiner, vùng bán kính 3 (Efficient Energy Amp) chứa tối đa 20.

Vậy số refiner gán cho mỗi amp không vượt quá sức chứa vùng của nó. Ở cấp 8, ba Energy Amp và một Efficient
Energy Amp đều có hệ số 1,4, nên trong 54 refiner chỉ phủ được tối đa 3 x 10 + 20 = 50 cái. Vậy có ít nhất 4
refiner không được phủ. Thiệt ít nhất là khi 4 cái đó là 4 cái có năng lượng gốc thấp nhất, tức 4 Wood
Refiner, mỗi cái 24. Mức trần là 4250,4,
nên cận trên là 4250,4 - 4 x 24 x 0,4 = 4212.

Chỉ đếm số refiner thì cận lỏng khi vùng phải nhận nhiều refiner cần hai hay ba loại center, vì refiner cần
c loại center thì phải kề ít nhất c center. Lấy vùng bán kính 2 làm ví dụ. Muốn chứa 10 refiner thì trong
vùng chỉ còn 2 ô làm center, hai ô đó phải nằm chéo đối nhau qua ô amp, và 4 ô sát amp thì mỗi ô kề đúng
một center. Vì thế khi vùng chứa đủ 10 refiner thì tối đa chỉ có 6 cái trong đó cần hai loại center. Bộ tính
cận xét thêm điều này. Với mỗi bán kính, nó duyệt mọi cách chọn tập ô center trong vùng (vòng ô sát bên ngoài
vùng vẫn coi là center hết), rồi đếm số ô còn lại kề ít nhất 1, 2 và 3 center. Từ đó nó biết một vùng nhận
được những tổ hợp nào, tức là bao nhiêu refiner cần 1 loại center, bao nhiêu cái cần 2 loại, bao nhiêu cái
cần 3 loại. Một vùng có đặt được các refiner đó hay không chỉ phụ thuộc vào mấy con số này, vì refiner kề
càng nhiều center thì càng dễ đặt.

Sau đó bộ tính cận chia refiner cho các amp sao cho năng lượng lớn nhất, mỗi vùng nhận một tổ hợp mà nó chứa
được. Hai refiner cần cùng số loại center thì đổi chỗ cho nhau giữa hai vùng được, đổi xong vùng nào cũng vẫn
chứa nổi. Vì vậy, trong mỗi nhóm refiner cần cùng số loại center, refiner có năng lượng gốc cao hơn luôn được
gán cho amp hệ số cao hơn. Bộ tính cận đi qua các amp từ hệ số cao xuống thấp, và dùng quy hoạch động theo số
refiner mỗi nhóm đã được gán. Năng lượng lớn nhất tìm được là cận trên. Cận này áp dụng được với mọi cấu hình có amp, kể cả khi các amp khác loại hay khác cấp.
Nó chỉ đếm số center kề chứ không xét loại center, nên vẫn có thể cao hơn cận chia kho theo vùng.

## Cận chia kho theo vùng

Mục này nói "năng lượng gốc" của refiner là năng lượng khi chưa nhân hệ số amp. Khi mọi amp giống nhau,
phần năng lượng amp cộng thêm tỉ lệ với tổng năng lượng gốc của các refiner được phủ, nên chỉ cần chặn
tổng đó.

Mỗi refiner được amp phủ thì gán cho một amp phủ nó. Xét riêng một amp: tổng năng lượng gốc của các
refiner gán cho nó không thể cao hơn đáp án tối ưu của bài toán "một vùng amp riêng lẻ". Trong bài đó,
vùng hình thoi quanh amp chỉ chứa refiner hoặc center, còn vòng ô sát bên ngoài hình thoi thì toàn là
center. Bài này dễ hơn thực tế, vì ô nào trong thực tế là refiner của amp khác hay là một amp khác thì ở
đây được coi là center. Các amp lại dùng chung một kho refiner. Vậy tổng năng lượng gốc của các refiner
được phủ không vượt quá đáp án tối ưu của bài toán chia kho refiner cho các vùng, trong đó mỗi vùng được
giải riêng.

Để kiểm tra xem có cách chia nào cho tổng năng lượng gốc vượt ngưỡng T không: nếu có m vùng và tổng vượt
T thì phải có một vùng vượt T/m. Bộ tính cận liệt kê mọi tập refiner mà một vùng chứa được và có tổng năng
lượng gốc trên T/m. Với mỗi tập đó, nó kiểm tra tiếp m - 1 vùng còn lại với phần kho còn lại. Ngưỡng đầu
tiên lấy từ bố cục tốt nhất hiện có. Tìm được cách chia vượt ngưỡng thì nâng ngưỡng lên rồi kiểm tra lại;
không còn cách chia nào vượt thì ngưỡng đó cho ra cận trên. Cách
này cần mọi vùng giống hệt nhau, nên chỉ áp dụng khi mọi amp cùng loại và cùng cấp. Vùng của Efficient
Energy Amp (24 ô) lớn hơn nhiều so với vùng Energy Amp (12 ô), nên có thể hết 2 phút mà chưa xong.

## Số center ít nhất

Cấu hình mặc định cấp 6 và cấp 7 đều có hai Energy Amp. Muốn đạt năng lượng tối ưu thì cấp 6 (1672) cần ít
nhất 14 center, cấp 7 (2182) cần ít nhất 20 center. Bước dời refiner và amp ở trên dựng được bố cục đúng 14 và
20 center, nên đó là số center ít nhất.

Cận dưới này tính bằng máy, giải riêng cho từng độ lệch giữa hai amp. Mô hình CP-SAT ở
`src/experiments/kotlin/ra3/experiments/OffsetBound.kt` giữ cố định hai amp và xét từng ô trong vùng cách một
amp không quá 4 ô, gọi là vùng xét chi tiết. Refiner ở xa hơn thì không được amp nhân năng lượng, nên mô hình
không xét riêng từng refiner đó, mà chỉ đếm mỗi center kích hoạt được bao nhiêu refiner. Center nằm ngoài vùng
xét chi tiết thì kề được tối đa 4 refiner. Center nằm ở mép vùng đó thì kề được nhiều nhất bao nhiêu refiner
bên ngoài là bằng số cạnh của nó quay ra ngoài.

Bố cục thật nào trên lưới có hai amp lệch nhau như vậy cũng là một lời giải của mô hình, với cùng số center.
Lý do là mép lưới chỉ làm mất ô kề chứ không thêm ô kề. Do đó giá trị tối ưu của mô hình là một cận dưới. Gộp
những độ lệch chỉ khác nhau một phép xoay hay lật thì còn 29 trường hợp hai amp cách nhau từ 1 tới 9 ô. Khi
hai amp cách nhau từ 10 ô trở lên, vùng xét chi tiết của hai amp không chạm nhau, nên mô hình giống hệt nhau
với mọi khoảng cách như vậy, và giải một trường hợp đại diện là đủ. Cách tính này dùng được cho mọi cấu hình có
đúng 2 amp.

Ở cấp 6, hai amp cách nhau 1 tới 4 ô (hai vùng amp chồng nhau) thì không đạt được 1672. Độ lệch (3,3) cần ít
nhất 14 center, (4,2) cần 15. Mọi độ lệch khác, kể cả khi hai amp cách xa, đều cần 16. Nới vùng xét chi tiết
lên 5 ô thì không số nào đổi. Ở cấp 7, cách 1 tới 4 ô thì không đạt được 2182; (3,3) cần ít nhất 20, (4,2)
cần 21, mọi độ lệch khác cần từ 22 trở lên. Chạy lại bằng
`.\gradlew.bat experiment --args="offsets 6 1672 4 120"` (cấp 7 thì `offsets 7 2182 4 120`); dòng in ra cuối
cùng là cận dưới chung cho mọi vị trí của hai amp.

`.\gradlew.bat experiment --args="free 6 1672 16 14 600"` cho CP-SAT tìm bố cục ít center nhất, với amp đặt tự
do trong một khung 16 x 14 ô, in ra bố cục rồi kiểm tra lại bằng `evaluateLayout`. Lệnh này chạy lâu và tốn
nhiều RAM, nên chạy nó trong một cửa sổ terminal riêng. Nó dùng để đối chiếu với bố cục trang tìm ra: ở cấp 6
nó cũng ra 14 center với hai amp lệch nhau (3,3). Cận dưới nó báo ra thì không dùng để chứng minh được, vì
khung đã giới hạn chỗ đặt.

Cấp 8 (4 amp) và cấp 10 (5 amp) dùng cách khác: duyệt mọi cách đặt amp, loại nhanh phần lớn bằng một bộ lọc, rồi
giải từng cách còn lại bằng CP-SAT với amp cố định. Mô hình CP-SAT cần biết những refiner nào phải nằm trong vùng
amp khi đạt năng lượng tối ưu, và `coveredAtBound` (`ZonePack.kt`) suy ra điều đó từ lập luận của cận sức chứa vùng.
Khi mọi amp cùng hệ số thì năng lượng chỉ phụ thuộc tổng giá trị các refiner được phủ. Bố cục chạm cận cho ra một
cách chia đạt cận, nên trong mỗi nhóm số loại center, số refiner được phủ không ít hơn số nhỏ nhất trong các cách
chia đạt cận. Refiner được phủ cũng luôn là những refiner giá trị cao nhất của nhóm, vì đổi một refiner được phủ lấy
một refiner giá trị cao hơn thì năng lượng vượt cận. Bỏ những refiner không chắc được phủ ra khỏi bài toán thì số
center chỉ có thể giảm, nên cận dưới tính trên phần còn lại vẫn đúng. Ở cấp 10 (6690 là mức trần) mọi refiner đều
được phủ. Ở cấp 8 thì đúng 50 refiner được phủ, bằng tổng sức chứa các vùng, nên vùng nào cũng chứa đúng bằng sức
chứa, và 4 refiner nằm ngoài là 4 Wood Refiner. Khi amp khác hệ số mà năng lượng tối ưu là mức trần thì mọi refiner
phải nằm trong vùng của amp có hệ số lớn nhất, còn các amp kia có thể bỏ ra khỏi bài toán. Năng lượng tối ưu dưới
mức trần thì dùng các lập luận ở cuối mục. Cận cũng
yếu đi khi nhiều refiner nằm ngoài vùng, vì center của chúng không được đếm: ở cấp 6 chỉ 20 trong 36 refiner chắc
chắn nằm trong vùng, và cách này chỉ chặn dưới được 12 center, trong khi `offsets` chứng minh được 14.

Lập luận ở đây dựa vào việc đếm phần lãng phí của các center. Mỗi center có 4 cạnh. Cạnh nào của center mà ô bên
kia không phải refiner cần đúng loại center đó thì tính là lãng phí. Refiner nào kề nhiều hơn một center cùng loại
thì phần center thừa cũng tính là lãng phí. Khi mọi refiner hoạt động thì 4 x (số center) = (tổng số loại center
mà các refiner cần) + (tổng lãng phí). Ở cấp 10, tổng số loại center mà các refiner cần là 92. Vậy có 24 center thì
được lãng phí 4 cạnh, còn 23 center thì không được lãng phí cạnh nào.

Gọi g(c) là số ô kề ô c mà nằm ngoài vùng amp, hoặc chính là ô đặt amp. Center ở c lãng phí ít nhất g(c) cạnh, nên
chỉ những ô có g = 0 mới đặt được center không lãng phí. Từ đó bộ lọc (`AmpFilter.kt`) bỏ một cách đặt amp nếu
không đủ ô có g = 0, nếu không đủ ô cho cả refiner lẫn center, hoặc nếu các "ô xấu" buộc phải lãng phí nhiều hơn
mức cho phép. "Ô xấu" là ô trong vùng không kề ô nào có g = 0, ví dụ đầu nhọn của một vùng Energy Amp không chạm
vùng nào khác. Ở cấp 8, vùng nào đã đầy thì chỉ có vài cách chọn những ô không đặt refiner (2 cách với vùng bán
kính 2, 7 cách với vùng bán kính 3). Vì vậy tập ô đặt refiner gần như cố định, và bộ lọc thứ hai
(`FullZoneFilter.kt`) chặn dưới được phần lãng phí sát hơn nhiều.

`AmpConfigs.kt` liệt kê các cách đặt amp theo vị trí tương đối, mỗi cách đúng một lần. Nếu hai amp cách nhau hơn
r1 + r2 + 2 bước (r1, r2 là bán kính vùng của hai amp) thì không có ô nào kề được vùng của cả hai. Khi đó bài toán
tách thành hai bài riêng, và khoảng cách cụ thể không quan trọng, nên những nhóm amp như vậy cứ đặt cách xa nhau.
Bố cục thật trên lưới 31 x 19 nào cũng là một lời giải trên mặt phẳng, nên cận tính trên mặt phẳng là cận dưới.

Ở cấp 10 có 205.698.756 cách đặt 5 amp liền thành một nhóm, cộng thêm các cách tách thành nhiều nhóm. Qua bộ lọc
thì còn 10.376 cách. CP-SAT cho thấy 10.373 cách không đạt được 24 center, 3 cách còn lại đạt đúng 24 mà không
xuống được 23. Vậy trên lưới chữ nhật, cấp 10 cần đúng 24 center. Trên bản đồ thật thì 24 vẫn là cận dưới, nhưng
cả 3 cách đặt đó đều không nằm gọn được: đặt thế nào cũng có ô bị chặn trong vùng amp hoặc ở vành ngoài. Hai trong
ba cách đặt được lên bản đồ với vùng amp nằm trọn trên ô đặt được, chỉ vướng ô bị chặn ở vành ngoài, và simulated
annealing với amp đứng yên ở một vị trí của cách thứ ba ra bố cục 24 center. Vậy trên bản đồ thật cấp 10 cũng cần
đúng 24 center. Ở cấp 8 có 816.864 cách đặt 4 amp liền thành một nhóm. Với giới hạn
26 center thì chỉ 2 cách qua được bộ lọc, và cả hai đều không khả thi, nên cấp 8 cần đúng 27 center. Chạy lại bằng
`.\gradlew.bat experiment --args="sweep 10 24 60 2 8"` (cấp 8 thì `sweep 8 26 60 2 8`). Với cấu hình tự đặt thì thay
cấp căn cứ bằng đường dẫn tới một file JSON chứa một kết quả xuất từ trang; lệnh dừng nếu năng lượng trong file khác cận mà
`coveredAtBound` dùng. Danh sách cách đặt qua bộ
lọc và kết quả từng cách được ghi vào `.local/`, nên chạy lại sau khi bị dừng thì không phải giải lại từ đầu. Để
chắc chắn quy trình không "chứng minh" bừa, chạy với giới hạn bằng đáp án (`sweep 8 27 ...`) thì phải ra cách khả
thi.

Khi amp khác hệ số và năng lượng tối ưu B thấp hơn mức trần thì `coveredAtBound` dùng ba lập luận khác. Ví dụ là
cấu hình 6510: refiner tối đa ở căn cứ cấp 10, 3 Energy Amp cấp 2, 2 Efficient Energy Amp cấp 5.

Lập luận thứ nhất xác định refiner nào chắc chắn được phủ. Gọi B' là cận sức chứa vùng khi bớt một refiner loại k,
giá trị v. Giả sử một bố cục có một refiner loại k không nằm trong vùng amp nào. Bỏ refiner đó đi thì các refiner khác
vẫn hoạt động như cũ, nên năng lượng của bố cục không quá B' + v. Nếu refiner đó đang tắt thì năng lượng không quá B'.
Vì vậy khi B' + v < B, bố cục nào đạt năng lượng B thì mọi refiner loại k đều hoạt động và nằm trong vùng của một amp
nào đó. Ở cấu hình 6510, cả 60 refiner đều như vậy. Tập refiner chắc chắn được phủ gọi là cover.

Lập luận thứ hai là ràng buộc năng lượng. Khi amp đã cố định, mỗi ô c có một hệ số f(c), là hệ số lớn nhất trong số
các amp phủ ô đó. Phần năng lượng mà amp cộng thêm bằng tổng của v x (f(c) - 1), lấy trên mọi refiner trong vùng. Mô
hình CP-SAT của `fixedAmpsBound` buộc tổng này không được nhỏ hơn B trừ tổng giá trị gốc; gọi hiệu đó là mức cần đạt.
Mô hình nhân hệ số với 10000 rồi làm tròn lên, còn vế phải của ràng buộc thì làm tròn xuống rồi trừ 1, nên bố cục
thật luôn thoả ràng buộc. Thêm ràng buộc này vào thì ba cách đặt amp từng đạt 24 center ở cấp 10 cần tới 32, 34 và 38
center.

Lập luận thứ ba: vùng của các amp có hệ số lớn nhất phải đầy. Gọi f1 là hệ số lớn nhất, f2 là hệ số lớn thứ hai, C là
tổng sức chứa vùng của các amp có hệ số f1, và S là các refiner nằm trong các vùng đó. Refiner ngoài S nhận hệ số
không quá f2. Vì vậy nếu S chỉ có C - 1 refiner thì phần cộng thêm không quá
(f1 - 1) x (tổng C - 1 giá trị cao nhất) + (f2 - 1) x (tổng các giá trị còn lại). Khi con số này nhỏ hơn mức cần đạt thì S có đúng C refiner. Mà mỗi vùng chỉ
chứa tối đa bằng sức chứa của nó, nên vùng nào cũng đầy và không có hai vùng nào chung refiner. Tổng giá trị của S
cũng phải đạt một mức tối thiểu, từ đó suy ra trong S có ít nhất bao nhiêu refiner cần từ hai loại center trở lên, và
ít nhất bao nhiêu refiner cần cả ba loại. Ở cấu hình 6510, nếu chỉ có 39 refiner được nhân hệ số 1,5 thì phần cộng
thêm chỉ đạt 2038,75, trong khi cần 2050. Do đó hai vùng Efficient Energy Amp đều đầy, và trong đó có 24 refiner cần
từ hai loại center trở lên, 8 refiner cần cả ba loại. Khi đó `FullZoneFilter` chỉ duyệt các cách chọn ô không đặt
refiner cho những vùng phải đầy. Bộ lọc coi ô nào trong vùng Energy Amp cũng có thể đặt refiner, nên phần lãng phí nó
tính ra không vượt quá lãng phí thật. Lập luận này chỉ dùng khi mọi refiner đều nằm trong cover, vì sweep bỏ các
refiner ngoài cover ra khỏi bài toán.

Mô hình CP-SAT của `fixedAmpsBound` cũng dùng thẳng kết quả của lập luận thứ ba, để solver khỏi phải tự suy ra từ
ràng buộc năng lượng. Ô nằm chung hai vùng phải đầy thì không có refiner. Mỗi vùng phải đầy chọn đúng một mẫu ô không
đặt refiner, giống `FullZoneFilter`: ở bố cục thật, refiner nào cũng kề một center, mà center là ô không đặt refiner
trong vùng hoặc ô ngoài vùng, nên tập ô không đặt refiner trong một vùng đầy luôn là một mẫu. Trong các vùng phải đầy
có ít nhất bấy nhiêu refiner cần từ hai loại và cần ba loại center như lập luận thứ ba suy ra. Ở cấu hình 6510, con số
đó bằng toàn bộ 24 refiner nhiều loại, nên 20 refiner trong vùng Energy Amp chỉ có thể là refiner một loại.

Với ba lập luận này, sweep chứng minh cấu hình 6510 cần ít nhất 31 center: với giới hạn từ 25 tới 30 center thì không
có cách đặt amp nào khả thi (ở giới hạn 29 có 41.587 cách qua bộ lọc, ở giới hạn 30 có 292.981 cách, và CP-SAT báo
mọi cách đều không khả thi). Bước giảm center từng tìm ra một bố cục 31 center trên lưới chữ nhật, và bố cục đó dời được lên
bản đồ thật của căn cứ cấp 10, nên cấu hình 6510 cần đúng 31 center.

## Kết quả đã lưu

Mỗi cấu hình có một kết quả trong IndexedDB của trình duyệt. Trình duyệt nào giữ kết quả của riêng trình duyệt đó,
và xoá dữ liệu trình duyệt thì mất hết kết quả. Nút "Xuất ra file" ghi mọi kết quả ra một file JSON, nút "Nhập từ
file" đọc lại. Khi nhập, trang chỉ tin phần cấu hình và bố cục: năng lượng thì tính lại, cờ `proven` chỉ giữ nếu
năng lượng ghi trong file khớp với số tính lại, còn kết quả nào có bố cục không đúng bộ công trình hoặc nằm ngoài
bản đồ thì bỏ qua. Khoá của mỗi kết quả ghép từ số lượng và cấp của từng công trình, cuối cùng là tên bản đồ, ví dụ
`wood-12x5_stone-12x5_..._effAmp-2x5_base8`. Tên bản đồ lấy theo cấp căn cứ thấp nhất có bản đồ đó (`base2`,
`base4`, `base6`, `base8`), nên các cấp căn cứ dùng chung bản đồ thì dùng chung kết quả.

Kết quả được ghi mỗi khi tìm ra bố cục tốt hơn, khi tạm dừng, khi dừng và khi lượt chạy xong. Kết quả có
năng lượng thấp hơn không bao giờ ghi đè lên kết quả đã lưu. Lượt chạy nào cũng duyệt lại từ đầu, nên số node đã
duyệt và k/N là của lượt gần nhất. Trang còn lưu trạng thái chạy dở của bước thử cách đặt amp. Dữ liệu của trang
giới hạn ở 50 MB. Ghi vượt mức đó thì trang tự xoá trước những lượt chạy dở ghi từ lâu nhất, không bao giờ tự xoá
kết quả; xoá rồi mà vẫn thiếu chỗ thì trang mở bảng để bạn tự chọn mục cần xoá.

Mỗi kết quả chứa bố cục (`layout`), bản vẽ bằng chữ để dán vào tin nhắn (`layoutText`), năng lượng, mức
trần (`ceiling`), cận trên tốt nhất (`upperBound`) và nguồn của nó (`upperBoundSource`), `proven` và
`provenBy`, cùng các giả định của mô hình. `provenBy` là `ceiling` nếu chạm mức trần, `zone-capacity` nếu
chạm cận theo sức chứa vùng, `zone-split` nếu chạm cận chia kho theo vùng, `exhaustive` nếu đã duyệt hết. Kết quả còn ghi số center của bố cục (`centers`), cận dưới cho số center (`centersLowerBound`),
và `centersProven` là `true` khi mọi refiner hoạt động và số center bằng cận dưới. Cận dưới là cận đã chứng
minh riêng trong `PROVEN_CENTER_BOUNDS` nếu cấu hình có trong đó và năng lượng đạt mốc của nó, không thì là cận
đơn giản.

## Mô hình

Process center, refiner và amp chỉ đặt được trên ô `tile_road` của bản đồ căn cứ; ô `tile_floor`,
`tile_forbidden` và `tile_empty` thì không (đã đối chiếu trong game). Bản đồ lấy từ `mapData.map` trong
`levels/obt/sandbox/sandbox_2/level_sandbox2_0N.json`, file nào ứng với cấp căn cứ nào thì ghi ở
`basementUpdateDatas` của `sandbox_perm_table.json`. Map rộng 33 x 21, bỏ viền forbidden thì còn lưới 31 x 19.
Có 4 bản đồ khác nhau, dùng cho cấp 2-3, 4-5, 6-7 và 8-12, với lần lượt 139, 255, 370 và 478 ô đặt được. Ô đặt
được của cấp thấp thì cấp cao cũng đặt được. Vùng amp có thể phủ cả ô không đặt được, chỉ là ô đó không đặt
được refiner. Các cận trên năng lượng và cận dưới số center tính trên lưới chữ nhật vẫn đúng với bản đồ thật,
vì bố cục trên bản đồ thật nào cũng là bố cục trên lưới chữ nhật.

Một refiner chỉ hoạt động khi 4 ô kề cạnh nó có đủ các loại process center mà nó cần. Mỗi process center
kích hoạt được tất cả refiner nằm kề nó. Energy Amp tác dụng lên các ô cách nó không quá 2 bước đi ngang
dọc, Efficient Energy Amp là 3 bước. Cả hai loại amp đều nhân năng lượng của refiner trong vùng lên 1,2;
1,25; 1,3; 1,4 hoặc 1,5 lần, ứng với cấp 1 tới 5. Refiner nằm trong vùng của nhiều amp chỉ lấy hệ số lớn
nhất.

Có hai quy tắc data game không ghi: một center dùng chung cho mọi refiner kề nó, và hệ số amp không cộng
dồn. Cả hai đã được kiểm tra trong game. Nếu game chạy khác thì phải sửa `evaluateLayout`
trong `Model.kt` và các hàm tính hệ số trong `Anneal.kt`, `Search.kt`, `ZoneBound.kt`, `ZonePack.kt` (thư
mục `src/experiments/kotlin/ra3/`), cùng bản TS của chúng trong `web/src/`.

## Nguồn số liệu

Số liệu và bản đồ lấy từ repo
[ArknightsAssets/ArknightsGamedata](https://github.com/ArknightsAssets/ArknightsGamedata). Số liệu lấy
theo bản CN (thư mục `cn/`, phần `sandbox_2`), vì bản Global chưa có bảng cấu hình của RA3. Còn tên công
trình thì lấy theo bản Global (thư mục `en/`). Giá, số lượng đặt được tối đa và điều kiện nâng cấp nằm ở
`sandbox_perm_table.json`. Năng lượng và hệ số amp nằm ở `skill_table.json`, còn phạm vi nằm ở
`range_table.json`. Toàn bộ số liệu vừa kể được gom vào `data/buildings.json`. Bản đồ căn cứ nằm trong
`data/boards.json`, lấy từ `levels/obt/sandbox/sandbox_2/level_sandbox2_0N.json` của bản CN.

Cảm ơn [ashleney](https://github.com/ashleney) đã duy trì repo ArknightsAssets/ArknightsGamedata.

Tên "Arknights" và mọi nội dung trong game thuộc về Hypergryph / Yostar. Đây là một tool do fan làm,
không liên quan tới hai công ty này.

## License

Mã nguồn (`web/`, `src/`), fixture trong `fixtures/`, bố cục trong `layouts/`, và config với tài liệu ở
thư mục gốc đều phát hành theo [the Unlicense](LICENSE). License này không áp dụng cho `data/`, vì đó là số
liệu và bản đồ lấy từ data game. Nó cũng không áp dụng cho Gradle wrapper (`gradlew`, `gradlew.bat`,
`gradle/wrapper/`), vì phần này theo Apache License 2.0 của Gradle.
