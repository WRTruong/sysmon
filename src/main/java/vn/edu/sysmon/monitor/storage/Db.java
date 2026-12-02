package vn.edu.sysmon.monitor.storage;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

/**
 * Đọc thông tin kết nối SQL Server từ config/db.properties và giữ một Connection.
 *
 * <p>Không hard-code url/user/password. Thiếu file hoặc thiếu khóa 'url' thì ném
 * {@link IOException} với thông báo rõ ràng — không nuốt lỗi để chương trình chạy
 * tiếp trong trạng thái "không biết mình không có DB".
 */
public final class Db implements AutoCloseable {

    private final String url;
    private final String user;
    private final String password;
    private Connection connection;

    private Db(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    /**
     * Đọc file cấu hình.
     *
     * @throws IOException khi file không tồn tại hoặc thiếu khóa bắt buộc
     */
    public static Db fromFile(Path configFile) throws IOException {
        if (!Files.isRegularFile(configFile)) {
            throw new IOException("Không tìm thấy file cấu hình DB: " + configFile.toAbsolutePath()
                    + "\n  Hãy sao chép config/db.properties.example thành config/db.properties"
                    + " rồi điền url, user, password.");
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(configFile, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        String url = properties.getProperty("url", "").trim();
        String user = properties.getProperty("user", "").trim();
        String password = properties.getProperty("password", "");
        if (url.isEmpty()) {
            throw new IOException("File " + configFile + " thiếu khóa 'url'"
                    + " (ví dụ: jdbc:sqlserver://localhost:1433;databaseName=sysmon;encrypt=true;trustServerCertificate=true)");
        }
        return new Db(url, user, password);
    }

    /**
     * Trả về connection dùng chung.
     *
     * <p>Giữ đúng MỘT connection cho cả quá trình ghi, không mở mới cho mỗi bản tin
     * (mở connection là thao tác đắt, gửi 2 giây/lần sẽ rất phí).
     */
    public synchronized Connection getConnection() throws SQLException {
        if (connection == null || connection.isClosed()) {
            // DriverManager tự tìm driver mssql-jdbc đã đóng gói trong jar
            connection = DriverManager.getConnection(url, user, password);
        }
        return connection;
    }

    /**
     * Đóng connection hiện tại (nếu có) để lần {@link #getConnection()} sau mở lại.
     *
     * <p>Dùng khi một lệnh SQL vừa lỗi: connection có thể đã chết mà
     * {@code isClosed()} vẫn trả false, nên không thể tin vào kiểm tra đó.
     */
    public synchronized void resetConnection() {
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException e) {
                System.err.println("[db] lỗi khi đóng connection: " + e.getMessage());
            }
            connection = null;
        }
    }

    @Override
    public void close() {
        resetConnection();
    }
}
