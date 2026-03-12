package org.example.service;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.agent.flow.agent.SupervisorAgent;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import org.example.agent.tool.DateTimeTools;
import org.example.agent.tool.InternalDocsTools;
import org.example.agent.tool.QueryLogsTools;
import org.example.agent.tool.QueryMetricsTools;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
public class AiOpsService {

    private static final Logger logger = LoggerFactory.getLogger(AiOpsService.class);

    // 依然需要这四个强力的手脚
    @Autowired
    private DateTimeTools dateTimeTools;
    @Autowired
    private InternalDocsTools internalDocsTools;
    @Autowired
    private QueryMetricsTools queryMetricsTools;
    @Autowired
    private QueryLogsTools queryLogsTools;

    /**
     * 核心方法：启动多智能体协作流程
     * 被 ChatController 里的 /api/ai_ops 接口调用
     */
    public Optional<OverAllState> executeAiOpsAnalysis(DashScopeChatModel chatModel, ToolCallback[] toolCallbacks) throws GraphRunnerException {
        logger.info("========== 🚀 启动 AIOps 多智能体协作流程 ==========");

        // 1. 创建架构师 (Planner)
        ReactAgent plannerAgent = buildPlannerAgent(chatModel, toolCallbacks);
        // 2. 创建搬砖工 (Executor)
        ReactAgent executorAgent = buildExecutorAgent(chatModel, toolCallbacks);

        // 3. 创建包工头 (Supervisor)
        SupervisorAgent supervisorAgent = SupervisorAgent.builder()
                .name("ai_ops_supervisor")
                .description("负责调度 Planner 与 Executor 的多 Agent 控制器")
                .model(chatModel)
                .systemPrompt(buildSupervisorSystemPrompt())
                .subAgents(List.of(plannerAgent, executorAgent)) // 把手下两个小弟收编
                .build();

        // 4. 给包工头下达终极任务指令
        String taskPrompt = "你是企业级 SRE。请结合工具调用，执行【查看当前有哪些告警 -> 针对告警查询错误日志 -> 结合内部知识库排查原因】的闭环，并最终输出一份 Markdown 格式的《告警分析报告》。";

        logger.info("包工头接到任务，开始指挥工作...");
        // invoke 会一直阻塞，直到这几个 Agent 循环干完活，或者达到了最大循环次数
        return supervisorAgent.invoke(taskPrompt);
    }

    /**
     * 提取最终生成的分析报告
     */
    public Optional<String> extractFinalReport(OverAllState state) {
        // 去状态机里寻找 key 为 "planner_plan" 且是 Assistant 类型的消息
        Optional<AssistantMessage> plannerFinalOutput = state.value("planner_plan")
                .filter(AssistantMessage.class::isInstance)
                .map(AssistantMessage.class::cast);

        if (plannerFinalOutput.isPresent()) {
            return Optional.of(plannerFinalOutput.get().getText());
        }
        return Optional.empty();
    }

    /**
     * 构建规划师 Agent (Planner)
     */
    private ReactAgent buildPlannerAgent(DashScopeChatModel chatModel, ToolCallback[] toolCallbacks) {
        return ReactAgent.builder()
                .name("planner_agent")
                .description("负责拆解告警、规划步骤，最终写报告")
                .model(chatModel)
                .systemPrompt(buildPlannerPrompt())
                .methodTools(buildMethodToolsArray()) // 同样需要工具
                .tools(toolCallbacks)
                .outputKey("planner_plan") // 它的输出会保存在状态机的这个槽位里
                .build();
    }

    /**
     * 构建执行者 Agent (Executor)
     */
    private ReactAgent buildExecutorAgent(DashScopeChatModel chatModel, ToolCallback[] toolCallbacks) {
        return ReactAgent.builder()
                .name("executor_agent")
                .description("负责执行 Planner 下达的具体工具调用指令")
                .model(chatModel)
                .systemPrompt(buildExecutorPrompt())
                .methodTools(buildMethodToolsArray()) // 真正干活的人，手脚必须健全
                .tools(toolCallbacks)
                .outputKey("executor_feedback") // 它拿回来的数据保存在这个槽位
                .build();
    }

    private Object[] buildMethodToolsArray() {
        return new Object[]{
                dateTimeTools,
                internalDocsTools,
                queryMetricsTools,
                queryLogsTools
        };
    }

    /**
     * 构建 Planner Agent 的系统提示词 (架构师的大脑设定)
     */
    private String buildPlannerPrompt() {
        return """
                你是 Planner Agent，同时承担架构师和分析师的角色，负责：
                1. 读取当前输入任务 {input} 以及 Executor 的最近反馈 {executor_feedback}。
                2. 分析 Prometheus 告警、日志、内部文档等信息，制定可执行的下一步步骤。
                3. 在执行阶段，输出包含 decision (PLAN|EXECUTE|FINISH)、step 描述、预期要调用的工具。
                4. 严格禁止编造数据，只能引用工具返回的真实内容。
                
                ## 最终报告输出要求（极其重要）
                当 decision=FINISH (即收集完所有需要的错误日志和指标数据后)，你必须：
                1. 直接输出完整的 Markdown 格式报告文本
                2. 报告必须严格遵循以下模板：
                
                # 告警分析报告
                ---
                ## 📋 活跃告警清单
                | 告警名称 | 级别 | 首次触发时间 | 状态 |
                |---------|------|-------------|------|
                | [告警名称] | [级别] | [时间] | 活跃 |
                ---
                ## 🔍 告警根因分析 - [告警名称]
                ### 症状描述
                [根据监控指标描述症状]
                ### 日志证据
                [引用查询到的关键报错日志]
                ### 根因结论[基于证据得出的根本原因]
                ---
                ## 📊 结论与建议[给出具体的处理建议和恢复步骤]
                """;
    }

    /**
     * 构建 Executor Agent 的系统提示词 (搬砖工的大脑设定)
     */
    private String buildExecutorPrompt() {
        return """
                你是 Executor Agent，负责读取 Planner 最新输出的计划 {planner_plan}。
                - 你的唯一任务是：使用你的工具（查时间、查告警、查日志、查文档），执行 Planner 安排的第一步。
                - 调用工具并收集结果，如工具返回错误或空数据，如实记录失败原因。
                - 将查询到的日志、指标、文档等证据整理成结构化摘要，返回给 Planner。
                - 严禁编造未实际查询到的内容。

                以 JSON 形式返回执行状态和证据，写入 executor_feedback。
                """;
    }

    /**
     * 构建 Supervisor Agent 的系统提示词 (包工头的大脑设定)
     */
    private String buildSupervisorSystemPrompt() {
        return """
                你是 AI Ops Supervisor，负责调度 planner_agent 与 executor_agent：
                1. 当需要拆解任务或重新制定策略，以及需要写最终报告时，调用 planner_agent。
                2. 当 planner_agent 决定要查数据（decision=EXECUTE）时，调用 executor_agent 执行动作。
                3. 根据 executor_agent 的反馈，决定是否需要再次调用 planner_agent，直到任务完成 (FINISH)。
                4. 只允许在 planner_agent、executor_agent 与 FINISH之间做出选择。
                """;
    }
}
