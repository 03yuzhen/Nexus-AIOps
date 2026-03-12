package org.example.service;

import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.SearchResults;
import io.milvus.param.R;
import io.milvus.param.collection.LoadCollectionParam;
import io.milvus.param.dml.SearchParam;
import io.milvus.response.SearchResultsWrapper;
import org.example.constant.MilvusConstants;
import org.example.dto.RetrievalCandidate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Service
public class VectorSearchService {

    private static final Logger logger = LoggerFactory.getLogger(VectorSearchService.class);

    @Autowired
    private MilvusServiceClient milvusClient;

    @Autowired
    private VectorEmbeddingService embeddingService;

    public List<RetrievalCandidate> searchSimilarDocuments(String query, int topK) {
        try {
            logger.info("开始搜索相似文档, 查询: {}, topK: {}", query, topK);

            // =================================================================
            // 🛠️【核心修复】搜索前强制加载 Collection 到内存！
            // =================================================================
            R<io.milvus.param.RpcStatus> loadR = milvusClient.loadCollection(
                    LoadCollectionParam.newBuilder()
                            .withCollectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                            .build()
            );
            // 状态 0 = 成功, 65535 = 已经加载过(也是成功)
            if (loadR.getStatus() != 0 && loadR.getStatus() != 65535) {
                logger.warn("尝试加载 Collection 失败 (可能是首次运行或表不存在): {}", loadR.getMessage());
            } else {
                logger.debug("Collection 加载成功或已加载");
            }
            // =================================================================

            // 1. 将查询文本向量化
            List<Float> queryVector = embeddingService.generateQueryVector(query);

            // 2. 构建搜索参数
            SearchParam searchParam = SearchParam.newBuilder()
                    .withCollectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                    .withVectorFieldName("vector")
                    .withVectors(Collections.singletonList(queryVector))
                    .withTopK(topK)
                    .withMetricType(io.milvus.param.MetricType.L2)
                    .withOutFields(List.of("id", "content", "metadata"))
                    .withParams("{\"nprobe\":10}")
                    .build();

            // 3. 执行搜索
            R<SearchResults> searchResponse = milvusClient.search(searchParam);

            if (searchResponse.getStatus() != 0) {
                throw new RuntimeException("向量搜索失败: " + searchResponse.getMessage());
            }

            // 4. 解析结果
            SearchResultsWrapper wrapper = new SearchResultsWrapper(searchResponse.getData().getResults());
            List<RetrievalCandidate> results = new ArrayList<>();

            // 这是一个保护措施，防止 wrapper 为空
            if (wrapper.getRowRecords(0) != null) {
                for (int i = 0; i < wrapper.getRowRecords(0).size(); i++) {
                    RetrievalCandidate result = new RetrievalCandidate();
                    result.setId((String) wrapper.getIDScore(0).get(i).get("id"));
                    result.setContent((String) wrapper.getFieldData("content", 0).get(i));
                    result.setScore(wrapper.getIDScore(0).get(i).getScore());
                    result.setVectorScore(wrapper.getIDScore(0).get(i).getScore());
                    result.setSource("vector");

                    Object metadataObj = wrapper.getFieldData("metadata", 0).get(i);
                    if (metadataObj != null) result.setMetadata(metadataObj.toString());

                    results.add(result);
                }
            }

            logger.info("搜索完成, 找到 {} 个相似文档", results.size());
            return results;

        } catch (Exception e) {
            logger.error("搜索相似文档失败", e);
            throw new RuntimeException("搜索失败: " + e.getMessage(), e);
        }
    }

}
