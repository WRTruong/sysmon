# AGENTS.md — Quy tắc cho AI khi sinh code trong repo này

Repo này là đồ án môn **Lập trình mạng máy tính**. Khi sinh code, tuân thủ đúng các
điều dưới đây. Không tự mở rộng phạm vi, không thêm thư viện, không đổi kiến trúc.

## Ngôn ngữ và build

- Chỉ dùng **Java 22** và **Maven**. Không thêm Gradle, Ant, Kotlin, Scala, script Python.
- `pom.xml` giữ `maven.compiler.release=22`. Không đổi sang `source`/`target` cũ.
- **Dependency duy nhất được phép là `com.microsoft.sqlserver:mssql-jdbc`.** Không thêm
  JUnit, Log4j, Gson/Jackson, HikariCP, Lombok, JavaFX, Spring hay bất cứ gì khác —
  kể cả test-scope. Test viết bằng lớp có `main()`.
- Không thêm plugin Maven mới ngoài compiler và shade đã có.
- GUI chỉ dùng **Swing** (`JFrame`, `JTable`, `SwingUtilities`). Không JavaFX, không web,
  không HTML, không Python.
- Đóng gói ra **một file jar duy nhất** `target/sysmon.jar`; chọn vai trò bằng tham số
  dòng lệnh `agent` hoặc `monitor`. Không tạo hai main class riêng cho hai vai trò.

## Giao thức

- Đọc `PROTOCOL.md` trước khi sửa bất kỳ phần truyền thông. Không tự đổi tên trường,
  thêm trường, đổi đơn vị hay đổi kiểu dữ liệu.
- Bản tin chỉ số là **một dòng JSON kết thúc bằng `\n`**, đúng thứ tự trường
  `agentId, cpu, ram, conn, ts`. TCP cho chỉ số, UDP cho heartbeat.
- Bắt tay luôn là `HELLO <token>\n` gửi từ monitor ngay sau khi mở socket TCP.
- Mọi hằng số giao thức (cổng, chu kỳ, timeout) khai báo trong `protocol/Protocol.java`;
  không viết số trực tiếp trong lớp khác.

## Phạm vi và quyền sửa file

- Chỉ sửa file trong thư mục được giao cho phần việc đang làm
  (`protocol/`+`agent/`, `monitor/core/`, `monitor/ui/`, `monitor/storage/`+`config/`).
  Không sửa file của người khác trong cùng thay đổi.
- `Metric`, `Protocol`, `Main.java` là file dùng chung: muốn đổi thì mô tả lý do trong PR
  và báo cả nhóm, không sửa lặng lẽ.
- Không tạo tài liệu mới ngoài `README.md`, `PROTOCOL.md`, `AGENTS.md`, `CONTRIBUTING.md`,
  `CHECKLIST.md`. Không thêm file `.md` phụ, không thêm thư mục `docs/` khi chưa được giao.
- Không commit `.idea/`, `.vscode/`, `nbproject/`, `build/`, `config/db.properties`.

## Cấu hình và bảo mật

- Không hard-code IP, cổng, tên máy, token hay tài khoản DB trong bất kỳ file `.java` nào.
  Agent nhận `--port --name --token`; monitor đọc `agents.txt`; DB đọc `config/db.properties`.
- Không ghi mật khẩu thật vào `config/db.properties.example`, README hay code.
- Không gọi cơ chế token là "TLS" hay "mã hoá": nó là bắt tay token dạng rõ, phải nêu
  giới hạn đúng như `PROTOCOL.md` mục 3.

## SQL

- Mọi câu SQL dùng `PreparedStatement` và tham số `?`. Không nối chuỗi SQL, không
  `Statement.execute("... " + bien)`.
- Chỉ hai lớp ở tầng lưu trữ: `Db` (mở/đóng `Connection`) và `MetricDao`
  (`insert`, `findByAgent`). Không thêm ORM, connection pool, migration framework.
- Giữ **một** `Connection` cho quá trình ghi, dùng `addBatch`/`executeBatch`; không mở
  connection mới cho mỗi bản tin.

## Thread và socket

- Mỗi agent là một kết nối TCP riêng trên một thread riêng (`AgentConnection`); một agent
  lỗi không được làm dừng thread khác.
- Cập nhật Swing luôn qua `SwingUtilities.invokeLater`, không sửa model bảng từ thread mạng.
- Socket phải có timeout khi chờ (`connect` timeout, `setSoTimeout`); thread và socket
  phải được đóng trong `finally`/`try-with-resources`.
- Bắt `IOException`/`InterruptedException` và xử lý hoặc ghi log — không để `catch` rỗng
  nuốt lỗi, trừ khi đóng tài nguyên đã đóng (kèm comment).

## Comment

- Comment viết bằng **tiếng Việt**, tập trung ở phần **socket, thread, timeout, JDBC**:
  giải thích vì sao chặn ở đâu, timeout để làm gì, thread nào sở hữu dữ liệu gì.
- Không comment lại điều code đã nói rõ. Không để comment tiếng Anh trong code mới.
- Phần chưa làm phải ghi đúng mẫu `// TODO(tv1): mô tả` / `tv2` / `tv3` / `tv4` theo
  bảng phân công trong `CONTRIBUTING.md`.

## Trước khi commit

- Chạy `mvn package` và chỉ commit khi build qua, không còn lỗi biên dịch.
- Chạy `MetricRoundTripTest` nếu có sửa `Metric` hoặc `Protocol`.
- Đọc lại toàn bộ code AI sinh ra, hiểu và giải thích được từng đoạn trước khi commit.
