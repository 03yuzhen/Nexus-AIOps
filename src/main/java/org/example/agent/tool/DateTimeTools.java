package org.example.agent.tool;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
public class DateTimeTools {

    public static final String TOOL_GET_CURRENT_DATETIME = "getCurrentDateTime";

    // @Tool 注解极其重要！它告诉 Spring AI：“这是一个可以给大模型用的工具”
    // description 必须写清楚，大模型靠这个描述来决定要不要用它。
    @Tool(description = "Get the current date and time in the user's timezone. Useful when user asks about 'now', 'today' or relative time.")
    public String getCurrentDateTime() {
        return LocalDateTime.now().atZone(LocaleContextHolder.getTimeZone().toZoneId()).toString();
    }
}