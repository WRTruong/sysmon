package vn.edu.sysmon.monitor.core;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import vn.edu.sysmon.config.Config;
import vn.edu.sysmon.protocol.Metric;

/**
 * Quản lý nhiều agent cùng lúc bằng một thread pool.
 *
 * <p>Mỗi agent chiếm đúng một thread {@link AgentConnection}; pool có số thread bằng số
 * agent nên không agent nào phải chờ agent khác. Bản tin nhận được đẩy ra ngoài qua
 * {@link Consumer} để lớp trên (giao diện, lưu trữ) tự quyết định xử lý.
 */
public final class MonitorManager implements AutoCloseable {

    private final Consumer<Metric> onMetric;
    private final List<AgentConnection> connections = new CopyOnWriteArrayList<>();
    private ExecutorService pool;

    /**
     * @param onMetric nơi nhận bản tin; được gọi trên thread mạng của từng agent,
     *                 nên bên trong phải tự chuyển sang EDT nếu cập nhật Swing
     */
    public MonitorManager(Consumer<Metric> onMetric) {
        this.onMetric = onMetric;
    }

    /** Mở kết nối tới toàn bộ agent trong danh sách. Hàm trả về ngay. */
    public void start(List<Config.AgentEntry> agents) {
        if (agents == null || agents.isEmpty()) {
            System.out.println("[monitor] danh sách agent rỗng — không có gì để kết nối");
            return;
        }
        AtomicInteger counter = new AtomicInteger();
        pool = Executors.newFixedThreadPool(agents.size(), runnable -> {
            Thread thread = new Thread(runnable, "monitor-agent-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        for (Config.AgentEntry agent : agents) {
            AgentConnection connection = new AgentConnection(agent, onMetric);
            connections.add(connection);
            pool.submit(connection);
            System.out.println("[monitor] bắt đầu giám sát " + agent);
        }
        System.out.println("[monitor] đang giám sát " + agents.size() + " agent, mỗi agent một thread");
    }

    /** Dừng toàn bộ kết nối và đóng thread pool. */
    public void stop() {
        // Đóng socket trước rồi mới shutdownNow: thread đang chặn ở readLine() chỉ thoát
        // khi socket bị đóng, nên chỉ dựa vào hủy task là không đủ.
        for (AgentConnection connection : connections) {
            connection.close();
        }
        connections.clear();
        if (pool != null) {
            pool.shutdownNow();
        }
        System.out.println("[monitor] đã dừng tất cả kết nối");
    }

    @Override
    public void close() {
        stop();
    }
}
