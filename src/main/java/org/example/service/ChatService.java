package org.example.service;

import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import org.example.agent.tool.DateTimeTools;
import org.example.agent.tool.InternalDocsTools;
import org.example.agent.tool.QueryLogsTools;
import org.example.agent.tool.QueryMetricsTools;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class ChatService {

    private static final Logger logger = LoggerFactory.getLogger(ChatService.class);

    // 注入我们在【阶段三】写的四个工具，确保它们被 Spring 管理
    @Autowired
    private InternalDocsTools internalDocsTools;
    @Autowired
    private DateTimeTools dateTimeTools;
    @Autowired
    private QueryMetricsTools queryMetricsTools;
    @Autowired
    private QueryLogsTools queryLogsTools;

    // 注入 Spring AI 自动扫描到的所有 @Tool 工具回调
    @Autowired
    private ToolCallbackProvider tools;

    @Value("${spring.ai.dashscope.api-key}")
    private String dashScopeApiKey;

    /**
     * 创建 DashScope API 实例（底层的连接对象）
     */
    public DashScopeApi createDashScopeApi() {
        return DashScopeApi.builder()
                .apiKey(dashScopeApiKey)
                .build();
    }

    /**
     * 创建聊天模型（Agent 的大脑皮层）
     * 默认使用 qwen-max (通义千问-Max)，温度 0.7（稍微有点创造力但不过分）
     */
    public DashScopeChatModel createStandardChatModel(DashScopeApi dashScopeApi) {
        return DashScopeChatModel.builder()
                .dashScopeApi(dashScopeApi)
                .defaultOptions(DashScopeChatOptions.builder()
                        .withModel("qwen-max")
                        .withTemperature(0.7)
                        .withMaxToken(2000)
                        .build())
                .build();
    }

    /**
     * 构建系统提示词（System Prompt）
     * 这里不仅定义了人设，还将“历史聊天记录”拼接进去，实现多轮对话记忆。
     */
    public String buildSystemPrompt(List<Map<String, String>> history) {
        StringBuilder sb = new StringBuilder();

        // 1. 定义人设和工具使用指南
        sb.append("你是一个专业的智能助手，拥有以下能力：\n");
        sb.append("1. 获取当前时间 (getCurrentDateTime)\n");
        sb.append("2. 查询公司内部知识库/文档 (queryInternalDocs)\n");
        sb.append("3. 查询 Prometheus 监控告警 (queryPrometheusAlerts)\n");
        sb.append("4. 查询云服务器日志 (getAvailableLogTopics, queryLogs)\n");
        sb.append("请根据用户问题，自动判断是否需要调用工具。如果需要查日志，请先获取可用主题。\n\n");

        // 2. 拼接历史对话（短期记忆）
        if (!history.isEmpty()) {
            sb.append("--- 对话历史 ---\n");
            for (Map<String, String> msg : history) {
                String role = msg.get("role"); // "user" or "assistant"
                String content = msg.get("content");
                if ("user".equals(role)) {
                    sb.append("用户: ").append(content).append("\n");
                } else if ("assistant".equals(role)) {
                    sb.append("助手: ").append(content).append("\n");
                }
            }
            sb.append("--- 历史结束，请回答新问题 ---\n\n");
        }

        return sb.toString();
    }

    /**
     * 【修复核心一】：把我们写的 4 个 Java 工具类打包成数组
     */
    public Object[] buildMethodToolsArray() {
        return new Object[]{
                dateTimeTools,
                internalDocsTools,
                queryMetricsTools,
                queryLogsTools
        };
    }

    /**
     * 获取工具数组（给 Agent 注册用的）
     */
    public ToolCallback[] getToolCallbacks() {
        return tools.getToolCallbacks();
    }

    /**
     * 创建 ReactAgent（思考-行动 循环引擎）
     * 核心逻辑：Agent = 模型 + 提示词 + 工具列表
     */
    public ReactAgent createReactAgent(DashScopeChatModel chatModel, String systemPrompt) {
        return ReactAgent.builder()
                .name("intelligent_assistant")
                .model(chatModel)
                .systemPrompt(systemPrompt)
                .methodTools(buildMethodToolsArray())
                .tools(getToolCallbacks()) // 赋予工具能力
                .build();
    }

    /**
     * 简单的非流式对话执行
     */
    public String executeChat(ReactAgent agent, String question) throws GraphRunnerException {
        logger.info("执行 Agent 思考循环...");
        var response = agent.call(question); // 这一步会自动触发工具调用
        return response.getText();
    }

    // 打印一下当前有哪些工具可用（调试用）
    public void logAvailableTools() {
        logger.info("当前注册的工具列表:");
        for (ToolCallback tc : tools.getToolCallbacks()) {
            logger.info(">>> Tool: {}", tc.getToolDefinition().name());
        }
    }
}