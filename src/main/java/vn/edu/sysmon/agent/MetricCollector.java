package vn.edu.sysmon.agent;

import com.sun.management.OperatingSystemMXBean;

import java.lang.management.ManagementFactory;
import java.util.function.IntSupplier;

import vn.edu.sysmon.protocol.Metric;

/**
 * Đo chỉ số sức khỏe của máy đang chạy agent.
 *
 * <p>CPU và RAM lấy từ {@link com.sun.management.OperatingSystemMXBean} (đề yêu cầu),
 * không đọc file hệ thống và không dùng thư viện ngoài.
 */
public final class MetricCollector {

    private final String agentId;
    private final OperatingSystemMXBean os;
    private final IntSupplier openConnections;

    /**
     * @param agentId         tên agent ghi vào bản tin
     * @param openConnections hàm trả về số kết nối TCP đang mở phía agent
     *                        (AgentServer truyền vào số monitor đang kết nối)
     */
    public MetricCollector(String agentId, IntSupplier openConnections) {
        this.agentId = agentId;
        this.os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        this.openConnections = openConnections;
    }

    /** Đo một lần và trả về bản tin đã sẵn sàng gửi. */
    public Metric collect() {
        double cpu = round1(cpuLoadPercent());
        double ram = round1(usedRamPercent());
        int conn = openConnections.getAsInt();
        return new Metric(agentId, cpu, ram, conn, System.currentTimeMillis());
    }

    /**
     * Phần trăm CPU load của toàn hệ thống.
     * getCpuLoad() trả về 0..1, hoặc số âm khi JVM chưa đo được (lần gọi đầu tiên).
     */
    private double cpuLoadPercent() {
        double load = os.getCpuLoad();
        if (load < 0) {
            return 0.0;
        }
        return Math.min(100.0, load * 100.0);
    }

    /** Phần trăm RAM hệ thống đã dùng = (tổng - trống) / tổng * 100. */
    private double usedRamPercent() {
        long total = os.getTotalMemorySize();
        long free = os.getFreeMemorySize();
        if (total <= 0) {
            return 0.0;
        }
        double used = (double) (total - free) / total * 100.0;
        return Math.max(0.0, Math.min(100.0, used));
    }

    /**
     * Làm tròn 1 chữ số thập phân đúng như định dạng bản tin.
     * Dùng Math.round thay vì String.format để giữ kiểu double.
     */
    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    // TODO(tv1): nếu cần "số socket TCP đang mở" theo nghĩa toàn hệ điều hành (không chỉ
    // kết nối của agent), phải đọc bảng socket của HĐH — /proc/net/tcp trên Linux, hoặc
    // API của Windows. Cách hiện tại chỉ đếm số monitor đang kết nối tới agent nên số
    // liệu nhỏ; ghi rõ giới hạn này trong PROTOCOL.md trước khi đổi hành vi.
}
