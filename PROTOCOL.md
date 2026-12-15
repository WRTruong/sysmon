# PROTOCOL.md — Đặc tả giao thức SysMon

Tài liệu này là **chuẩn duy nhất** cho định dạng bản tin và luật trao đổi giữa Agent
Server và Monitoring Client. Mọi thay đổi giao thức phải sửa file này trước, sau đó mở
PR và được cả nhóm thống nhất.

- Phiên bản: **v1 (giai đoạn khung dự án)**
- Bên gửi chỉ số: **Agent Server** (máy bị giám sát)
- Bên nhận: **Monitoring Client** (máy quản trị, chủ động kết nối)

---

## 1. Mô hình trao đổi

```
Monitoring Client                         Agent Server
      |  TCP connect  -------------->  (cổng 9001 mặc định)
      |  "HELLO <token>\n"  --------->
      |  <------------  {"agentId":...,"cpu":...,"ram":...,"conn":...,"ts":...}\n   (2 giây/lần)
      |  <------------  ... lặp lại cho tới khi một bên đóng socket
      |
      |  UDP heartbeat (agent -> IP của monitor, cổng 9009)
```

- **TCP** mang luồng chỉ số: phải đầy đủ, đúng thứ tự, không mất bản tin.
- **UDP** mang heartbeat: gói nhỏ, gửi lặp, chấp nhận mất gói.
- Monitor **chủ động** kết nối tới nhiều agent; agent không bao giờ tự kết nối ra ngoài.

---

## 2. Khuôn bản tin chỉ số

Mỗi bản tin là **một dòng JSON**, kết thúc bằng `\n` (line-delimited JSON). Không có
dòng tiêu đề, không có dấu phân cách nào khác. Một dòng mẫu:

```json
{"agentId":"may-A","cpu":37.5,"ram":62.1,"conn":8,"ts":1732345678901}
```

| Trường | Kiểu | Đơn vị | Miền giá trị | Ý nghĩa |
|---|---|---|---|---|
| `agentId` | chuỗi | — | 1..50 ký tự, không rỗng | Tên agent, lấy từ tham số `--name` khi chạy agent |
| `cpu` | số thực | % | 0 – 100, **một chữ số thập phân** | Mức tải CPU của toàn hệ thống tại thời điểm đo |
| `ram` | số thực | % | 0 – 100, một chữ số thập phân | Phần trăm RAM hệ thống đã dùng = (tổng − trống) / tổng × 100 |
| `conn` | số nguyên | kết nối | ≥ 0 | Số kết nối TCP đang mở phía agent tại thời điểm đo (xem mục 7 về giới hạn) |
| `ts` | số nguyên | epoch milliseconds | > 0 | Thời điểm **đo** chỉ số, không phải thời điểm nhận |

Quy ước định dạng:

- Dấu thập phân luôn là `.` (dùng `Locale.ROOT`), không dùng dấu phẩy.
- `cpu`/`ram` ghi đúng một chữ số thập phân (`37.5`, `62.0`); khi đọc, monitor chấp nhận
  mọi số thực hợp lệ trong miền giá trị.
- Không có trường thừa, không có trường tùy chọn. Bản tin thiếu trường hoặc sai kiểu bị
  coi là không hợp lệ và bị bỏ (chỉ ghi log), không làm đứt kết nối.
- Thứ tự trường khi ghi: `agentId`, `cpu`, `ram`, `conn`, `ts`. Khi đọc, thứ tự không
  quan trọng.

---

## 3. Bắt tay tầng ứng dụng (HELLO + token)

Ngay sau khi mở socket TCP, **monitor** gửi đúng một dòng:

```
HELLO <token>\n
```

- Nếu token của agent để trống khi chạy (`--token` không truyền) thì agent **không kiểm
  tra token**: chấp nhận `HELLO`, `HELLO abc123`, hoặc bất kỳ token nào.
- Nếu agent có token, monitor phải gửi đúng token đó. Sai hoặc thiếu token: agent ghi
  log `TỪ CHỐI <địa chỉ>: bắt tay sai hoặc thiếu token` và **đóng socket ngay**.
- Agent đặt hạn chót **tổng** 5000 ms (`Protocol.HANDSHAKE_TIMEOUT_MS`) cho cả bước bắt tay,
  tính từ lúc nhận kết nối: monitor không gửi xong dòng HELLO trong khoảng đó — kể cả mở
  socket mà không gửi gì, hoặc gửi nhỏ giọt từng ký tự — sẽ bị đóng kết nối.
- Dòng `HELLO` tối đa **256 ký tự** (chưa tính ký tự xuống dòng). Dòng dài hơn — kể cả
  dòng vài MB không có `\n` — bị agent đóng kết nối ngay, agent không đọc hết cả dòng.
- Monitor lấy token từ **cột 4 của `agents.txt`**, không hard-code trong code.

### Giới hạn của cơ chế bảo mật này (phải nêu trong báo cáo)

Đây là **bảo mật tối thiểu**, không phải TLS:

- Token là **chia sẻ trước** (shared secret) và nằm dạng rõ trong `agents.txt` và trong
  tham số dòng lệnh — ai đọc được file hoặc xem tiến trình là biết token.
- **Không mã hoá đường truyền**: toàn bộ JSON và token đi dạng plaintext, bắt gói bằng
  Wireshark là đọc được.
- **Không xác thực phía agent**: agent chỉ kiểm tra monitor biết token, không có định
  danh riêng cho từng monitor, không chống phát lại (replay).
- Mục đích duy nhất: chặn client lạ vô tình kết nối và minh hoạ bắt tay tầng ứng dụng.

---

## 4. Kênh TCP — chỉ số

- Một kết nối TCP = một monitor = một thread bên agent.
- Agent **chỉ gửi**, không đọc dữ liệu nghiệp vụ sau bước bắt tay (chỉ đọc để phát hiện
  monitor đóng kết nối).
- Chu kỳ gửi: **2000 ms** (`Protocol.SEND_INTERVAL_MS`), đo mới mỗi chu kỳ.
- Mỗi bản tin được `flush()` ngay sau khi ghi, không chờ đầy bộ đệm.
- Nhiều monitor có thể kết nối đồng thời; mỗi monitor nhận cùng một bản tin trong một chu kỳ.

## 5. Kênh UDP — heartbeat

- Agent gửi `HEARTBEAT <agentId> <ts>\n` (UTF-8) tới địa chỉ IP của từng monitor đang
  kết nối TCP, cổng **9009** (`Protocol.DEFAULT_HEARTBEAT_PORT`).
- Chu kỳ: **2000 ms** (`Protocol.HEARTBEAT_INTERVAL_MS`).
- UDP không đảm bảo tới nơi: mất gói thì bỏ qua, lần sau gửi lại. Không có ACK, không
  truyền lại.
- Giai đoạn khung: agent đã gửi heartbeat (kiểm chứng được bằng Wireshark), **monitor
  chưa mở cổng UDP lắng nghe** — phần này để TV2 làm cùng timeout/reconnect.

## 6. Giá trị mặc định

| Tham số | Giá trị | Nơi khai báo |
|---|---|---|
| Cổng TCP mặc định của agent | 9001 | `Protocol.DEFAULT_PORT`, đổi bằng `--port` |
| Chu kỳ gửi chỉ số | 2000 ms | `Protocol.SEND_INTERVAL_MS` |
| Cổng UDP heartbeat | 9009 | `Protocol.DEFAULT_HEARTBEAT_PORT` |
| Chu kỳ heartbeat | 2000 ms | `Protocol.HEARTBEAT_INTERVAL_MS` |
| Timeout kết nối TCP của monitor | 5000 ms | `Protocol.CONNECT_TIMEOUT_MS` |
| Timeout đọc của monitor | 10000 ms | `Protocol.READ_TIMEOUT_MS` |
| Timeout bắt tay phía agent | 5000 ms | `Protocol.HANDSHAKE_TIMEOUT_MS` |
| Chờ trước khi kết nối lại agent | 3000 ms | `Protocol.RECONNECT_DELAY_MS` (dùng ở TV2) |
| Tên file danh sách agent | `agents.txt` | `Protocol.DEFAULT_AGENTS_FILE` |

## 7. Ghi chú về trường `conn`

`conn` = **số monitor đang kết nối TCP tới agent** (đếm từ danh sách client đã bắt tay
thành công). Đây là **giới hạn đã chốt của bản v1**: Java thuần không có API chuẩn đếm
toàn bộ socket của hệ điều hành, nên agent không đọc bảng socket của HĐH (`/proc/net/tcp`
trên Linux, API winsock trên Windows). Con số này nhỏ (0–3 khi demo) nhưng trung thực và
đo được.

## 8. Hành vi khi mất kết nối

| Tình huống | Hành vi hiện tại (giai đoạn khung) | Việc còn lại |
|---|---|---|
| Agent tắt | Monitor nhận `readLine() == null` hoặc timeout, thread kết nối kết thúc, in log | TV2: đánh dấu OFFLINE, tự kết nối lại sau `RECONNECT_DELAY_MS` |
| Agent không gửi bản tin > 10 s | Monitor ném `SocketTimeoutException`, in log | TV2: chuyển OFFLINE trên giao diện |
| Monitor tắt | Agent đọc được `null`, đóng socket, giảm số kết nối | — |
| Monitor gửi sai token | Agent đóng socket và ghi log `TỪ CHỐI` | — |
| Sai IP/cổng trong `agents.txt` | Monitor báo lỗi kết nối cho agent đó, các agent khác vẫn chạy | TV2: retry theo backoff |
| Monitor "treo": kết nối TCP còn mở nhưng không đọc | Agent ghi tuần tự nên lệnh ghi có thể chặn cả vòng gửi của các monitor khác (Java không có write timeout) | TV2: hàng đợi + luồng gửi riêng cho từng monitor |

## 9. Quy tắc thay đổi giao thức

1. Sửa file này trước, ghi rõ lý do và ảnh hưởng tới cả hai phía.
2. Cập nhật `Metric`/`Protocol` cùng lúc; test `MetricRoundTripTest` phải qua.
3. Mở PR, báo cả nhóm; chỉ merge khi TV1 (chủ giao thức) đồng ý.
4. Tăng số phiên bản ở đầu file khi thay đổi không tương thích ngược.
