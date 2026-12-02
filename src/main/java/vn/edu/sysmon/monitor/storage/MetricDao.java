package vn.edu.sysmon.monitor.storage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import vn.edu.sysmon.protocol.Metric;

/**
 * Truy cập bảng metrics.
 *
 * <p>Chỉ hai thao tác theo yêu cầu: ghi một bản tin và nạp lại lịch sử theo khoảng
 * thời gian. Toàn bộ SQL dùng {@link PreparedStatement}, không nối chuỗi SQL.
 *
 * <p>Các phương thức đều {@code synchronized} vì cả monitor chỉ dùng MỘT
 * {@link Connection} (yêu cầu của đề) mà JDBC không cho nhiều thread dùng chung một
 * connection cùng lúc; bản tin đến từ nhiều thread mạng (mỗi agent một thread).
 */
public final class MetricDao implements AutoCloseable {

    private static final String INSERT_SQL =
            "INSERT INTO metrics (agent_id, cpu, ram, conn, ts) VALUES (?, ?, ?, ?, ?)";

    private static final String SELECT_SQL =
            "SELECT agent_id, cpu, ram, conn, ts FROM metrics"
            + " WHERE agent_id = ? AND ts BETWEEN ? AND ? ORDER BY ts";

    /**
     * Ngưỡng gom lô.
     *
     * <p>Giai đoạn khung ghi ngay từng bản tin (lô 1) để nhóm kiểm chứng được dữ liệu
     * xuống SQL Server ngay sau khi agent gửi. Cơ chế addBatch/executeBatch đã có sẵn.
     * TODO(tv4): đổi sang Protocol.DB_BATCH_SIZE (20), thêm luồng ghi riêng (thay cho
     * synchronized ở đây) để không chặn luồng mạng, và flush() định kỳ theo thời gian.
     */
    private static final int FLUSH_THRESHOLD = 1;

    private final Db db;
    private final List<Metric> buffer = new ArrayList<>();

    public MetricDao(Db db) {
        this.db = db;
    }

    /**
     * Thêm một bản tin vào lô và ghi xuống SQL Server khi đủ ngưỡng.
     *
     * @throws SQLException khi không ghi được (mất kết nối, sai quyền, thiếu bảng...)
     */
    public synchronized void insert(Metric metric) throws SQLException {
        buffer.add(metric);
        if (buffer.size() >= FLUSH_THRESHOLD) {
            flush();
        }
    }

    /** Ghi toàn bộ bản tin đang chờ bằng một lần executeBatch(). */
    public synchronized void flush() throws SQLException {
        if (buffer.isEmpty()) {
            return;
        }
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(INSERT_SQL)) {
                for (Metric metric : buffer) {
                    statement.setString(1, metric.getAgentId());
                    statement.setDouble(2, metric.getCpu());
                    statement.setDouble(3, metric.getRam());
                    statement.setInt(4, metric.getConn());
                    statement.setLong(5, metric.getTs());
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            buffer.clear();
        } catch (SQLException e) {
            // Bỏ lô hỏng: giữ lại thì mỗi 2 giây thêm một bản tin mà không bao giờ ghi
            // được, bộ đệm phình mãi và lần ghi sau có thể ghi lặp dữ liệu cũ.
            buffer.clear();
            // Connection có thể đã chết (SQL Server restart, rớt mạng) trong khi
            // isClosed() vẫn trả false — đóng để lần ghi sau mở connection mới.
            db.resetConnection();
            throw e;
        }
    }

    /**
     * Nạp lại lịch sử của một agent trong khoảng thời gian (epoch milliseconds).
     */
    public synchronized List<Metric> findByAgent(String agentId, long fromTs, long toTs) throws SQLException {
        List<Metric> result = new ArrayList<>();
        Connection connection = db.getConnection();
        try (PreparedStatement statement = connection.prepareStatement(SELECT_SQL)) {
            statement.setString(1, agentId);
            statement.setLong(2, fromTs);
            statement.setLong(3, toTs);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    result.add(new Metric(
                            rs.getString("agent_id"),
                            rs.getDouble("cpu"),
                            rs.getDouble("ram"),
                            rs.getInt("conn"),
                            rs.getLong("ts")));
                }
            }
        }
        return result;
    }

    @Override
    public synchronized void close() {
        try {
            flush();
        } catch (SQLException e) {
            System.err.println("[db] lỗi khi ghi nốt lô cuối: " + e.getMessage());
        }
    }
}
