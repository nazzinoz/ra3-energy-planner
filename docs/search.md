# Cách tìm

Mỗi lượt có ba giai đoạn. Giai đoạn đầu tính cận theo sức chứa vùng (xem [Cận trên năng lượng](bounds.md)), rồi tìm
một mốc ban đầu, tức là năng lượng của bố cục tốt nhất tìm được tới lúc đó, theo hai cách: dựng bố cục theo vùng
amp, và chạy simulated annealing 8 lần. Mốc càng cao thì các giai đoạn sau bỏ được càng nhiều nhánh. Nếu
cấu hình đã có kết quả lưu từ trước, kết quả đó cũng được dùng làm mốc. Mốc nào chạm cận thì lượt chạy kết
thúc ngay, kết quả được đánh dấu là tối ưu.

Giai đoạn hai tính cận chia kho theo vùng. Giai đoạn này chỉ chạy khi mọi amp cùng loại, cùng cấp, và
chạy tối đa 2 phút. Nếu mốc chạm cận này thì lượt chạy kết thúc luôn, kết quả được đánh dấu là tối ưu.

Giai đoạn cuối duyệt theo phương pháp sinh. Sau đó mỗi bố cục tốt nhất mới được giảm số center, và nếu năng lượng đã
chứng minh tối ưu mà số center còn trên cận dưới thì lượt chạy thử thêm nhiều cách đặt amp. Các mục dưới mô tả từng
bước.

## Dựng bố cục theo vùng amp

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

Trong code, bước này là `packZones` trong `ZonePack.kt`. Cách chia kho trước là `splitPack`: chọn trước mỗi vùng nhận
bao nhiêu refiner của mỗi mask nhu cầu center, rồi với từng vùng duyệt các tập ô center đã gộp theo đối
xứng, chọn loại center bằng quay lui có cắt nhánh theo điều kiện Hall, cuối cùng mới ghép refiner vào ô.
Cách này không chọn loại refiner cho từng ô nên không sa vào hoán vị loại refiner. Nó chỉ tìm cách xếp chạm
cận; không ra trong giới hạn số nút thì quay về `GroupSearch`.

Trong `GroupSearch`, quay lui chỉ quyết ô nào là refiner loại gì. Loại của center thì thu hẹp dần theo những
gì refiner kề cần, và tới lá mới chọn hẳn. Nếu chọn loại center ngay lúc quay lui, mỗi ô ở vành có 3 nhánh,
và cấp 8 không xếp chạm cận được trong 2 triệu nút. Các vùng nhỏ cũng phải xếp trước: xếp vùng 24 ô trước
thì quay lui sa vào hoán vị loại refiner trong vùng đó mà không ra.

Bố cục chạm cận thường do bước này dựng ra, và tới giờ cấu hình mặc định nào cũng chỉ cần cách đặt các vùng amp rời
nhau như vậy. Anneal không tìm ra bố cục như vậy: ở cấp 8 nó chỉ ra 4192,8.

## Duyệt theo phương pháp sinh

Giai đoạn cuối duyệt theo phương pháp sinh, tức là sinh lần lượt từng bố cục. Bộ duyệt đi qua từng
ô đặt được, hết hàng này sang hàng kia, trong mỗi hàng thì đi từ cột đầu tới cột cuối. Ở mỗi ô, nó thử đặt từng loại
refiner hay amp còn lại, hoặc để ô đó trống; ô trống là chỗ đặt được process center. Tới cuối mỗi nhánh
mới chọn loại cho từng center. Bản đồ không giữ nguyên khi dời, xoay hay lật, nên bộ duyệt không bỏ qua bố cục nào
theo đối xứng. Nó bỏ qua hai loại nhánh:

- Nhánh chắc chắn không vượt được mốc: lấy mức trần trừ đi phần năng lượng chắc chắn đã mất mà vẫn không cao hơn mốc. Phần chắc chắn mất là phần của những refiner mà bộ duyệt đã chốt hết các ô xung quanh, nhưng không có amp mạnh nhất nào phủ tới.
- Nhánh có refiner không còn đủ ô kề trống cho các loại center nó cần.

Trang hiển thị bố cục thứ k trên tổng số N, kèm phần trăm cây đã duyệt xong. N là số cách đặt toàn bộ
refiner và amp vào các ô đặt được, chưa bỏ nhánh nào. Mỗi nhánh bị bỏ qua được tính là đã xong, nên k
nhảy cả đoạn. Với cấu hình lớn, N cỡ 10^80 trở lên, lớn tới mức không bao giờ duyệt hết được. Trên trang, bộ
duyệt chạy tuần tự trong một worker.

## Giảm số center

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
bằng số ít nhất, xem [Số center ít nhất](min-centers.md)), từ 53 xuống 30 ở cấp 8 (số ít nhất là 27), từ 63 xuống 26
ở cấp 10 (số ít nhất là 24). Bộ duyệt có thể
trả về bố cục mới liên tục, nên bố cục từ bộ duyệt chỉ qua bước chọn lại center ở đoạn trên.

## Thử cách đặt amp

Bước dời amp chỉ dời amp từng ô một, nên hay mắc ở một cách đặt amp không đạt số center ít nhất, như 26 center ở
cấp 10. Vì vậy, khi năng lượng đã chứng minh tối ưu mà số center vẫn còn trên cận dưới (xem
[Số center ít nhất](min-centers.md)), lượt chạy
thử thêm nhiều cách đặt amp (`CenterSweep.kt`) trước khi kết thúc lượt chạy. Những refiner đang nằm trong vùng
amp được coi là phải nằm trong vùng. Bước này xét lần lượt từng mức N, bắt đầu từ cận dưới. Ở mỗi mức, nó liệt kê
mọi cách đặt amp mà các vùng chạm nhau, giữ những cách qua được bộ lọc `AmpFilter` với giới hạn N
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

Vì sao phải sàng từng cách đặt bằng anneal ngắn thay vì chỉ thử vài chục cách đầu thì xem
[Những hướng đã thử](failed-approaches.md).
