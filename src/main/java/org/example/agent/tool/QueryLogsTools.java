package org.example.agent.tool;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class QueryLogsTools {

    private static final Logger logger = LoggerFactory.getLogger(QueryLogsTools.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${cls.mock-enabled:false}")
    private boolean mockEnabled;

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.of("Asia/Shanghai"));

    // 工具1：让 AI 知道有哪些日志主题可以查
    @Tool(description = "Get available log topics. Call this FIRST before querying logs.")
    public String getAvailableLogTopics() {
        return """
               {
                 "topics": ["system-metrics", "application-logs", "database-slow-query"],
                 "advice": "Use 'application-logs' for java errors."
               }
               """;
    }

    // 工具2：真正的查日志动作
    @Tool(description = "Query logs from Cloud Log Service (CLS). " +
            "Supports searching by keywords like 'ERROR', 'Exception', or specific service names.")
    public String queryLogs(
            @ToolParam(description = "Region (e.g., ap-guangzhou)") String region,
            @ToolParam(description = "Log Topic (e.g., application-logs)") String logTopic,
            @ToolParam(description = "Query keywords (Lucene syntax)") String query) {

        logger.info("工具调用: 查日志 topic={}, query={}", logTopic, query);

        if (!mockEnabled) {
            return "{\"error\": \"Real CLS connection not configured.\"}";
        }

        List<LogEntry> logs = new ArrayList<>();
        Instant now = Instant.now();
        String safeQuery = query == null ? "" : query.toLowerCase();

        // === 造假数据：根据 AI 查什么，我们就给它喂什么 ===

        // 如果它查 CPU 或 System
        if (safeQuery.contains("cpu") || "system-metrics".equals(logTopic)) {
            logs.add(new LogEntry(FORMATTER.format(now.minus(2, ChronoUnit.MINUTES)), "WARN",
                    "CPU usage > 90%, top process: java (PID 12345)"));
        }

        // 如果它查 Error 或 应用日志
        if (safeQuery.contains("error") || safeQuery.contains("exception") || "application-logs".equals(logTopic)) {
            logs.add(new LogEntry(FORMATTER.format(now.minus(5, ChronoUnit.MINUTES)), "ERROR",
                    "java.sql.SQLException: Connection pool exhausted at OrderService.java:56"));
            logs.add(new LogEntry(FORMATTER.format(now.minus(10, ChronoUnit.MINUTES)), "FATAL",
                    "java.lang.OutOfMemoryError: Java heap space"));
        }

        // 如果没查到，给条通用日志
        if (logs.isEmpty()) {
            logs.add(new LogEntry(FORMATTER.format(now), "INFO", "Health check passed."));
        }

        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(logs);
        } catch (Exception e) {
            return "{}";
        }
    }

    @Data
    public static class LogEntry {
        @JsonProperty("timestamp") private String timestamp;
        @JsonProperty("level") private String level;
        @JsonProperty("message") private String message;

        public LogEntry(String timestamp, String level, String message) {
            this.timestamp = timestamp;
            this.level = level;
            this.message = message;
        }
    }
}