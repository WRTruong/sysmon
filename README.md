# SysMon — Hệ thống giám sát sức khỏe máy chủ (Agent – Monitor)

Đồ án cuối kỳ môn **Lập trình mạng máy tính**. Agent Server chạy trên máy bị giám sát,
mỗi 2 giây đo CPU load, phần trăm RAM đã dùng và số kết nối TCP rồi gửi bản tin JSON
qua **TCP** cho Monitoring Client. Client chủ động kết nối **nhiều agent cùng lúc**
(mỗi agent một thread), hiển thị bảng trạng thái bằng **Swing** và lưu dữ liệu vào
**SQL Server** qua JDBC. Heartbeat đi bằng **UDP**.

```
Agent Server (máy bị giám sát)          Monitoring Client (máy quản trị)
  mở cổng TCP 9001                        đọc agents.txt
  đo chỉ số mỗi 2 s        ===TCP===>     1 thread / 1 agent
  gửi heartbeat UDP        ===UDP===>     JTable + ghi SQL Server
```

Định dạng bản tin và luật bắt tay: xem **PROTOCOL.md** (tài liệu chuẩn, không tự đổi).

---

## 1. Yêu cầu môi trường

| Thành phần | Phiên bản | Ghi chú |
|---|---|---|
| JDK | **22.x** (đề ghi 22.0.1; máy nhóm đang dùng **22.0.2**) | `pom.xml` đặt `maven.compiler.release=22` nên mọi bản 22.x đều build được |
| Maven | 3.9.x | Build bằng `mvn package` |
| Apache NetBeans | bản mở được Maven project | Môi trường nộp bài/báo cáo |
| SQL Server | 2019/2022, kể cả Express | Cần bật TCP/IP và SQL Server Authentication |

Project là **Maven thuần**, không có file cấu hình IDE: mở bằng NetBeans (File → Open
Project → chọn thư mục `sysmon`) hoặc VS Code + Java Extension Pack đều build/run được.
Repo không commit `.idea/`, `.vscode/`, `nbproject/`, `build/`.

## 2. Cấu trúc

```
sysmon/
├── pom.xml                  # Java 22, dependency duy nhất: mssql-jdbc, đóng gói 1 jar
├── AGENTS.md                # quy tắc cho AI khi sinh code
├── PROTOCOL.md              # đặc tả giao thức (bản tin, HELLO, TCP/UDP, timeout)
├── CONTRIBUTING.md          # nhánh, phân công, commit, review
├── CHECKLIST.md             # checklist trước khi merge và trước khi demo
├── agents.txt               # danh sách agent: tên ip cổng token
├── config/db.properties.example   # mẫu (commit), db.properties là bản thật (gitignore)
├── db/schema.sql            # tạo database sysmon + bảng metrics + index
└── src/main/java/vn/edu/sysmon/
    ├── Main.java            # chọn vai trò agent/monitor từ tham số dòng lệnh
    ├── protocol/            # Metric (toJson/fromJson), Protocol (hằng số)
    ├── agent/               # AgentServer, MetricCollector, HeartbeatSender
    ├── monitor/core/        # AgentConnection, MonitorManager
    ├── monitor/ui/          # MonitorFrame (JFrame + JTable)
    ├── monitor/storage/     # Db, MetricDao
    └── config/Config.java   # đọc agents.txt
```

## 3. Build

```bash
mvn package
```

Kết quả: **`target/sysmon.jar`** — một file duy nhất, đã gói cả driver `mssql-jdbc`
bên trong nên chạy được ở máy khác mà không cần Maven.

## 4. Chạy

Vai trò **agent** (máy bị giám sát):

```bash
java -jar target/sysmon.jar agent --port 9001 --name may-A --token abc123
```

- `--port` cổng TCP lắng nghe (mặc định 9001), `--name` tên hiển thị, `--token` token
  bắt tay. Bỏ `--token` thì agent **không kiểm tra** token.

Vai trò **monitor** (máy quản trị):

```bash
java -jar target/sysmon.jar monitor --config agents.txt
```

Cửa sổ Swing hiện bảng 5 cột `Agent | CPU % | RAM % | Kết nối | Thời điểm`, đồng thời
console in từng bản tin nhận được. Dữ liệu cũng được ghi vào bảng `metrics`.

> Monitor bắt buộc có `config/db.properties`. Thiếu file thì chương trình dừng và báo
> rõ đường dẫn cần tạo (không chạy trong im lặng). Nếu file có nhưng SQL Server không
> kết nối được, monitor vẫn chạy và chỉ cảnh báo "không lưu dữ liệu".

## 5. Thêm agent vào `agents.txt`

Mỗi dòng một agent, **4 cột**: `tên ip cổng token`

```
may-A   127.0.0.1   9001   abc123
may-B   192.168.1.20   9001
```

- `tên`: tên hiển thị, không dấu cách, không trùng.
- `ip`: IP hoặc hostname của máy chạy agent.
- `cổng`: cổng TCP agent đang mở.
- `token`: token bắt tay; **để trống = agent không kiểm tra token**.

Dòng trống và dòng bắt đầu bằng `#` bị bỏ qua. Dòng sai định dạng sẽ báo kèm số dòng.

## 6. Chuẩn bị SQL Server

### 6.1. Tạo database

Chạy `db/schema.sql` một lần (file tạo database `sysmon`, bảng `metrics`, index
`ix_metrics_agent_ts`):

```bash
sqlcmd -S localhost -U sa -P "<mat-khau-sa>" -i db/schema.sql
```

Hoặc mở file bằng SQL Server Management Studio / Azure Data Studio rồi Execute.
Lưu ý: `CREATE DATABASE` báo lỗi nếu database đã tồn tại — chỉ chạy lại sau khi xoá.

### 6.2. Điền `config/db.properties`

```bash
copy config\db.properties.example config\db.properties     # Windows
cp config/db.properties.example config/db.properties        # Linux/macOS
```

Nội dung (file này **không commit**):

```properties
url=jdbc:sqlserver://localhost:1433;databaseName=sysmon;encrypt=true;trustServerCertificate=true
user=sa
password=<mat-khau-that>
```

Khuyến nghị tạo login riêng cho ứng dụng thay vì dùng `sa`:

```sql
CREATE LOGIN sysmon_app WITH PASSWORD = '<mat-khau-manh>';
USE sysmon;
CREATE USER sysmon_app FOR LOGIN sysmon_app;
ALTER ROLE db_owner ADD MEMBER sysmon_app;
```

### 6.3. Nếu máy chưa có SQL Server

Cài **SQL Server Express** (miễn phí) và bật hai thứ trong SQL Server Configuration
Manager: **TCP/IP** của instance (cổng tĩnh 1433) và **SQL Server Authentication**.
Khi đó `url` thường là:

```properties
# instance mặc định SQLEXPRESS (trong .properties phải viết hai dấu gạch chéo)
url=jdbc:sqlserver://localhost\\SQLEXPRESS;databaseName=sysmon;encrypt=true;trustServerCertificate=true
```

Hoặc **LocalDB** (chỉ dành cho máy cá nhân, không dùng để demo nhiều máy):

```properties
url=jdbc:sqlserver://localhost;databaseName=sysmon;integratedSecurity=true
```

⚠️ LocalDB + `integratedSecurity=true` cần thêm thư viện native `mssql-jdbc_auth-*.dll`
của driver (không có sẵn trong jar) và phải trỏ `java.library.path` tới thư mục chứa
nó. Vì vậy nhóm nên dùng Express với SQL Authentication cho buổi demo.

**Phần chưa kiểm chứng:** nếu bạn dùng LocalDB, đường dẫn `integratedSecurity` chưa
được nhóm chạy thử; chỉ nhánh SQL Server Express + SQL login là đã được kiểm chứng.

## 7. Chạy thử 3 agent trên một máy

Mở 3 terminal (agent 1, agent 2, agent 3) và một terminal cho monitor:

```bash
java -jar target/sysmon.jar agent --port 9001 --name may-A --token abc123
java -jar target/sysmon.jar agent --port 9002 --name may-B --token abc123
java -jar target/sysmon.jar agent --port 9003 --name may-C --token abc123
java -jar target/sysmon.jar monitor --config agents.txt
```

`agents.txt` mặc định đã có đúng 3 dòng cho 127.0.0.1 cổng 9001/9002/9003 với token
`abc123`. Bảng hiện 3 dòng, mỗi dòng cập nhật 2 giây một lần.

Kiểm tra dữ liệu đã ghi:

```sql
SELECT TOP 10 agent_id, cpu, ram, conn, ts, created_at
FROM metrics ORDER BY id DESC;
```

Tắt một agent (Ctrl+C) — giai đoạn khung: dòng của agent đó **ngừng cập nhật** và
console báo agent đóng kết nối; việc tự chuyển trạng thái Offline + reconnect là TODO
của TV2.

> Trên Windows, nếu máy khác không kết nối được, mở firewall cho cổng TCP của agent
> (ví dụ `netsh advfirewall firewall add rule name="SysMon 9001" dir=in action=allow
> protocol=TCP localport=9001`).

## 8. Kiểm thử

Đề chỉ cho phép một test nhỏ và không cho thêm dependency, nên test `Metric` là lớp có
`main()`:

```bash
mvn -q package
java -cp "target/classes;target/test-classes" vn.edu.sysmon.protocol.MetricRoundTripTest
java -cp "target/classes;target/test-classes" vn.edu.sysmon.agent.AgentHandshakeTest
```

(trên Linux/macOS đổi `;` thành `:`). Test kiểm tra `toJson()` sinh đúng chuỗi, đọc lại
bằng `fromJson()` khớp hoàn toàn, thứ tự trường không quan trọng, và bản tin thiếu
trường/sai miền giá trị bị từ chối. `AgentHandshakeTest` bật agent trên cổng trống
rồi kiểm tra token đúng/sai/thiếu, token rỗng, 2 monitor cùng lúc, monitor ngắt đột ngột,
agent tắt, dòng rác 100 KB, dòng 5 MB không xuống dòng (cắt ngay, không chờ timeout),
HELLO gửi nhỏ giọt và monitor im lặng (đóng sau hạn chót tổng 5 giây).

## 9. Trạng thái giai đoạn khung và phần còn TODO

Đã chạy được:

- `Metric`/`Protocol` hoàn chỉnh, test hai chiều qua.
- Agent: đọc CPU/RAM bằng `MXBean`, gửi bản tin thật mỗi 2 giây cho nhiều monitor,
  bắt tay `HELLO <token>` và từ chối sai token, heartbeat UDP.
- Monitor: nhiều agent, mỗi agent một thread, in console, bảng Swing cập nhật.
- Lưu trữ: `Db` đọc `db.properties`, `MetricDao.insert` + `findByAgent`, ghi vào SQL Server.

Chưa làm (để đúng người phụ trách, tìm bằng `grep -rn "TODO(tv"`):

| TODO | Người | Nội dung |
|---|---|---|
| `TODO(tv2)` | TV2 | Trạng thái CONNECTING/ONLINE/OFFLINE, timeout → Offline, reconnect có backoff, monitor lắng nghe UDP heartbeat |
| `TODO(tv3)` | TV3 | Cột trạng thái, tô màu theo ngưỡng, cảnh báo, biểu đồ CPU/RAM bằng Graphics2D |
| `TODO(tv4)` | TV4 | Luồng ghi DB riêng, batch 20 bản tin, flush định kỳ theo thời gian |

Giới hạn đã chốt: `conn` = số monitor đang kết nối tới agent, không đếm toàn bộ socket
của hệ điều hành (xem `PROTOCOL.md` mục 7). So sánh token bắt tay đã làm theo thời gian
hằng số.

## 10. Đã kiểm chứng / chưa kiểm chứng

Đã chạy thật trên máy Windows 10 với JDK 22 target (build bằng JDK 22.0.2 với
`--release 22`) và SQL Server 2022 Express:

- `mvn package` thành công, sinh `target/sysmon.jar`.
- `MetricRoundTripTest` qua.
- Agent gửi đúng JSON mỗi 2 giây; sai token bị đóng kết nối và ghi log `TỪ CHỐI`.
- 3 agent cổng 9001/9002/9003 + monitor: console nhận bản tin của cả 3, dòng `metrics`
  mới xuất hiện với `ts` khớp thời điểm đo.
- `agents.txt` 3 dòng được đọc đúng; thiếu `config/db.properties` thì monitor báo lỗi
  rõ và dừng.

**Chưa kiểm chứng:** giao diện chưa được chụp ảnh/đánh giá thẩm mỹ (chỉ xác nhận cửa
sổ mở được và dữ liệu được đẩy vào bảng); chưa chạy 2 máy thật qua LAN; chưa bắt gói
Wireshark; heartbeat UDP mới gửi đi, monitor chưa lắng nghe; LocalDB chưa thử.
