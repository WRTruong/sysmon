-- db/schema.sql — tạo database và bảng cho SysMon
-- Chạy bằng SQL Server Management Studio, Azure Data Studio hoặc sqlcmd:
--   sqlcmd -S localhost -U sa -P "<mat-khau>" -i db/schema.sql
-- File này chạy lại được nhiều lần? KHÔNG: CREATE DATABASE sẽ báo lỗi nếu đã tồn tại.

CREATE DATABASE sysmon;
GO
USE sysmon;
GO
CREATE TABLE metrics (
    id         BIGINT IDENTITY(1,1) PRIMARY KEY,
    agent_id   NVARCHAR(50) NOT NULL,
    cpu        FLOAT        NOT NULL,
    ram        FLOAT        NOT NULL,
    conn       INT          NOT NULL,
    ts         BIGINT       NOT NULL,  -- epoch milliseconds
    created_at DATETIME2    NOT NULL DEFAULT SYSDATETIME()
);
CREATE INDEX ix_metrics_agent_ts ON metrics(agent_id, ts);
GO
