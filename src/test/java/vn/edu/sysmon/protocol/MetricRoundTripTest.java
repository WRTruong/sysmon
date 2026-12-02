package vn.edu.sysmon.protocol;

/**
 * Kiểm tra nhanh hai chiều Metric.toJson() / Metric.fromJson().
 *
 * <p>Đề yêu cầu chỉ một test nhỏ, không dùng thư viện test ngoài (JUnit sẽ là dependency
 * thứ hai, trái với ràng buộc của đồ án), nên test này là một lớp có main().
 *
 * <p>Chạy sau khi build:
 * <pre>
 * mvn -q package
 * java -cp target/classes;target/test-classes vn.edu.sysmon.protocol.MetricRoundTripTest
 * </pre>
 * (trên Linux/macOS dùng dấu ':' thay cho ';')
 */
public final class MetricRoundTripTest {

    private MetricRoundTripTest() {
    }

    public static void main(String[] args) {
        Metric original = new Metric("may-A", 37.5, 62.1, 8, 1732345678901L);

        String json = original.toJson().trim();
        System.out.println("JSON sinh ra : " + json);
        if (!json.equals("{\"agentId\":\"may-A\",\"cpu\":37.5,\"ram\":62.1,\"conn\":8,\"ts\":1732345678901}")) {
            fail("JSON không đúng định dạng mong đợi");
        }

        Metric parsed = Metric.fromJson(original.toJson());
        System.out.println("Bản tin đọc lại: " + parsed);
        if (!original.equals(parsed)) {
            fail("fromJson(toJson(m)) không khớp m");
        }

        // Đọc bản tin có thứ tự trường khác và khoảng trắng thừa
        Metric shuffled = Metric.fromJson(
                "  {\"ts\":1732345678901,\"conn\":8,\"ram\":62.1,\"agentId\":\"may-A\",\"cpu\":37.5}  ");
        if (!original.equals(shuffled)) {
            fail("fromJson phụ thuộc thứ tự trường");
        }

        // Tên có dấu nháy và dấu gạch chéo: toJson phải thoát, fromJson phải trả lại đúng
        Metric quoted = new Metric("may \"A\" \\ B", 1.0, 2.0, 3, 1234L);
        if (!quoted.equals(Metric.fromJson(quoted.toJson()))) {
            fail("fromJson không khôi phục đúng agentId có ký tự đặc biệt");
        }

        // Bản tin hỏng phải bị từ chối, không được trả về Metric sai
        expectIllegalArgument("{\"agentId\":\"may-A\",\"cpu\":37.5}");
        expectIllegalArgument("không phải json");
        expectIllegalArgument("{\"agentId\":\"may-A\",\"cpu\":120,\"ram\":10,\"conn\":1,\"ts\":1}");

        System.out.println("OK: toJson/fromJson khớp nhau, bản tin hỏng bị từ chối");
    }

    private static void expectIllegalArgument(String line) {
        try {
            Metric value = Metric.fromJson(line);
            fail("Phải ném IllegalArgumentException với: " + line + " nhưng nhận được " + value);
        } catch (IllegalArgumentException expected) {
            System.out.println("Từ chối đúng: " + expected.getMessage());
        }
    }

    private static void fail(String message) {
        System.err.println("THẤT BẠI: " + message);
        System.exit(1);
    }
}
