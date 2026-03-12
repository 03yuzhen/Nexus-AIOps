package org.example.agent.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.dto.RetrievalCandidate;
import org.example.service.VectorSearchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class InternalDocsTools {

    private static final Logger logger = LoggerFactory.getLogger(InternalDocsTools.class);
    public static final String TOOL_QUERY_INTERNAL_DOCS = "queryInternalDocs";

    private final VectorSearchService vectorSearchService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${rag.top-k:3}")
    private int topK = 3;

    @Autowired
    public InternalDocsTools(VectorSearchService vectorSearchService) {
        this.vectorSearchService = vectorSearchService;
    }

    // description 写得越详细，AI 调用的准确率越高
    @Tool(description = "Search internal documentation and knowledge base. " +
            "Use this tool when you need to understand internal procedures, error codes, " +
            "or best practices that are specific to the company.")
    public String queryInternalDocs(
            @ToolParam(description = "The search query keywords") String query) {
        try {
            logger.info("工具调用: 正在检索内部文档: {}", query);
            List<RetrievalCandidate> searchResults =
                    vectorSearchService.searchSimilarDocuments(query, topK);

            if (searchResults.isEmpty()) {
                return "{\"status\": \"no_results\", \"message\": \"No relevant documents found.\"}";
            }
            return objectMapper.writeValueAsString(searchResults);
        } catch (Exception e) {
            logger.error("工具调用失败", e);
            return "{\"status\": \"error\", \"message\": \"" + e.getMessage() + "\"}";
        }
    }
}
