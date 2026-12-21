package edu.gzit.campusbooklab.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.gzit.campusbooklab.entity.Device;
import edu.gzit.campusbooklab.entity.RepairOrder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 故障等级判断服务：
 * 1. 优先调用阿里百炼（通义千问）AI 大模型智能判断
 * 2. AI 不可用时自动降级为本地规则引擎
 * 3. 返回等级（P0/P1/P2/P3）+ 判断依据 + 建议措施
 */
@Slf4j
@Service
public class FaultLevelService {

    @Value("${repair.ai.enabled:true}")
    private boolean aiEnabled;

    @Value("${repair.ai.api-key:}")
    private String apiKey;

    @Value("${repair.ai.api-url:https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions}")
    private String apiUrl;

    @Value("${repair.ai.model:qwen-plus}")
    private String model;

    private final RestTemplate restTemplate = new RestTemplate();
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 安全关键词（命中直接 P0） */
    private static final List<String> SAFETY_KEYWORDS = Arrays.asList(
            "漏电", "冒烟", "火花", "起火", "过热", "异味", "焦糊", "漏水", "爆炸", "触电"
    );

    /** 完全失效关键词 */
    private static final List<String> FAILURE_KEYWORDS = Arrays.asList(
            "无法启动", "无法开机", "无显示", "无信号", "不工作", "瘫痪", "死机", "无法进入", "完全失效"
    );

    /** 核心功能异常关键词 */
    private static final List<String> CORE_FAULT_KEYWORDS = Arrays.asList(
            "报警", "异响", "误差大", "漂移", "卡顿", "不动作", "失灵", "异常", "故障", "报错"
    );

    /** 精密仪器分类 */
    private static final List<String> PRECISION_CATEGORIES = Arrays.asList(
            "光学仪器", "分析仪器", "精密仪器", "测量仪器"
    );

    /**
     * 判断故障等级（主入口）
     *
     * @param device     设备信息（可为 null）
     * @param faultDesc  故障描述
     * @param deviceCode 设备编号（手动输入时）
     * @return 等级判断结果
     */
    public FaultLevelResult judge(Device device, String faultDesc, String deviceCode) {
        log.info("[等级判断] 开始判断：device={}, deviceCode={}, faultDesc={}",
                device != null ? device.getDeviceName() : "null", deviceCode, faultDesc);

        // 1. 安全关键词扫描（最高优先级，直接 P0）
        if (containsAny(faultDesc, SAFETY_KEYWORDS)) {
            log.info("[等级判断] 命中安全关键词，判定 P0");
            return new FaultLevelResult("P0", "紧急", "检测到安全隐患关键词，需立即处理",
                    "立即断电，疏散周边人员，联系厂家售后", true);
        }

        // 2. 尝试 AI 判断
        if (aiEnabled && StringUtils.hasText(apiKey)) {
            try {
                FaultLevelResult aiResult = judgeByAi(device, faultDesc, deviceCode);
                if (aiResult != null) {
                    log.info("[AI等级判断] 设备={} 故障={} → {}", deviceCode, faultDesc, aiResult.getLevel());
                    return aiResult;
                }
            } catch (Exception e) {
                log.warn("[AI等级判断] AI 调用失败，降级为规则引擎：{}", e.getMessage());
            }
        }

        // 3. 本地规则引擎兜底
        return judgeByRules(device, faultDesc, deviceCode);
    }

    /**
     * AI 大模型判断（阿里百炼/通义千问）
     */
    private FaultLevelResult judgeByAi(Device device, String faultDesc, String deviceCode) {
        String deviceInfo = device != null
                ? String.format("设备名称：%s，分类：%s，位置：%s", device.getDeviceName(), device.getCategory(), device.getLocation())
                : String.format("设备编号：%s（未入台账）", deviceCode);

        String prompt = String.format(
                "你是实验室设备维修专家。请根据以下信息判断故障等级：\n\n" +
                        "%s\n" +
                        "故障描述：%s\n\n" +
                        "等级标准：\n" +
                        "- P0 紧急：安全隐患（漏电/冒烟/火花/过热/异味/漏水）或设备完全瘫痪\n" +
                        "- P1 高：核心功能失效（无法启动/无信号/报警/异响），影响关键实验\n" +
                        "- P2 中：部分功能异常（通道异常/档位失灵/噪音大），可勉强使用\n" +
                        "- P3 低：轻微问题（外观瑕疵/偶尔卡顿），不影响正常使用\n\n" +
                        "请直接返回 JSON 格式（不要其他内容）：\n" +
                        "{\"level\":\"P0/P1/P2/P3\",\"levelName\":\"紧急/高/中/低\",\"reason\":\"判断依据\",\"suggestion\":\"建议措施\"}",
                deviceInfo, faultDesc
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(apiKey);

        Map<String, Object> message = new HashMap<>();
        message.put("role", "user");
        message.put("content", prompt);

        Map<String, Object> body = new HashMap<>();
        body.put("model", model);
        body.put("messages", List.of(message));
        body.put("temperature", 0.1);

        HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);

        try {
            String response = restTemplate.postForObject(apiUrl, request, String.class);
            JsonNode root = objectMapper.readTree(response);
            String content = root.path("choices").get(0).path("message").path("content").asText();

            // 解析 AI 返回的 JSON
            content = content.replaceAll("```json", "").replaceAll("```", "").trim();
            JsonNode result = objectMapper.readTree(content);

            String level = result.path("level").asText("P2");
            String levelName = result.path("levelName").asText("中");
            String reason = result.path("reason").asText("AI 智能判断");
            String suggestion = result.path("suggestion").asText("及时安排维修");

            return new FaultLevelResult(level, levelName, reason, suggestion, false);
        } catch (Exception e) {
            log.error("[AI等级判断] 解析 AI 响应失败", e);
            return null;
        }
    }

    /**
     * 本地规则引擎（AI 不可用时兜底）
     */
    private FaultLevelResult judgeByRules(Device device, String faultDesc, String deviceCode) {
        String level = "P3";
        String levelName = "低";
        String reason = "轻微问题，不影响正常使用";
        String suggestion = "72小时内安排检修";

        log.info("[规则引擎] 开始规则判断，faultDesc={}", faultDesc);

        // 完全失效
        if (containsAny(faultDesc, FAILURE_KEYWORDS)) {
            level = "P1";
            levelName = "高";
            reason = "设备核心功能失效，无法正常使用";
            suggestion = "2小时内响应，优先安排维修";
            log.info("[规则引擎] 命中完全失效关键词，判定 P1");
        }
        // 核心功能异常
        else if (containsAny(faultDesc, CORE_FAULT_KEYWORDS)) {
            level = "P2";
            levelName = "中";
            reason = "设备部分功能异常，可勉强使用";
            suggestion = "24小时内安排检修";
            log.info("[规则引擎] 命中核心功能异常关键词，判定 P2");
        } else {
            log.info("[规则引擎] 未命中关键词，默认 P3");
        }

        // 设备重要度修正
        if (device != null && PRECISION_CATEGORIES.contains(device.getCategory())) {
            if ("P1".equals(level)) {
                level = "P0";
                levelName = "紧急";
                reason = "精密仪器核心功能失效，影响关键实验";
                suggestion = "立即处理，联系厂家售后";
            }
        }

        log.info("[规则引擎] 设备={} 故障={} → {}", deviceCode, faultDesc, level);
        return new FaultLevelResult(level, levelName, reason, suggestion, false);
    }

    /** 检查文本是否包含任一关键词 */
    private boolean containsAny(String text, List<String> keywords) {
        if (!StringUtils.hasText(text)) {
            return false;
        }
        String lower = text.toLowerCase();
        return keywords.stream().anyMatch(lower::contains);
    }

    /** 等级判断结果 */
    public static class FaultLevelResult {
        private String level;
        private String levelName;
        private String reason;
        private String suggestion;
        private boolean safetyWarning;

        public FaultLevelResult(String level, String levelName, String reason, String suggestion, boolean safetyWarning) {
            this.level = level;
            this.levelName = levelName;
            this.reason = reason;
            this.suggestion = suggestion;
            this.safetyWarning = safetyWarning;
        }

        // Getters
        public String getLevel() { return level; }
        public String getLevelName() { return levelName; }
        public String getReason() { return reason; }
        public String getSuggestion() { return suggestion; }
        public boolean isSafetyWarning() { return safetyWarning; }
    }
}
