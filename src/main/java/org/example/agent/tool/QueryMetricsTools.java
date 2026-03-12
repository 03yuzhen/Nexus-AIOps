package org.example.agent.tool;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 运维工具类
 */

@Component
public class QueryMetricsTools {

    private static final Logger logger = LoggerFactory.getLogger(QueryMetricsTools.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${prometheus.mock-enabled:true}")
    private boolean mockEnabled;

    @Tool(description = "Query active alerts from Prometheus monitoring system. " +
            "Returns a list of firing alerts with their severity, instance, and duration.")
    public String queryPrometheusAlerts() {
        logger.info("工具调用: 查询 Prometheus 告警, Mock模式: {}", mockEnabled);

        try {
            List<SimplifiedAlert> alerts = new ArrayList<>();
            if (mockEnabled) {
                // === 造假数据开始：模拟服务器出问题了 ===
                SimplifiedAlert cpuAlert = new SimplifiedAlert();
                cpuAlert.setAlertName("HighCPUUsage");
                cpuAlert.setDescription("服务 payment-service CPU 使用率超过 92%");
                cpuAlert.setState("firing");
                cpuAlert.setDuration("25m");
                alerts.add(cpuAlert);

                SimplifiedAlert memAlert = new SimplifiedAlert();
                memAlert.setAlertName("HighMemoryUsage");
                memAlert.setDescription("服务 order-service 内存溢出风险，堆内存使用率 91%");
                memAlert.setState("firing");
                memAlert.setDuration("15m");
                alerts.add(memAlert);
            } else {
                return "{\"error\": \"Real Prometheus connection not configured for this demo.\"}";
            }

            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(alerts);

        } catch (Exception e) {
            return "{\"error\": \"" + e.getMessage() + "\"}";
        }
    }

    @Data
    public static class SimplifiedAlert {
        @JsonProperty("alert_name") private String alertName;
        @JsonProperty("description") private String description;
        @JsonProperty("state") private String state;
        @JsonProperty("duration") private String duration;
    }
}
