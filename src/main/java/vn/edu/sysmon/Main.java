package vn.edu.sysmon;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.SwingUtilities;

import vn.edu.sysmon.agent.AgentServer;
import vn.edu.sysmon.config.Config;
import vn.edu.sysmon.monitor.core.MonitorManager;
import vn.edu.sysmon.monitor.storage.Db;
import vn.edu.sysmon.monitor.storage.MetricDao;
import vn.edu.sysmon.monitor.ui.MonitorFrame;
import vn.edu.sysmon.protocol.Protocol;

/**
 * Điểm vào duy nhất của chương trình.
 *
 * <pre>
 * java -jar target/sysmon.jar agent   --port 9001 --name may-A --token abc123
 * java -jar target/sysmon.jar monitor --config agents.txt
 * </pre>
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        if (args.length == 0) {
            printUsage();
            System.exit(2);
            return;
        }
        switch (args[0]) {
            case "agent" -> runAgent(args);
            case "monitor" -> runMonitor(args);
            case "-h", "--help", "help" -> printUsage();
            default -> {
                System.err.println("Vai trò không hợp lệ: " + args[0]);
                printUsage();
                System.exit(2);
            }
        }
    }

    // ------------------------------------------------------------------
    // Vai trò agent (chạy trên máy bị giám sát)
    // ------------------------------------------------------------------

    private static void runAgent(String[] args) {
        String portValue = flag(args, "--port", String.valueOf(Protocol.DEFAULT_PORT));
        int port;
        try {
            port = Integer.parseInt(portValue);
        } catch (NumberFormatException e) {
            System.err.println("--port không hợp lệ: " + portValue);
            System.exit(2);
            return;
        }
        if (port < 1 || port > 65535) {
            System.err.println("--port phải trong 1..65535, nhận được " + port);
            System.exit(2);
            return;
        }
        String name = flag(args, "--name", defaultHostName());
        String token = flag(args, "--token", "");

        AgentServer server = new AgentServer(name, port, token);
        try {
            server.start();
        } catch (IOException e) {
            // Cổng đang bị chiếm hoặc không đủ quyền: báo rõ rồi thoát
            System.err.println("[agent] không mở được cổng " + port + ": " + e.getMessage());
            System.exit(1);
            return;
        }

        Runtime.getRuntime().addShutdownHook(new Thread(server::close, "agent-shutdown"));

        try {
            // Giữ tiến trình sống; các thread của agent đều là daemon nên phải chờ ở đây
            new CountDownLatch(1).await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String defaultHostName() {
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (IOException e) {
            System.err.println("[agent] không lấy được tên máy, dùng 'agent': " + e.getMessage());
            return "agent";
        }
    }

    // ------------------------------------------------------------------
    // Vai trò monitor (chạy trên máy quản trị)
    // ------------------------------------------------------------------

    private static void runMonitor(String[] args) {
        String configPath = flag(args, "--config", Protocol.DEFAULT_AGENTS_FILE);

        List<Config.AgentEntry> agents;
        try {
            agents = Config.loadAgents(Path.of(configPath));
        } catch (IOException e) {
            System.err.println("[monitor] không đọc được danh sách agent: " + e.getMessage());
            System.exit(1);
            return;
        }
        if (agents.isEmpty()) {
            System.err.println("[monitor] " + configPath + " không có agent nào (mỗi dòng: tên ip cổng token)");
            System.exit(1);
            return;
        }

        Db db;
        try {
            db = Db.fromFile(Path.of(Protocol.DEFAULT_DB_CONFIG));
        } catch (IOException e) {
            System.err.println("[monitor] LỖI CẤU HÌNH DB: " + e.getMessage());
            System.err.println("[monitor] dừng chương trình — xem README.md mục cấu hình SQL Server");
            System.exit(1);
            return;
        }

        MetricDao dao = null;
        try {
            // Thử kết nối ngay để báo lỗi sớm, không đợi tới bản tin đầu tiên
            db.getConnection();
            dao = new MetricDao(db);
            System.out.println("[monitor] đã kết nối SQL Server, dữ liệu sẽ ghi vào bảng metrics");
        } catch (SQLException e) {
            System.err.println("[monitor] CẢNH BÁO: không kết nối được SQL Server: " + e.getMessage());
            System.err.println("[monitor] monitor vẫn chạy nhưng KHÔNG lưu dữ liệu");
        }

        final MetricDao metricDao = dao;
        final AtomicBoolean dbWarned = new AtomicBoolean(false);

        try {
            MonitorFrame frame = new MonitorFrame();
            SwingUtilities.invokeLater(() -> frame.setVisible(true));

            MonitorManager manager = new MonitorManager(metric -> {
                frame.updateMetric(metric);
                if (metricDao != null) {
                    try {
                        metricDao.insert(metric);
                    } catch (SQLException e) {
                        // Chỉ báo một lần để console không bị spam mỗi 2 giây
                        if (dbWarned.compareAndSet(false, true)) {
                            System.err.println("[monitor] không ghi được vào SQL Server: " + e.getMessage());
                        }
                    }
                }
            });
            manager.start(agents);

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                manager.stop();
                if (metricDao != null) {
                    metricDao.close();
                }
                db.close();
            }, "monitor-shutdown"));
        } catch (RuntimeException e) {
            System.err.println("[monitor] không mở được giao diện: " + e.getMessage());
            System.err.println("[monitor] nếu chạy trên máy không có màn hình, Swing không khởi động được");
            db.close();
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------
    // Đọc tham số dòng lệnh
    // ------------------------------------------------------------------

    /** Lấy giá trị sau một cờ dạng {@code --ten gia-tri}, trả về mặc định nếu không có. */
    private static String flag(String[] args, String name, String defaultValue) {
        for (int i = 1; i < args.length - 1; i++) {
            if (args[i].equals(name)) {
                return args[i + 1];
            }
        }
        return defaultValue;
    }

    private static void printUsage() {
        System.out.println("""
                SysMon — Hệ thống giám sát sức khỏe máy chủ qua TCP/UDP

                Cách dùng:
                  java -jar target/sysmon.jar agent   --port 9001 --name may-A --token abc123
                  java -jar target/sysmon.jar monitor --config agents.txt

                Vai trò agent (máy bị giám sát):
                  --port   cổng TCP lắng nghe (mặc định 9001)
                  --name   tên agent hiển thị ở monitor (mặc định: tên máy)
                  --token  token bắt tay; để trống nghĩa là không kiểm tra token

                Vai trò monitor (máy quản trị):
                  --config file danh sách agent (mặc định agents.txt)
                           mỗi dòng: tên ip cổng token
                """);
    }
}
