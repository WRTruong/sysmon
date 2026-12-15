package vn.edu.sysmon.protocol;

/**
 * Hằng số dùng chung của giao thức SysMon.
 *
 * <p>Mọi giá trị mặc định đều nằm ở đây, không rải rác trong code và không hard-code
 * trong các lớp khác. Giá trị thực tế khi chạy lấy từ tham số dòng lệnh (agent) hoặc
 * từ agents.txt (monitor).
 */
public final class Protocol {

    private Protocol() {
        // lớp hằng số, không khởi tạo
    }

    /** Cổng TCP mặc định của agent khi không truyền --port. */
    public static final int DEFAULT_PORT = 9001;

    /** Chu kỳ agent đo và gửi bản tin chỉ số (2 giây theo đề). */
    public static final long SEND_INTERVAL_MS = 2000L;

    /**
     * Timeout khi monitor mở socket TCP tới agent. connect() sẽ ném
     * SocketTimeoutException thay vì treo vô hạn nếu agent không phản hồi.
     */
    public static final int CONNECT_TIMEOUT_MS = 5000;

    /**
     * Hạn chót tổng cho bước bắt tay HELLO ở phía agent, tính từ lúc nhận kết nối:
     * monitor không gửi xong dòng HELLO (hoặc không gửi gì) trong khoảng này thì agent
     * đóng socket để không giữ thread chờ mãi. Không phải timeout cho từng lần đọc.
     */
    public static final int HANDSHAKE_TIMEOUT_MS = 5000;

    /**
     * Timeout đọc của monitor. Chưa dùng để chuyển trạng thái OFFLINE trong giai đoạn
     * khung — phần đó là TODO của TV2.
     */
    public static final int READ_TIMEOUT_MS = 10000;

    /** Thời gian chờ trước khi thử kết nối lại agent (dùng cho phần reconnect TODO). */
    public static final long RECONNECT_DELAY_MS = 3000L;

    /** Tiền tố dòng bắt tay tầng ứng dụng: "HELLO <token>". */
    public static final String HELLO_COMMAND = "HELLO";

    /** Cổng UDP mặc định để agent gửi heartbeat. */
    public static final int DEFAULT_HEARTBEAT_PORT = 9009;

    /** Chu kỳ gửi heartbeat UDP. */
    public static final long HEARTBEAT_INTERVAL_MS = 2000L;

    /** Tên file danh sách agent mặc định của monitor. */
    public static final String DEFAULT_AGENTS_FILE = "agents.txt";

    /** Đường dẫn file cấu hình kết nối SQL Server. */
    public static final String DEFAULT_DB_CONFIG = "config/db.properties";

    /** Số bản tin gom vào một lô trước khi executeBatch() ở tầng lưu trữ. */
    public static final int DB_BATCH_SIZE = 20;
}
