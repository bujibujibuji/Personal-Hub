package com.backend;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/**
 * AI 拆解计划：把大目标交给 LLM 拆成可执行的子任务树。
 * 走 OpenAI 兼容的 chat/completions 接口（默认智谱），Key 只在服务端，不进前端；
 * 未配置 PERSONAL_HUB_AI_API_KEY 时功能提示未启用。
 */
@Service
public class AiBreakdownService {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestClient restClient;

    @Value("${personal-hub.ai.api-key:}")
    private String apiKey;

    @Value("${personal-hub.ai.base-url:https://open.bigmodel.cn/api/paas/v4}")
    private String baseUrl;

    @Value("${personal-hub.ai.model:glm-4-flash}")
    private String model;

    public AiBreakdownService() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        org.springframework.http.client.JdkClientHttpRequestFactory factory =
                new org.springframework.http.client.JdkClientHttpRequestFactory(httpClient);
        // LLM 生成拆解结果可能要几十秒，读超时放宽到 60 秒。
        factory.setReadTimeout(Duration.ofSeconds(60));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public record BreakdownNode(String title, List<String> children) {}

    /** 拆解一个计划目标，返回一层的子任务（每个可带一层更细的子任务）。 */
    public List<BreakdownNode> breakdown(String goal, List<String> existingChildren, String hint) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "AI 拆解未启用：请在服务器 .env 中配置 PERSONAL_HUB_AI_API_KEY 后重启后端。");
        }

        StringBuilder prompt = new StringBuilder();
        prompt.append("你是一位擅长任务拆解的规划助手，请把下面这个计划拆解成若干个可执行的子任务。\n");
        prompt.append("计划：").append(goal).append('\n');
        if (hint != null && !hint.isBlank()) {
            prompt.append("补充要求：").append(hint.trim()).append('\n');
        }
        if (existingChildren != null && !existingChildren.isEmpty()) {
            prompt.append("已有子任务（不要与它们重复）：")
                    .append(String.join("、", existingChildren)).append('\n');
        }
        prompt.append("要求：输出 3 到 6 个子任务，每个标题不超过 20 个字；每个子任务可以带 0 到 3 个更细的子任务。\n");
        prompt.append("只输出 JSON，不要输出解释或代码块标记，格式：")
                .append("{\"children\":[{\"title\":\"子任务标题\",\"children\":[\"更细的子任务\"]}]}");

        Map<String, Object> body = Map.of(
                "model", model,
                "temperature", 0.4,
                "messages", List.of(Map.of("role", "user", "content", prompt.toString())));

        Map<?, ?> response;
        try {
            response = restClient.post()
                    .uri(baseUrl + "/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + apiKey)
                    .body(body)
                    .retrieve()
                    .body(Map.class);
        } catch (Exception cause) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "AI 服务调用失败，请稍后再试。");
        }

        String content = extractContent(response);
        JsonNode root;
        try {
            root = objectMapper.readTree(extractJson(content));
        } catch (Exception cause) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "AI 返回的内容无法解析，请换个说法再试。");
        }

        List<BreakdownNode> result = new ArrayList<>();
        JsonNode children = root.path("children");
        if (children.isArray()) {
            for (JsonNode child : children) {
                String title = child.isTextual() ? child.asString() : child.path("title").asString("");
                title = title == null ? "" : title.trim();
                if (title.isEmpty()) continue;
                List<String> subs = new ArrayList<>();
                JsonNode subChildren = child.path("children");
                if (subChildren.isArray()) {
                    for (JsonNode sub : subChildren) {
                        String subTitle = sub.isTextual() ? sub.asString() : sub.path("title").asString("");
                        subTitle = subTitle == null ? "" : subTitle.trim();
                        if (!subTitle.isEmpty()) subs.add(subTitle);
                    }
                }
                result.add(new BreakdownNode(title, subs));
            }
        }
        if (result.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "AI 没有给出有效的拆解结果，请换个说法再试。");
        }
        return result;
    }

    /** 从 chat/completions 响应里取 choices[0].message.content。 */
    private String extractContent(Map<?, ?> response) {
        if (response == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "AI 服务返回为空，请稍后再试。");
        }
        Object choices = response.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> first) {
            Object message = first.get("message");
            if (message instanceof Map<?, ?> messageMap && messageMap.get("content") instanceof String text) {
                return text;
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "AI 服务返回格式异常，请稍后再试。");
    }

    /** 模型偶尔会用 ```json 包裹，只截取第一个 { 到最后一个 } 之间的内容。 */
    private String extractJson(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "AI 返回的内容无法解析，请换个说法再试。");
        }
        return text.substring(start, end + 1);
    }
}
