# Cách tìm

Mỗi lượt chạy có ba giai đoạn. Giai đoạn đầu tính cận theo sức chứa vùng (xem [Cận trên năng lượng](bounds.md)), rồi tìm
một mốc ban đầu theo hai cách: dựng bố cục theo vùng amp, và chạy simulated annealing 8 lần. Mốc là năng lượng của
bố cục tốt nhất tìm được tới lúc đó. Mốc càng cao thì các giai đoạn sau bỏ được càng nhiều nhánh. Nếu
cấu hình đã có kết quả lưu từ trước, kết quả đó cũng được dùng làm mốc. Mốc nào chạm cận thì lượt chạy kết
thúc ngay, kết quả được đánh dấu là tối ưu.

Giai đoạn hai tính cận chia kho theo vùng (cận `zone-split`, cách tính ghi ở [Cận trên năng lượng](bounds.md)). Giai đoạn này chỉ chạy khi mọi amp cùng loại và cùng cấp, và mỗi lần chạy
tối đa 2 phút. Nếu mốc chạm cận này thì lượt chạy kết thúc luôn, kết quả được đánh dấu là tối ưu.

Giai đoạn cuối duyệt theo phương pháp sinh. Mỗi khi có bố cục tốt nhất mới, lượt chạy giảm số center của bố cục đó.
Nếu năng lượng đã được chứng minh là tối ưu mà số center vẫn còn trên cận dưới, lượt chạy sẽ thử thêm nhiều cách đặt
amp. Các mục dưới mô tả từng bước.

## Dựng bố cục theo vùng amp

Bước dựng bố cục xếp các vùng amp sát nhau nhưng không chồng lên nhau, quanh mỗi vùng chừa một vòng ô ngay bên ngoài
để làm center. Nó đặt vùng lớn trước. Mỗi vùng, tính cả vòng ô quanh nó, được đặt vào chỗ đầu tiên (theo hàng rồi
cột) mà ô nào cũng đặt được công trình. Nó chia amp thành các nhóm có cùng hệ số và xếp nhóm có hệ số cao trước, để
đưa refiner có năng lượng gốc cao vào vùng của amp có hệ số cao. Trong mỗi nhóm, nó thử lấp đầy các vùng bằng những
refiner có năng lượng gốc cao nhất còn lại, theo hai cách. Cách thứ nhất định sẵn mỗi vùng nhận bao nhiêu refiner,
tính riêng theo từng tập loại center mà refiner cần. Với mỗi vùng, nó thử các cách chọn ô làm center (bỏ
qua những cách chỉ khác nhau qua phép xoay hay lật), chọn loại cho từng center, rồi mới ghép refiner vào những ô còn
lại. Không lấp đầy được thì nó chuyển sang cách thứ hai: quay lui theo từng ô, lấp các vùng nhỏ trước, vì vùng lớn còn
nhiều chỗ hơn để nhận số refiner còn lại. Refiner nào không đặt được vào vùng nào thì được đặt ra ngoài, kèm những
center nó cần. Cả hai cách đều có giới hạn số nút, nên bước này có thể không tìm ra cách xếp chạm cận, dù thật ra có
cách xếp như vậy.

Trong code, bước này là `packZones` trong `ZonePack.kt`. Cách thứ nhất là `splitPack`. Nó định sẵn mỗi vùng nhận bao
nhiêu refiner của mỗi mask nhu cầu center (tập loại center mà refiner cần). Sau đó, với từng vùng, nó duyệt các tập ô
center đã gộp theo đối xứng, chọn loại center bằng quay lui có cắt nhánh theo điều kiện Hall, rồi mới ghép refiner
vào ô. Cách này không chọn loại refiner cho từng ô nên không sa vào việc thử các hoán vị loại refiner. Nó chỉ tìm cách
xếp chạm cận; không tìm ra trong giới hạn số nút thì chuyển sang cách thứ hai, `GroupSearch`.

Trong `GroupSearch`, quay lui chỉ quyết định ô nào là refiner loại gì. Loại của center thì thu hẹp dần theo loại
center mà các refiner kề cần, tới nút lá mới chọn hẳn. Nếu chọn loại center ngay lúc quay lui thì mỗi ô ở vòng ô bên
ngoài có 3 nhánh, và ở cấp 8 không xếp được bố cục chạm cận trong 2 triệu nút. Cũng phải lấp các vùng nhỏ trước: nếu
lấp vùng 24 ô trước, quay lui sa vào việc thử các hoán vị loại refiner trong vùng đó và không tìm ra cách xếp.

Bố cục chạm cận thường do bước này dựng ra. Tới giờ, với mọi cấu hình mặc định, xếp các vùng amp không chồng lên nhau
như vậy là đủ để chạm cận. Anneal không tìm ra bố cục như vậy: ở cấp 8 nó chỉ đạt 4192,8.

## Duyệt theo phương pháp sinh

Giai đoạn cuối duyệt theo phương pháp sinh, tức là sinh lần lượt từng bố cục. Bộ duyệt đi qua từng
ô đặt được, hết hàng này sang hàng kia, trong mỗi hàng thì đi từ cột đầu tới cột cuối. Ở mỗi ô, nó thử đặt từng loại
refiner hay amp còn lại, hoặc để ô đó trống; ô trống là chỗ đặt được center. Tới cuối mỗi nhánh
mới chọn loại cho từng center. Bản đồ không đối xứng: dời, xoay hay lật là ra một bản đồ khác, nên bộ duyệt không bỏ
qua bố cục nào với lý do trùng đối xứng. Nó bỏ qua ba loại nhánh:

- Nhánh chắc chắn không vượt được mốc: lấy mức trần trừ đi phần năng lượng chắc chắn đã mất; nếu ra không cao hơn mốc thì bỏ nhánh đó. Phần chắc chắn mất là năng lượng của những refiner mà bộ duyệt đã quyết định xong mọi ô xung quanh, nhưng không có amp nào thuộc loại mạnh nhất phủ tới.
- Nhánh có refiner không còn đủ ô kề trống cho các loại center nó cần.
- Những nhánh chưa duyệt tới khi mốc chạm cận trên đang dùng trong lượt chạy. Lúc đó không thể tìm ra bố cục nào tốt hơn nữa.

Trang hiển thị bố cục thứ k trên tổng số N, kèm phần trăm cây đã duyệt xong. N là số cách đặt toàn bộ
refiner và amp vào các ô đặt được, chưa bỏ nhánh nào. Mỗi nhánh bị bỏ qua được tính là đã xong, nên k
nhảy cả đoạn. Với cấu hình lớn, N cỡ 10^80 trở lên, lớn tới mức không bao giờ duyệt hết được. Trên trang, bộ
duyệt chạy tuần tự trong một worker.

## Giảm số center

Mỗi khi tìm ra bố cục tốt nhất mới, trước khi hiện lên trang và lưu lại, lượt chạy giảm số center của nó. Bố cục nào có
năng lượng đã chạm cận trên và số center đã chạm cận dưới thì lượt chạy giữ nguyên, vì không còn gì để giảm. Bước cơ bản
giữ nguyên chỗ của refiner và amp, rồi chọn lại center sao cho dùng ít center nhất mà refiner nào cũng vẫn đủ loại
center nó cần. Năng lượng vì thế không đổi. Bước này chia refiner thành từng cụm sao cho hai cụm khác nhau không chung ô
trống kề nào, rồi giải mỗi cụm bằng nhánh cận với giới hạn số nút. Chạm giới hạn thì nó giữ cách tốt nhất đã tìm được, và
cách đó không bao giờ nhiều center hơn bố cục gốc. Số center tìm được ở bước này chỉ là ít nhất khi giữ nguyên chỗ đặt refiner hiện có.

Bố cục từ kết quả đã lưu, từ bước dựng theo vùng amp và từ simulated annealing còn qua thêm một bước dời
cả refiner lẫn amp (`CenterReduce.kt`). Bước này chạy simulated annealing trên tập center và vị trí amp, bắt
đầu từ chính bố cục đó. Mỗi lần biến đổi thì thêm, bỏ hay dời một center, đổi loại một center, hoặc dời một
amp cùng các center quanh nó sang ô kề bên. Trạng thái của simulated annealing không gồm refiner: sau mỗi lần biến
đổi, refiner được xếp lại tối ưu vào các ô trống kề center. Refiner đặt được vào ô nào kề đủ các loại center
nó cần, và đặt ở đó thì nó cho năng lượng gốc nhân với hệ số amp của ô. Các ô chỉ khác nhau ở tập loại center
kề và hệ số amp, nên việc xếp refiner quy về một bài toán vận tải nhỏ, giải chính xác bằng luồng chi phí nhỏ
nhất. Năng lượng được phép tụt tạm thời, nhưng chỉ bố cục có năng lượng không thấp hơn bố cục ban đầu mới được
nhận làm kết quả.

Bước này chạy 3 vòng nối tiếp, mỗi vòng 16 lượt anneal song song bắt đầu từ bố cục tốt nhất của vòng trước. Mỗi lượt
dừng sau một số lần lặp cố định, nên kết quả không phụ thuộc tốc độ máy; giới hạn 15 giây mỗi lượt chỉ để
phòng khi máy quá chậm. Với cấu hình mặc định, bố cục dựng theo vùng amp đi từ 28 xuống 14 center ở cấp 6 (đúng
bằng số ít nhất, xem [Số center ít nhất](min-centers.md)), từ 53 xuống 30 ở cấp 8 (số ít nhất là 27), từ 63 xuống 26
ở cấp 10 (số ít nhất là 24). Bộ duyệt có thể
trả về bố cục mới liên tục, nên bố cục từ bộ duyệt chỉ qua bước chọn lại center ở đoạn trên.

## Thử cách đặt amp

Bước dời cả refiner lẫn amp chỉ dời amp từng ô một, nên hay bị kẹt ở một cách đặt amp không đạt số center ít nhất,
như 26 center ở cấp 10. Vì vậy, khi năng lượng đã được chứng minh là tối ưu mà số center vẫn còn trên cận dưới (xem
[Số center ít nhất](min-centers.md)), lượt chạy sẽ thử thêm nhiều cách đặt amp (`CenterSweep.kt`) trước khi kết thúc.
Ở mỗi cách đặt amp mới, bước này bắt những refiner đang nằm trong vùng amp vẫn phải nằm trong một vùng amp nào đó. Nó
xét lần lượt từng mức số center
N, bắt đầu từ cận dưới. Ở mỗi mức, nó liệt kê mọi cách đặt amp mà các vùng chạm nhau, giữ những cách qua được bộ lọc
`AmpFilter` với giới hạn N center, rồi xếp chúng theo số ô có g = 0, nhiều trước ít sau. g của một ô là số ô kề nó mà nằm
ngoài vùng amp hoặc là amp (xem `AmpFilter.kt`). Mỗi cách đặt được thử bằng hai lượt simulated annealing ngắn. Trong
hai lượt đó amp đứng yên, còn center lúc đầu được đặt dày đặc quanh các amp. Lượt ngắn nào cho bố cục không quá số center tốt
nhất hiện có thì cách đặt đó được chạy tiếp simulated annealing đầy đủ, 16 lượt x 3 vòng. Bước này dừng khi bố cục
tốt nhất xuống tới N center, vì các mức dưới N đã thử hết; hết thời gian tối đa đã đặt trên trang (mặc định 5 phút,
không tính lúc tạm dừng) thì cũng dừng. Trạng thái của bước này được lưu lại. Lần sau bấm "Chạy tiếp" với cùng cấu
hình thì nó làm tiếp từ chỗ đã dừng, kể cả khi lần trước dừng giữa lúc liệt kê, lúc thử bằng anneal ngắn hay lúc chạy
anneal đầy đủ. Lượt anneal nào đã xong thì không phải chạy lại. Bộ lọc chỉ loại bớt cách đặt cần thử. Những cách còn
lại được thử bằng anneal, mà anneal không tìm ra bố cục thì cũng không chứng tỏ được là không có, nên bước này không
chứng minh được số center ít nhất. Cách đặt mà các vùng tách thành nhiều nhóm xa nhau thì không được
thử. Mỗi cách đặt chỉ là toạ độ tương đối, nên được dời, xoay hoặc lật rồi đặt lên bản đồ, ở chỗ mà vùng amp và vòng
ô bên ngoài có nhiều ô đặt được nhất. Với cấu hình mặc định ở cấp 10, khi không có kết quả đã lưu hay bố cục mồi (bố
cục dùng làm điểm xuất phát), chạy bước này 20 phút chỉ đưa bố cục từ 26 xuống 25 center.

Vì sao phải sàng từng cách đặt bằng anneal ngắn thay vì chỉ thử vài chục cách đầu thì xem
[Những hướng đã thử](failed-approaches.md).
