package edu.gzit.campusbooklab.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 网关：统一封装阿里百炼（通义千问 OpenAI 兼容接口）调用。
 * 1. 供管理端「运营助手」做工具调用（function calling），供工程师端「维修方案推荐」做文本生成
 * 2. 统一超时（连接 5s / 读取 45s）、异常抛出，由业务层决定降级
 * 3. 未配置密钥（REPAIR_AI_API_KEY）时 isAvailable()=false，业务自动走本地规则
 */
@Slf4j
@Service
public class AiGatewayService {

    @Value("${repair.ai.enabled:true}")
    private boolean aiEnabled;

    @Value("${repair.ai.api-key:}")
    private String apiKey;

    @Value("${repair.ai.api-url:https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions}")
    private String apiUrl;

    @Value("${repair.ai.model:qwen-plus}")
    private String model;

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AiGatewayService() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(45000);
        this.restTemplate = new RestTemplate(factory);
    }

    /** AI 是否可用（开关打开且配置了密钥） */
    public boolean isAvailable() {
        return aiEnabled && StringUtils.hasText(apiKey);
    }

    public String getModel() {
        return model;
    }

    /** 纯文本对话：system + user，返回模型文本内容 */
    public String chatText(String systemPrompt, String userPrompt, double temperature) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(textMessage("system", systemPrompt));
        messages.add(textMessage("user", userPrompt));
        JsonNode msg = chat(messages, null, temperature);
        return msg.path("content").asText("");
    }

    /**
     * 发起一次对话（支持工具调用）
     *
     * @param messages    完整消息列表（system / user / assistant / tool）
     * @param tools       工具定义（OpenAI tools 格式），可为 null
     * @param temperature 温度
     * @return choices[0].message 节点
     */
    public JsonNode chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools, double temperature) {
        Map<String, Object> body = new HashMap<>();
        body.put("model", model);
        body.put("messages", messages);
        body.put("temperature", temperature);
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(apiKey);
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);

        String response = restTemplate.postForObject(apiUrl, request, String.class);
        if (!StringUtils.hasText(response)) {
            throw new IllegalStateException("AI 返回为空");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(response);
        } catch (Exception e) {
            throw new IllegalStateException("AI 返回内容无法解析");
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.size() == 0) {
            String err = root.path("error").path("message").asText(shortText(response, 160));
            throw new IllegalStateException("AI 返回异常：" + err);
        }
        return choices.get(0).path("message");
    }

    /** 构造文本消息 */
    public Map<String, Object> textMessage(String role, String content) {
        Map<String, Object> m = new HashMap<>();
        m.put("role", role);
        m.put("content", content);
        return m;
    }

    /**
     * 从模型输出中提取 JSON 对象：
     * 去掉 ```json 围栏，截取第一个 { 到最后一个 } 之间的内容
     */
    public JsonNode extractJson(String content) {
        if (!StringUtils.hasText(content)) {
            return null;
        }
        String s = content.replace("```json", "").replace("```JSON", "").replace("```", "").trim();
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return objectMapper.readTree(s.substring(start, end + 1));
        } catch (Exception e) {
            log.warn("[AI网关] JSON 解析失败：{}", shortText(s, 120));
            return null;
        }
    }

    /** 截断过长文本（用于日志/异常信息） */
    public String shortText(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    /** 对象转 JSON 字符串（供工具结果回传） */
    public String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }
}
