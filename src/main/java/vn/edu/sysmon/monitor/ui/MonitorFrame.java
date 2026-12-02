package vn.edu.sysmon.monitor.ui;

import java.awt.BorderLayout;
import java.awt.Font;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;

import vn.edu.sysmon.protocol.Metric;

/**
 * Cửa sổ chính của Monitoring Client.
 *
 * <p>Giai đoạn khung chỉ có bảng trạng thái; biểu đồ, tô màu và cảnh báo là việc của
 * TV3 (xem TODO cuối lớp).
 */
public final class MonitorFrame extends JFrame {

    private static final String[] COLUMNS = {"Agent", "CPU %", "RAM %", "Kết nối", "Thời điểm"};
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final DefaultTableModel model;
    private final JTable table;
    private final Map<String, Integer> rowByAgent = new HashMap<>();

    public MonitorFrame() {
        super("SysMon — Monitoring Client");
        model = new DefaultTableModel(COLUMNS, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(model);
        table.setRowHeight(24);
        table.getTableHeader().setFont(table.getTableHeader().getFont().deriveFont(Font.BOLD));
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(180);

        JLabel footer = new JLabel("  Dữ liệu nhận qua TCP, mỗi agent 2 giây một bản tin");
        footer.setBorder(javax.swing.BorderFactory.createEmptyBorder(6, 6, 6, 6));

        setLayout(new BorderLayout());
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(footer, BorderLayout.SOUTH);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(760, 320);
        setLocationRelativeTo(null);
    }

    /**
     * Cập nhật một dòng trong bảng.
     *
     * <p>Được gọi từ thread mạng, nên toàn bộ thao tác Swing phải chuyển sang EDT bằng
     * {@link SwingUtilities#invokeLater} — nếu sửa bảng trực tiếp từ thread khác,
     * Swing có thể ném lỗi hoặc hiển thị sai.
     */
    public void updateMetric(Metric metric) {
        SwingUtilities.invokeLater(() -> applyMetric(metric));
    }

    private void applyMetric(Metric metric) {
        String timestamp = TIME_FORMAT.format(Instant.ofEpochMilli(metric.getTs()));
        Object[] values = {
            metric.getAgentId(),
            String.format(Locale.ROOT, "%.1f", metric.getCpu()),
            String.format(Locale.ROOT, "%.1f", metric.getRam()),
            metric.getConn(),
            timestamp
        };
        Integer row = rowByAgent.get(metric.getAgentId());
        if (row == null) {
            rowByAgent.put(metric.getAgentId(), model.getRowCount());
            model.addRow(values);
        } else {
            for (int column = 0; column < values.length; column++) {
                model.setValueAt(values[column], row, column);
            }
        }
    }

    // TODO(tv3): thêm cột Trạng thái (Online/Offline), tô màu dòng theo trạng thái và
    // ngưỡng CPU/RAM, hiển thị cảnh báo khi vượt ngưỡng, vẽ biểu đồ CPU/RAM bằng
    // Graphics2D, và chỉnh kích thước cho màn 1366x768.
}
