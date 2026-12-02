package vn.edu.sysmon.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Đọc danh sách agent từ agents.txt.
 *
 * <p>Mỗi dòng: {@code tên ip cổng token}. Cột token có thể bỏ trống (agent không kiểm
 * tra token). Bỏ qua dòng trống và dòng bắt đầu bằng '#'.
 */
public final class Config {

    private Config() {
        // lớp tiện ích
    }

    /** Một dòng trong agents.txt. */
    public record AgentEntry(String name, String host, int port, String token) {

        public boolean hasToken() {
            return token != null && !token.isBlank();
        }

        @Override
        public String toString() {
            return name + " (" + host + ":" + port + (hasToken() ? ", có token" : ", không token") + ")";
        }
    }

    /**
     * Đọc toàn bộ agents.txt.
     *
     * @throws IOException khi file không tồn tại, không đọc được hoặc một dòng sai định dạng
     */
    public static List<AgentEntry> loadAgents(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new IOException("Không tìm thấy file danh sách agent: " + file.toAbsolutePath());
        }
        List<AgentEntry> agents = new ArrayList<>();
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        int lineNumber = 0;
        for (String raw : lines) {
            lineNumber++;
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            agents.add(parseLine(line, lineNumber));
        }
        return agents;
    }

    private static AgentEntry parseLine(String line, int lineNumber) throws IOException {
        // Tách theo khoảng trắng. Quy ước: tên agent và token không chứa khoảng trắng.
        String[] parts = line.split("\\s+");
        if (parts.length < 3) {
            throw new IOException("agents.txt dòng " + lineNumber
                    + ": cần ít nhất 3 cột 'tên ip cổng', nhận được: " + line);
        }
        String name = parts[0];
        String host = parts[1];
        int port;
        try {
            port = Integer.parseInt(parts[2]);
        } catch (NumberFormatException e) {
            throw new IOException("agents.txt dòng " + lineNumber
                    + ": cổng không hợp lệ ('" + parts[2] + "')");
        }
        if (port < 1 || port > 65535) {
            throw new IOException("agents.txt dòng " + lineNumber
                    + ": cổng phải trong 1..65535, nhận được " + port);
        }
        if (parts.length > 4) {
            throw new IOException("agents.txt dòng " + lineNumber
                    + ": tối đa 4 cột 'tên ip cổng token', nhận được: " + line);
        }
        String token = parts.length == 4 ? parts[3] : "";
        return new AgentEntry(name, host, port, token);
    }
}
