package org.example.controller;

import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.alibaba.cloud.ai.graph.NodeOutput;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.streaming.OutputType;
import com.alibaba.cloud.ai.graph.streaming.StreamingOutput;
import lombok.Getter;
import lombok.Setter;
import org.example.service.ChatService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantLock;

@RestController
@RequestMapping("/api")
public class ChatController {

    private static final Logger logger = LoggerFactory.getLogger(ChatController.class);

    @Autowired
    private ChatService chatService;
    @Autowired
    private org.example.service.AiOpsService aiOpsService;

    @Autowired
    private ToolCallbackProvider tools;

    // 线程池，用于异步处理对话，不阻塞主线程
    private final ExecutorService executor = Executors.newCachedThreadPool();

    // 内存会话存储：SessionID -> SessionInfo
    private final Map<String, SessionInfo> sessions = new ConcurrentHashMap<>();

    // 历史消息最大保留对数（防止 Prompt 太长炸显存）
    private static final int MAX_WINDOW_SIZE = 6;

    /**
     * 核心接口：流式对话
     * 每次用户发请求，都会触发 Agent 的思考和工具调用
     */
    @PostMapping(value = "/chat_stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody ChatRequest request) {
        // 建立一个 SSE 连接，超时时间 5 分钟
        SseEmitter emitter = new SseEmitter(300000L);

        executor.execute(() -> {
            try {
                String sessionId = request.getId();
                String question = request.getQuestion();

                // 1. 获取会话历史
                SessionInfo session = getOrCreateSession(sessionId);
                List<Map<String, String>> history = session.getHistory();

                // 2. 初始化 Agent
                DashScopeApi api = chatService.createDashScopeApi();
                DashScopeChatModel model = chatService.createStandardChatModel(api);
                String systemPrompt = chatService.buildSystemPrompt(history);
                ReactAgent agent = chatService.createReactAgent(model, systemPrompt);

                chatService.logAvailableTools(); // 调试日志

                StringBuilder fullAnswer = new StringBuilder();

                // 3. 启动流式思考
                // agent.stream() 会返回一系列事件：思考中、调用工具中、输出字符中...
                Flux<NodeOutput> stream = agent.stream(question);

                stream.subscribe(
                        output -> {
                            try {
                                if (output instanceof StreamingOutput streamingOutput) {
                                    // 如果是大模型生成的文本块
                                    if (streamingOutput.getOutputType() == OutputType.AGENT_MODEL_STREAMING) {
                                        String chunk = streamingOutput.message().getText();
                                        fullAnswer.append(chunk);
                                        // 实时推给前端
                                        emitter.send(SseMessage.content(chunk));
                                    }
                                }
                            } catch (Exception e) {
                                logger.error("推流异常", e);
                            }
                        },
                        error -> {
                            logger.error("Agent 执行出错", error);
                            emitter.completeWithError(error);
                        },
                        () -> {
                            // 4. 对话结束，保存历史记录
                            // 防止 fullAnswer 为空
                            String finalAnswer = fullAnswer.toString();
                            if (finalAnswer.isEmpty()) {
                                finalAnswer = "（Agent 未返回任何内容）";
                            }

                            // 安全地保存历史记录
                            session.addMessage(question, finalAnswer);

                            try {
                                emitter.send(SseMessage.done());
                                emitter.complete();
                            } catch (IOException e) {
                                logger.error("关闭流异常", e);
                            }
                        }
                );

            } catch (Exception e) {
                logger.error("处理失败", e);
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }

    @PostMapping("/chat")
    public ResponseEntity<ApiResponse<ChatResponse>> chat(@RequestBody ChatRequest request) {
        try {
            String sessionId = request.getId();
            String question = request.getQuestion();

            // 1. 获取会话与历史
            SessionInfo session = getOrCreateSession(sessionId);
            List<Map<String, String>> history = session.getHistory();

            // 2. 准备 Agent
            DashScopeApi api = chatService.createDashScopeApi();
            DashScopeChatModel model = chatService.createStandardChatModel(api);
            String systemPrompt = chatService.buildSystemPrompt(history);
            ReactAgent agent = chatService.createReactAgent(model, systemPrompt);

            // 3. 执行对话 (同步等待结果)
            String answer = chatService.executeChat(agent, question);

            // 4. 保存历史
            session.addMessage(question, answer);

            return ResponseEntity.ok(ApiResponse.success(ChatResponse.success(answer)));

        } catch (Exception e) {
            logger.error("对话失败", e);
            return ResponseEntity.ok(ApiResponse.success(ChatResponse.error(e.getMessage())));
        }
    }

    /**
     * AI 智能运维接口（SSE 流式模式）- 自动分析告警并生成运维报告
     * 触发多智能体 (Supervisor -> Planner -> Executor) 协作流程
     */
    @PostMapping(value = "/ai_ops", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter aiOps() {
        SseEmitter emitter = new SseEmitter(600000L); // 10分钟超时（告警分析排查比较慢）

        executor.execute(() -> {
            try {
                logger.info("收到 AI 智能运维请求 - 启动多 Agent 协作流程");

                // 1. 准备环境 (使用比较严谨的参数配置)
                DashScopeApi dashScopeApi = chatService.createDashScopeApi();
                DashScopeChatModel chatModel = DashScopeChatModel.builder()
                        .dashScopeApi(dashScopeApi)
                        .defaultOptions(DashScopeChatOptions.builder()
                                .withModel("qwen-max")
                                .withTemperature(0.1) // 降低温度，让它写报告更严谨
                                .withMaxToken(8000)
                                .build())
                        .build();

                ToolCallback[] toolCallbacks = tools.getToolCallbacks();

                // 2. 发送初始消息 (告诉前端开始了)
                // 这里的 SseMessage.content 是我们在内部类里定义的静态方法
                emitter.send(SseMessage.content("🚀 正在启动 AI 运维专家团队...\n"));
                emitter.send(SseMessage.content("🔍 正在扫描 Prometheus 告警和 CLS 日志...\n"));

                // 3. 调用 AiOpsService 执行分析流程 (核心逻辑)
                // 这里调用的是你在【阶段五】写的 AiOpsService.executeAiOpsAnalysis
                Optional<com.alibaba.cloud.ai.graph.OverAllState> resultState = aiOpsService.executeAiOpsAnalysis(chatModel, toolCallbacks);

                if (resultState.isEmpty()) {
                    emitter.send(SseMessage.error("多 Agent 编排未获取到有效结果"));
                    emitter.complete();
                    return;
                }

                // 4. 提取最终报告
                OverAllState state = resultState.get();
                logger.info("AI Ops 编排完成，开始提取最终报告...");

                // 调用你在 AiOpsService 写好的 extractFinalReport 方法
                Optional<String> finalReportOptional = aiOpsService.extractFinalReport(state);

                if (finalReportOptional.isPresent()) {
                    String finalReportText = finalReportOptional.get();
                    logger.info("提取到最终报告，长度: {}", finalReportText.length());

                    // 发送分隔线
                    emitter.send(SseMessage.content("\n\n" + "=".repeat(30) + "\n"));

                    // 模拟打字机效果发送最终报告 (按字符切分发送)
                    int chunkSize = 20;
                    for (int i = 0; i < finalReportText.length(); i += chunkSize) {
                        int end = Math.min(i + chunkSize, finalReportText.length());
                        String chunk = finalReportText.substring(i, end);
                        emitter.send(SseMessage.content(chunk));
                        // 加上一点点延迟，让前端体验更好
                        try { Thread.sleep(50); } catch (InterruptedException e) {}
                    }

                    emitter.send(SseMessage.content("\n" + "=".repeat(30) + "\n\n"));
                } else {
                    emitter.send(SseMessage.content("⚠️ 流程已完成，但未能生成最终报告。"));
                }

                // 5. 结束会话
                emitter.send(SseMessage.done());
                emitter.complete();

            } catch (Exception e) {
                logger.error("AI Ops 流程失败", e);
                try {
                    emitter.send(SseMessage.error("流程执行失败: " + e.getMessage()));
                } catch (IOException ex) {
                    logger.error("发送错误消息失败", ex);
                }
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }

    // 辅助方法：清空历史
    @PostMapping("/chat/clear")
    public ResponseEntity<?> clearHistory(@RequestBody ChatRequest request) {
        sessions.remove(request.getId());
        return ResponseEntity.ok(ApiResponse.success("会话已重置"));
    }

    // 辅助方法：获取会话
    private SessionInfo getOrCreateSession(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) sessionId = "default";
        return sessions.computeIfAbsent(sessionId, SessionInfo::new);
    }

    // 内部类：会话信息（管理历史记录）
    private static class SessionInfo {
        private final String sessionId;
        private final List<Map<String, String>> messageHistory = new ArrayList<>();
        private final ReentrantLock lock = new ReentrantLock();

        public SessionInfo(String sessionId) { this.sessionId = sessionId; }

        public void addMessage(String q, String a) {
            lock.lock();
            try {
                // 1. 安全处理 null 值，防止 Map.of 报错
                String safeQuestion = (q == null) ? "" : q;
                String safeAnswer = (a == null) ? "" : a;

                // 2. 存入历史
                // 使用 HashMap 而不是 Map.of，因为 Map.of 对 null 非常敏感
                Map<String, String> userMsg = new HashMap<>();
                userMsg.put("role", "user");
                userMsg.put("content", safeQuestion);
                messageHistory.add(userMsg);

                Map<String, String> assistantMsg = new HashMap<>();
                assistantMsg.put("role", "assistant");
                assistantMsg.put("content", safeAnswer);
                messageHistory.add(assistantMsg);

                // 3. 保持窗口大小
                while (messageHistory.size() > MAX_WINDOW_SIZE * 2) {
                    if (!messageHistory.isEmpty()) messageHistory.remove(0);
                    if (!messageHistory.isEmpty()) messageHistory.remove(0);
                }
            } finally {
                lock.unlock();
            }
        }

        public List<Map<String, String>> getHistory() {
            lock.lock();
            try { return new ArrayList<>(messageHistory); } finally { lock.unlock(); }
        }
    }

    // DTO: 请求体
    @Setter @Getter
    public static class ChatRequest {
        // 告诉解析器：前端传 "Id" 或 "id" 都可以
        @com.fasterxml.jackson.annotation.JsonProperty(value = "Id")
        @com.fasterxml.jackson.annotation.JsonAlias({"id", "ID"})
        private String Id; // Session ID

        // 告诉解析器：前端传 "Question" 或 "question" 都可以
        @com.fasterxml.jackson.annotation.JsonProperty(value = "Question")
        @com.fasterxml.jackson.annotation.JsonAlias({"question", "QUESTION"})
        private String Question;
    }

    // DTO: SSE 消息体
    @Setter @Getter
    public static class SseMessage {
        private String type; // "content" or "done" or "error"
        private String data;

        public static SseMessage content(String d) {
            var m = new SseMessage(); m.type="content"; m.data=d; return m;
        }
        public static SseMessage done() {
            var m = new SseMessage(); m.type="done"; return m;
        }
        public static SseMessage error(String errorMessage) {
            var m = new SseMessage();
            m.type = "error";
            m.data = errorMessage;
            return m;
        }
    }

    @Setter @Getter
    public static class ApiResponse<T> {
        private int code;
        private String message;
        private T data;
        public static <T> ApiResponse<T> success(T d) {
            var r = new ApiResponse<T>(); r.code=200; r.message="success"; r.data=d; return r;
        }
    }

    // ⬇️ 记得把这个内部类 DTO 也加到 ChatController 类的最下面（和其他内部类放在一起）
    @Setter
    @Getter
    public static class ChatResponse {
        private boolean success;
        private String answer;
        private String errorMessage;

        public static ChatResponse success(String answer) {
            ChatResponse r = new ChatResponse();
            r.success = true;
            r.answer = answer;
            return r;
        }

        public static ChatResponse error(String msg) {
            ChatResponse r = new ChatResponse();
            r.success = false;
            r.errorMessage = msg;
            return r;
        }
    }
}