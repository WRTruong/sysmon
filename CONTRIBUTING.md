# CONTRIBUTING.md — Quy tắc làm việc nhóm

Đồ án nhóm 4 người, mỗi người sở hữu trọn một thư mục. Mục tiêu: không ai giẫm lên
code của ai, `dev` luôn build được, `main` luôn là bản demo được.

## 1. Nhánh

| Nhánh | Vai trò |
|---|---|
| `main` | Bản nộp/báo cáo. **Chỉ nhận merge từ `dev`**, chỉ trưởng nhóm thao tác. |
| `dev` | Bản ghép chung của cả nhóm. Không ai push trực tiếp. |
| `feat/agent` | TV1 — giao thức, agent, TCP/UDP |
| `feat/monitor-core` | TV2 — monitor core, đa luồng, timeout, reconnect, `Main.java` |
| `feat/ui` | TV3 — giao diện |
| `feat/storage` | TV4 — lưu trữ, cấu hình, kiểm thử, README, đóng gói |

Bật bảo vệ nhánh trên GitHub cho `main` và `dev`: cấm push trực tiếp, bắt buộc 1 review
trước khi merge. Mỗi người chỉ push lên nhánh `feat/*` của mình.

## 2. Ai sở hữu thư mục nào

| Người | Phần | Thư mục | Việc Git |
|---|---|---|---|
| Thành viên 1 — **trưởng nhóm** Nguyễn Văn Trưởng (mạng máy tính) | Giao thức, agent, TCP/UDP | `protocol/`, `agent/` | Giữ repo: tạo nhánh, bảo vệ nhánh, duyệt + merge PR, tag, release |
| Thành viên 2 — Nguyễn Đình Hoà (CNPM) | Monitor core, đa luồng, timeout, reconnect, `Main.java` | `monitor/core/` | Push nhánh mình, mở PR, review PR của TV1 |
| Thành viên 3 — Nguyễn Ngọc Đông Nghi (CNPM) | Giao diện, bảng, biểu đồ, cảnh báo | `monitor/ui/` | Push nhánh mình, mở PR, review PR của TV4 |
| Thành viên 4 — Hồ Thúy Phượng (HTTT) | Lưu trữ SQL Server, cấu hình, kiểm thử, README, đóng gói + báo cáo | `monitor/storage/`, `config/`, `db/` | Push nhánh mình, mở PR, review PR của TV3 |

Không commit vào thư mục của người khác. Nếu buộc phải sửa (ví dụ đổi chữ ký hàm trong
`Metric`), mở PR riêng, ghi rõ lý do và tag người sở hữu để họ review.

## 3. Việc Git hằng tuần

1. Thứ 2–thứ 5: mỗi người commit nhỏ lên nhánh `feat/*` của mình.
2. Thứ 6: mỗi người mở PR `feat/*` → `dev`, ghi 2–3 dòng mô tả và cách chạy thử.
3. Người được phân công review đọc code, chạy `mvn package`, để lại comment.
4. **Trưởng nhóm là người duyệt và bấm merge.** Tác giả không tự merge PR của mình.
5. Cuối mỗi mốc (tuần 5, tuần 7): trưởng nhóm merge `dev` → `main` và tạo tag `v0.5`,
   `v1.0`.

## 4. Quy ước commit

- Một commit một việc, 30–90 dòng thay đổi là vừa.
- Tiêu đề theo mẫu `phần: việc đã làm`, thì hiện tại, không dấu chấm cuối:
  - `agent: thêm heartbeat UDP`
  - `monitor: đọc bản tin theo dòng`
  - `ui: dựng JTable 6 cột`
  - `storage: tạo bảng metrics và index`
  - `docs: cập nhật PROTOCOL.md v1`
- Không commit file cấu hình editor (`.idea/`, `.vscode/`, `nbproject/`, `build/`) và
  không commit `config/db.properties` (đã có trong `.gitignore`).
- **Cấm commit hộ người khác.** Mỗi commit phải do chính tác giả tạo; không sửa
  `--author`, không gộp code của người khác vào commit của mình.
- **Cấm push thẳng `dev`/`main`.** Mọi thay đổi vào hai nhánh này đi qua PR.

## 5. Luật review

- Mỗi PR phải có **1 người khác đọc** trước khi merge (theo vòng: TV2 review TV1,
  TV3 review TV4, TV1 review tất cả).
- Người review kiểm tra: build qua, không hard-code IP/tài khoản DB, SQL dùng
  `PreparedStatement`, comment tiếng Việt ở phần socket/thread/DB, không sửa file ngoài
  thư mục được giao.
- Trưởng nhóm duyệt cuối và bấm merge. PR chưa có review thì không merge, kể cả khi
  đang gấp.
- Không force-push lên nhánh đã có PR đang mở.

## 6. File dùng chung

`Metric`, `Protocol`, `Main.java`, `pom.xml`, `agents.txt`, `.gitignore` là file dùng
chung:

- Muốn đổi: mở PR riêng, mô tả lý do, báo cả nhóm trong nhóm chat trước khi merge.
- Không đổi định dạng bản tin mà không sửa `PROTOCOL.md` và test `MetricRoundTripTest`.
- Không tự thêm dependency vào `pom.xml` (xem `AGENTS.md`).

## 7. Chạy thử trước khi mở PR

```bash
mvn package
java -jar target/sysmon.jar agent --port 9001 --name may-A --token abc123
java -jar target/sysmon.jar monitor --config agents.txt
```

Ghi vào mô tả PR: đã chạy lệnh nào, kết quả thấy gì (dòng bảng, bản ghi trong
`metrics`), phần nào còn `TODO`.
