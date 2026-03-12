package org.example.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * DashScope API 配置
 * 用于配置超时时间等参数
 * 修复：使用最通用的 SimpleClientHttpRequestFactory，稳定且无报错
 */
@Configuration
public class DashScopeConfig {

    @Value("${spring.ai.dashscope.chat.options.timeout:180000}")
    private long timeout;

    /**
     * 配置 RestClient.Builder，设置超时时间
     * Spring AI 会自动使用这个 Bean
     */
    @Bean
    public RestClient.Builder restClientBuilder() {
        // 使用 Spring 官方最通用的 SimpleClientHttpRequestFactory
        // 它基于 JDK 原生 HttpURLConnection，稳定且支持所有超时设置
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();

        // 设置连接超时和读取超时
        // 注意：这里接受毫秒（int类型），所以我们将 long 强转为 int
        requestFactory.setConnectTimeout((int) timeout);
        requestFactory.setReadTimeout((int) timeout);

        // 创建 RestClient.Builder 并配置请求工厂
        return RestClient.builder()
                .requestFactory(requestFactory);
    }
}