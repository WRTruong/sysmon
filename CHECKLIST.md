# CHECKLIST.md

## Trước khi merge PR

- [ ] Đã chạy `mvn package`, build qua, không còn lỗi biên dịch.
- [ ] Commit chỉ nằm trong thư mục mình phụ trách, không sửa file dùng chung lén.
- [ ] Không hard-code IP, cổng, tên máy, token hay tài khoản DB.
- [ ] SQL dùng `PreparedStatement`; không có dependency mới ngoài `mssql-jdbc`.
- [ ] Đã tự đọc và hiểu toàn bộ code AI sinh ra, giải thích được khi bị hỏi.

## Trước khi demo

- [ ] Đã tạo database bằng `db/schema.sql` và điền `config/db.properties`.
- [ ] Chạy 3 agent trên một máy ở cổng 9001/9002/9003, monitor thấy đủ 3 dòng.
- [ ] Tắt 1 agent: client chuyển dòng đó sang Offline, 2 agent còn lại vẫn chạy.
- [ ] Bảng `metrics` có bản ghi mới, timestamp khớp với dòng trên giao diện.
- [ ] Đổi vai trò agent/monitor chỉ bằng tham số dòng lệnh, cùng một file jar.
