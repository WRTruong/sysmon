package vn.edu.sysmon.protocol;

import java.util.Locale;
import java.util.Objects;

/**
 * Một bản tin chỉ số sức khỏe của agent.
 *
 * <p>Định dạng trên đường truyền là JSON một dòng (xem PROTOCOL.md):
 * {@code {"agentId":"may-A","cpu":37.5,"ram":62.1,"conn":8,"ts":1732345678901}}
 *
 * <p>Không dùng thư viện JSON ngoài: đề chỉ cho phép duy nhất driver JDBC, nên việc
 * đọc/ghi JSON được viết tay ngay trong lớp này. Bản tin chỉ có 5 trường cố định nên
 * cách làm này đủ dùng và không phụ thuộc thêm gì.
 */
public final class Metric {

    private final String agentId;
    private final double cpu;
    private final double ram;
    private final int conn;
    private final long ts;

    /**
     * @param agentId tên agent, không được rỗng
     * @param cpu     phần trăm CPU load của hệ thống, 0..100
     * @param ram     phần trăm RAM đã dùng của hệ thống, 0..100
     * @param conn    số kết nối TCP đang mở của agent tại thời điểm đo
     * @param ts      epoch milliseconds lúc đo
     */
    public Metric(String agentId, double cpu, double ram, int conn, long ts) {
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("agentId không được rỗng");
        }
        if (cpu < 0 || cpu > 100) {
            throw new IllegalArgumentException("cpu phải nằm trong 0..100, nhận được " + cpu);
        }
        if (ram < 0 || ram > 100) {
            throw new IllegalArgumentException("ram phải nằm trong 0..100, nhận được " + ram);
        }
        if (conn < 0) {
            throw new IllegalArgumentException("conn không được âm, nhận được " + conn);
        }
        if (ts <= 0) {
            throw new IllegalArgumentException("ts phải là epoch milliseconds dương, nhận được " + ts);
        }
        this.agentId = agentId;
        this.cpu = cpu;
        this.ram = ram;
        this.conn = conn;
        this.ts = ts;
    }

    public String getAgentId() {
        return agentId;
    }

    public double getCpu() {
        return cpu;
    }

    public double getRam() {
        return ram;
    }

    public int getConn() {
        return conn;
    }

    public long getTs() {
        return ts;
    }

    /**
     * Chuyển bản tin thành ĐÚNG MỘT dòng JSON, đã kèm ký tự '\n' ở cuối đúng như
     * yêu cầu của giao thức. Ghi thẳng chuỗi này ra socket là xong.
     */
    public String toJson() {
        return "{\"agentId\":\"" + escape(agentId) + "\""
                + ",\"cpu\":" + oneDecimal(cpu)
                + ",\"ram\":" + oneDecimal(ram)
                + ",\"conn\":" + conn
                + ",\"ts\":" + ts
                + "}\n";
    }

    /**
     * Phân tích một dòng JSON thành {@link Metric}. Chấp nhận chuỗi có hoặc không có
     * '\n' ở cuối (vì BufferedReader.readLine() đã bỏ ký tự xuống dòng).
     *
     * @throws IllegalArgumentException khi bản tin rỗng, thiếu trường hoặc sai định dạng
     */
    public static Metric fromJson(String line) {
        if (line == null) {
            throw new IllegalArgumentException("Bản tin là null");
        }
        String json = line.trim();
        if (json.isEmpty()) {
            throw new IllegalArgumentException("Bản tin rỗng");
        }
        if (json.charAt(0) != '{' || json.charAt(json.length() - 1) != '}') {
            throw new IllegalArgumentException("Bản tin không phải một object JSON một dòng: " + json);
        }
        String agentId = readString(json, "agentId");
        double cpu = readDouble(json, "cpu");
        double ram = readDouble(json, "ram");
        int conn = readInt(json, "conn");
        long ts = readLong(json, "ts");
        return new Metric(agentId, cpu, ram, conn, ts);
    }

    // ------------------------------------------------------------------
    // Ghi JSON
    // ------------------------------------------------------------------

    /** Luôn dùng Locale.ROOT để dấu thập phân là '.', không phụ thuộc cấu hình máy. */
    private static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /** Thoát các ký tự đặc biệt của JSON trong chuỗi agentId. */
    private static String escape(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Đọc JSON
    // ------------------------------------------------------------------

    /** Lấy phần giá trị thô (chưa ép kiểu) của một khóa trong object JSON. */
    private static String rawValue(String json, String key) {
        String needle = "\"" + key + "\":";
        int keyIndex = json.indexOf(needle);
        if (keyIndex < 0) {
            throw new IllegalArgumentException("Thiếu trường \"" + key + "\" trong bản tin: " + json);
        }
        int valueStart = keyIndex + needle.length();
        if (valueStart < json.length() && json.charAt(valueStart) == '"') {
            // Duyệt tới dấu nháy đóng, bỏ qua cặp thoát (\" \\) để dấu nháy nằm
            // trong chuỗi không bị hiểu nhầm là điểm kết thúc.
            int valueEnd = valueStart + 1;
            while (valueEnd < json.length() && json.charAt(valueEnd) != '"') {
                valueEnd += json.charAt(valueEnd) == '\\' ? 2 : 1;
            }
            if (valueEnd >= json.length()) {
                throw new IllegalArgumentException("Chuỗi \"" + key + "\" không có dấu nháy đóng: " + json);
            }
            return json.substring(valueStart + 1, valueEnd);
        }
        int valueEnd = valueStart;
        while (valueEnd < json.length() && json.charAt(valueEnd) != ',' && json.charAt(valueEnd) != '}') {
            valueEnd++;
        }
        return json.substring(valueStart, valueEnd).trim();
    }

    /** Khôi phục chuỗi đã được {@link #escape(String)} thoát, duyệt một lượt. */
    private static String readString(String json, String key) {
        String raw = rawValue(json, key);
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '\\' || i + 1 == raw.length()) {
                sb.append(c);
                continue;
            }
            char escaped = raw.charAt(++i);
            sb.append(switch (escaped) {
                case 'n' -> '\n';
                case 'r' -> '\r';
                case 't' -> '\t';
                default -> escaped; // \" \\ và ký tự lạ: giữ nguyên ký tự sau dấu thoát
            });
        }
        return sb.toString();
    }

    private static double readDouble(String json, String key) {
        String raw = rawValue(json, key);
        try {
            return Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Trường \"" + key + "\" không phải số: " + raw);
        }
    }

    private static int readInt(String json, String key) {
        String raw = rawValue(json, key);
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Trường \"" + key + "\" không phải số nguyên: " + raw);
        }
    }

    private static long readLong(String json, String key) {
        String raw = rawValue(json, key);
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Trường \"" + key + "\" không phải số epoch ms: " + raw);
        }
    }

    // ------------------------------------------------------------------

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Metric metric)) {
            return false;
        }
        return Double.compare(cpu, metric.cpu) == 0
                && Double.compare(ram, metric.ram) == 0
                && conn == metric.conn
                && ts == metric.ts
                && agentId.equals(metric.agentId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(agentId, cpu, ram, conn, ts);
    }

    @Override
    public String toString() {
        return "Metric{" + agentId + ", cpu=" + oneDecimal(cpu) + ", ram=" + oneDecimal(ram)
                + ", conn=" + conn + ", ts=" + ts + '}';
    }
}
