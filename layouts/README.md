# Bố cục mẫu

Đây là các bố cục tạo ra nhiều năng lượng nhất ở cấu hình mặc định của từng cấp căn cứ. Ở cấu hình mặc định, người
chơi đã qua đúng màn RA cần để lên cấp căn cứ đó, và mọi công trình đã mở bán đều được đặt đủ số lượng tối đa, nâng lên
cấp tối đa. Các cấp căn cứ có cùng cấu hình và cùng bản đồ dùng chung một file.

Mỗi file chứa một danh sách bố cục (`layouts`). Các bố cục trong danh sách tạo ra cùng một lượng năng lượng và cần cùng
số process center. Trang web dùng bố cục đầu tiên làm bố cục mồi, tức là điểm xuất phát cho lượt tìm. Bản vẽ ở phần
dưới cũng là bố cục này, và nằm ở trường `boardText` của file. Chạy lệnh `placesweep` với cờ `all` thì tìm thêm được 59
bố cục ở cấp 6 và 57 bố cục ở cấp 7. Các bố cục này đặt amp giống bố cục đầu tiên, nhưng cả bố cục nằm ở chỗ khác trên
bản đồ, và refiner xếp theo cách khác. Ở cấp 8 và cấp 10, lệnh `placebuild` dùng CP-SAT để dựng các bố cục còn lại.
Lệnh `sweep` loại những cách đặt amp chắc chắn cần nhiều process center hơn mức ít nhất, rồi `placebuild` thử từng cách
còn lại ở mọi chỗ trên bản đồ. Ở cấp 10, `placebuild` chỉ tìm được 24 bố cục ngoài bố cục đầu tiên, và file giữ cả 24.
Ở cấp 8, `placebuild` tìm được 1317 bố cục, và file giữ 59 trong số đó: kết quả của mọi cách đặt amp được gộp vào một
danh sách, rồi cứ cách đều một khoảng thì lấy ra một bố cục. Vì vậy cách đặt amp nào ra được nhiều bố cục thì có nhiều
bố cục được giữ lại hơn.

Bố cục nào cũng đã được chứng minh là cho năng lượng tối ưu. Ở những dòng có chữ "ít nhất" trong bảng, số process
center cũng đã được chứng minh là không thể ít hơn.

| Cấp căn cứ | Năng lượng | Process center | Số bố cục | File |
| --- | --- | --- | --- | --- |
| 2, 3 | 60 | 1, ít nhất | 1 | [level-02-03.json](level-02-03.json) |
| 4 | 252 | 3, ít nhất | 1 | [level-04.json](level-04.json) |
| 5 | 396 | 4, ít nhất | 1 | [level-05.json](level-05.json) |
| 6 | 1672 | 14, ít nhất | 60 | [level-06.json](level-06.json) |
| 7 | 2182 | 20, ít nhất | 58 | [level-07.json](level-07.json) |
| 8, 9 | 4212 | 27, ít nhất | 60 | [level-08-09.json](level-08-09.json) |
| 10, 11, 12 | 6690 | 24, ít nhất | 25 | [level-10-12.json](level-10-12.json) |

Trong bản vẽ, mỗi ô có một ký hiệu. Công trình: `W` là Wood Refiner, `S` là Stone Refiner, `I` là Iron Ore Refiner, `WS` là Wood-Stone Refiner, `SI` là Stone-Iron Refiner, `E` là Efficient Refiner, `A` là Energy Amp, `A+` là Efficient Energy Amp. Process center: `w` là gỗ, `s` là đá, `i` là quặng sắt. Ô trống nào còn đặt
được công trình thì ghi bằng `.`, ô nào không đặt được thì ghi bằng `#`. Trong file JSON, toạ độ (x, y) tính từ góc trên bên trái của bản đồ, x là cột.

## Cấp căn cứ 2, 3

4 Wood Refiner cấp 1. Năng lượng 60, 1 process center.

```text
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  W  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  W  w  W  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  W  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #
```

## Cấp căn cứ 4

8 Wood Refiner cấp 2, 4 Stone Refiner cấp 2. Năng lượng 252, 3 process center.

```text
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  W  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  W  w  W  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  W  .  .  S  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  S  s  S  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  W  .  .  S  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  W  w  W  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  W  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
```

## Cấp căn cứ 5

8 Wood Refiner cấp 2, 4 Stone Refiner cấp 2, 4 Iron Ore Refiner cấp 2. Năng lượng 396, 4 process center.

```text
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  W  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  I  .  .  .  W  w  W  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  I  i  I  .  .  .  W  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  I  .  S  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  S  s  S  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  S  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  .  .  W  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  .  W  w  W  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  W  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
```

## Cấp căn cứ 6

12 Wood Refiner cấp 3, 8 Stone Refiner cấp 3, 8 Iron Ore Refiner cấp 3, 4 Wood-Stone Refiner cấp 3, 4 Stone-Iron Refiner cấp 3, 2 Energy Amp cấp 3. Năng lượng 1672, 14 process center.

```text
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  W  .  .  W  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  W  w  W  W  w  W
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  S  WS s  S  W  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  .  .  W  S  s  S  SI i  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  .  .  W  w  WS S  A  I  I  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  WS s  SI I  i  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  .  .  W  .  s  S  SI i  I  .  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #  #  W  w  WS S  A  I  I  .  .  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  #  #  #  .  W  s  SI I  i  .  .  .  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  #  #  #  .  .  S  i  I  .  .  .  .  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
```

## Cấp căn cứ 7

12 Wood Refiner cấp 3, 8 Stone Refiner cấp 3, 8 Iron Ore Refiner cấp 3, 4 Wood-Stone Refiner cấp 3, 4 Stone-Iron Refiner cấp 3, 4 Efficient Refiner cấp 3, 2 Energy Amp cấp 3. Năng lượng 2182, 20 process center.

```text
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  .  W  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  .  W  w  S  .  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  W  .  WS s  S  .  .  .  .  #  #  #
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  W  w  i  I  SI i  W  .  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  .  WS I  A  I  E  w  W  .  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  .  S  s  SI I  i  s  E  i  S  .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  S  i  E  s  i  I  SI s  S  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  #  #  #  .  W  w  E  I  A  I  WS .  .  .  .
#  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  #  .  .  W  i  SI I  i  w  W  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  .  .  .  .  S  s  WS .  W  .  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #  #  .  .  .  .  S  w  W  .  .  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  #  #  #  .  .  .  .  .  W  .  .  .  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
```

## Cấp căn cứ 8, 9

12 Wood Refiner cấp 4, 12 Stone Refiner cấp 4, 12 Iron Ore Refiner cấp 4, 6 Wood-Stone Refiner cấp 4, 6 Stone-Iron Refiner cấp 4, 6 Efficient Refiner cấp 4, 3 Energy Amp cấp 4, 1 Efficient Energy Amp cấp 4. Năng lượng 4212, 27 process center.

```text
#  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
.  .  .  .  .  .  .  .  I  i  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
.  .  .  .  .  .  .  i  I  SI s  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
.  .  .  .  I  i  SI I  A  I  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
.  W  i  I  S  SI s  WS I  i  .  .  #  #  #  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
W  w  E  S  s  S  E  w  W  .  .  .  #  #  #  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
.  E  s  S  A+ I  i  E  .  .  .  .  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
.  i  E  I  i  I  E  s  S  W  .  .  .  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .
.  W  w  W  I  WS w  WS W  w  .  .  #  #  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
.  .  .  .  S  s  WS S  A  W  SI i  #  #  #  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
.  .  .  .  .  .  .  s  S  WS s  SI #  #  #  .  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .
.  .  .  .  .  .  .  .  W  w  WS S  s  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  .  .  .  .  W  W  A  S  I  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  .  .  .  .  .  w  W  SI i  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  .  .  .  .  .  .  S  s  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
```

## Cấp căn cứ 10, 11, 12

12 Wood Refiner cấp 5, 12 Stone Refiner cấp 5, 12 Iron Ore Refiner cấp 5, 8 Wood-Stone Refiner cấp 5, 8 Stone-Iron Refiner cấp 5, 8 Efficient Refiner cấp 5, 3 Energy Amp cấp 5, 2 Efficient Energy Amp cấp 5. Năng lượng 6690, 24 process center.

```text
#  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #
#  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  I  .  .  .  .  #  #  #
#  #  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  I  i  I  .  .  .  #  #  #
.  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  I  I  i  I  S  A  .  I  .  S  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  I  i  A  I  S  s  S  SI i  E  s  SI .  .
.  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  I  .  S  .  S  WS s  E  w  E  i  SI .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  #  #  #  S  s  SI W  w  WS W  W  A+ E  s  S
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  #  #  #  .  SI i  A  W  WS w  W  W  w  WS .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #  #  .  .  I  .  SI s  WS W  .  W  .  .
.  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  .  .  .  .  I  i  E  W  w  W  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #  #  .  .  .  .  E  w  W  W  S  .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  #  #  #  .  .  .  S  s  E  A+ WS s  S  .  .
.  .  .  .  .  .  .  .  .  .  .  .  #  #  #  .  #  #  #  .  .  .  .  SI i  E  w  WS .  .  .
.  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  SI s  WS .  .  .  .
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  S  .  .  .  .  .
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
#  #  #  #  #  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  #  #  #  #  #  #
```
