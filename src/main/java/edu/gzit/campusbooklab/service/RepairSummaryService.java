package edu.gzit.campusbooklab.service;

import com.fasterxml.jackson.databind.JsonNode;
import edu.gzit.campusbooklab.common.BizException;
import edu.gzit.campusbooklab.common.Roles;
import edu.gzit.campusbooklab.dto.RepairSummaryReq;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.RepairOrderMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 工程师端「维修记录自动总结」：
 * 1. 将工程师口述或零散记录的现场检修过程，整理为规范的维修记录草稿：rootCause / solution / parts
 * 2. 仅生成草稿并回填表单，由工程师确认、修改后自行提交（不会直接写入数据库）
 * 3. AI 不可用（未配置密钥或调用失败）时降级为本地规则拆分，仍可给出可用草稿
 */
@Slf4j
@Service
public class RepairSummaryService {

    @Autowired
    private AiGatewayService aiGateway;
    @Autowired
    private RepairOrderMapper orderMapper;

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 带数量单位的配件：保险丝 2 个 / 电源线 1 根 */
    private static final Pattern PART_WITH_UNIT = Pattern.compile(
            "([\\u4e00-\\u9fa5A-Za-z][\\u4e00-\\u9fa5A-Za-z0-9\\-]{1,14}?)\\s*(\\d+)\\s*(个|根|只|条|套|块|张|片|支|卷|米|升|毫升)");
    /** 乘号形式的配件：保险丝×2 / 电源线 x1 */
    private static final Pattern PART_WITH_TIMES = Pattern.compile(
            "([\\u4e00-\\u9fa5A-Za-z][\\u4e00-\\u9fa5A-Za-z0-9\\-]{1,14})\\s*[×xX*]\\s*(\\d+)");

    private static final String[] ROOT_CAUSE_KEYS = {
            "根因", "原因", "导致", "因为", "由于", "烧断", "烧了", "烧坏", "损坏", "坏了", "老化",
            "松动", "磨损", "断线", "断裂", "堵塞", "漏液", "漏电", "失效", "卡住", "卡死", "脱落", "击穿", "短路"
    };

    /** 对外入口：整理维修记录草稿 */
    public Map<String, Object> summarize(User me, Long orderId, RepairSummaryReq req) {
        RepairOrder o = orderMapper.selectById(orderId);
        if (o == null) {
            throw new BizException("工单不存在");
        }
        if (!Roles.ADMIN.equals(me.getRole())) {
            if (!Roles.ENGINEER.equals(me.getRole()) || !me.getId().equals(o.getEngineerId())) {
                throw new BizException("仅该工单负责工程师可整理维修记录");
            }
        }
        String raw = req == null ? null : req.getText();
        if (!StringUtils.hasText(raw)) {
            throw new BizException("请先输入或口述维修过程");
        }
        String text = raw.trim();
        if (text.length() > 1500) {
            throw new BizException("内容过长，请精简到 1500 字以内");
        }

        Map<String, Object> draft = null;
        boolean aiOk = false;
        if (aiGateway.isAvailable()) {
            try {
                draft = summarizeByAi(o, text);
                if (draft != null) {
                    aiOk = true;
                }
            } catch (Exception e) {
                log.warn("[维修总结] AI 调用失败，降级为本地规则：{}", e.getMessage());
            }
        }
        if (!aiOk) {
            draft = summarizeByRules(text);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rootCause", draft.get("rootCause"));
        result.put("solution", draft.get("solution"));
        result.put("parts", draft.get("parts"));
        result.put("source", aiOk ? "AI" : "RULE");
        result.put("aiAvailable", aiGateway.isAvailable());
        result.put("note", aiOk ? "AI 已生成草稿，请核对修改后点击「采用草稿并填入表单」，确认无误再提交。"
                : "AI 服务暂不可用，当前为本地规则初步整理，请核对修改后再填入表单。");
        result.put("generatedAt", LocalDateTime.now().format(TIME_FMT));
        return result;
    }

    // ==================== AI 整理 ====================

    private Map<String, Object> summarizeByAi(RepairOrder o, String text) {
        String system = "你是高校实验室设备维修记录整理助手。工程师会口述或零散记录现场检修过程，"
                + "你需要把它整理成规范的维修记录草稿，包含三部分：rootCause（故障根因）、solution（维修方案与处理过程）、parts（更换配件及数量）。\n"
                + "要求：\n"
                + "1. 只基于工程师提供的信息整理，不编造品牌型号、检测数据或未提及的处理结果；\n"
                + "2. rootCause 用一句话概括根因（20~60 字），信息不足以完全确定时以「初步判断：」开头；\n"
                + "3. solution 按处理顺序分点描述，用「1. 」「2. 」换行分隔，保留关键操作、检测结果与修复后的测试状态；\n"
                + "4. parts 写明配件名称与数量（如「保险丝 ×1、电源线 ×1」），未提及更换配件时返回空字符串；\n"
                + "5. 使用简体中文，客观简洁，不要使用 **、# 等 Markdown 标记；\n"
                + "6. 只返回 JSON，不要任何额外文字或代码围栏：\n"
                + "{\"rootCause\":\"故障根因\",\"solution\":\"维修方案\",\"parts\":\"更换配件\"}";

        StringBuilder user = new StringBuilder();
        user.append("【工单信息】\n")
                .append("工单号：").append(o.getOrderNo()).append("\n")
                .append("设备：").append(o.getDeviceCode()).append(" · ").append(o.getDeviceName())
                .append("（分类：").append(o.getCategory() == null ? "未知" : o.getCategory()).append("）\n")
                .append("故障等级：").append(o.getPriority() == null ? "未定级" : o.getPriority()).append("\n")
                .append("故障描述：").append(o.getFaultDesc()).append("\n\n")
                .append("【工程师口述 / 零散记录】\n").append(text);

        String content = aiGateway.chatText(system, user.toString(), 0.2);
        JsonNode root = aiGateway.extractJson(content);
        if (root == null) {
            throw new IllegalStateException("AI 未返回合法 JSON");
        }
        String rootCause = clean(root.path("rootCause").asText(""));
        String solution = normalizeSolution(root.path("solution"));
        String parts = normalizePartsNode(root.path("parts"));
        if (!StringUtils.hasText(rootCause) || !StringUtils.hasText(solution)) {
            throw new IllegalStateException("AI 返回内容不完整");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rootCause", rootCause);
        m.put("solution", solution);
        m.put("parts", parts);
        return m;
    }

    /** 维修方案兼容字符串或字符串数组 */
    private String normalizeSolution(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        if (node.isArray()) {
            List<String> steps = new ArrayList<>();
            for (JsonNode n : node) {
                String s = clean(n.asText(""));
                if (StringUtils.hasText(s)) {
                    steps.add(s);
                }
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < steps.size(); i++) {
                if (i > 0) {
                    sb.append("\n");
                }
                sb.append(i + 1).append(". ").append(steps.get(i));
            }
            return sb.toString();
        }
        return clean(node.asText(""));
    }

    /** 配件兼容字符串或字符串数组 */
    private String normalizePartsNode(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        if (node.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode n : node) {
                String s = clean(n.asText(""));
                if (StringUtils.hasText(s)) {
                    parts.add(s);
                }
            }
            return String.join("、", parts);
        }
        return clean(node.asText(""));
    }

    // ==================== 本地规则降级 ====================

    private Map<String, Object> summarizeByRules(String text) {
        String cleanText = text.replace("**", "").replaceAll("^#{1,6}\\s*", "").trim();
        cleanText = cleanText.replaceAll("[\\r\\n]+", "；");

        List<String> clauses = new ArrayList<>();
        for (String p : cleanText.split("[，,。；;]+")) {
            String s = p.trim();
            if (s.length() >= 2) {
                clauses.add(s);
            }
        }
        if (clauses.isEmpty()) {
            clauses.add(cleanText);
        }

        // 1. 故障根因：优先取含原因关键词的分句，否则取第一句
        int causeIdx = -1;
        String rootCause = null;
        for (int i = 0; i < clauses.size(); i++) {
            String c = clauses.get(i);
            if (containsAny(c, ROOT_CAUSE_KEYS)) {
                String s = c.replaceFirst("^(故障)?(根因|原因)(是|为|：|:)?", "").trim();
                if (s.length() < 2) {
                    s = c;
                }
                if (s.startsWith("初步判断")) {
                    rootCause = s;
                } else {
                    rootCause = "初步判断：" + s;
                }
                causeIdx = i;
                break;
            }
        }
        if (!StringUtils.hasText(rootCause)) {
            String first = clauses.get(0);
            rootCause = "初步判断：" + (first.length() > 50 ? first.substring(0, 50) : first);
        }
        if (rootCause.length() > 90) {
            rootCause = rootCause.substring(0, 90);
        }

        // 2. 更换配件：提取「配件×数量」「配件 N 个」及「更换/换了 XXX」后的内容
        List<String> parts = new ArrayList<>();
        for (String c : clauses) {
            Matcher m1 = PART_WITH_TIMES.matcher(c);
            while (m1.find()) {
                addPart(parts, m1.group(1).trim() + " ×" + m1.group(2));
            }
            Matcher m2 = PART_WITH_UNIT.matcher(c);
            while (m2.find()) {
                addPart(parts, m2.group(1).trim() + " ×" + m2.group(2));
            }
            if (containsAny(c, "更换", "换了", "替换", "新换", "换新")) {
                String s = c.replaceFirst(".*?(更换|换了|替换|新换|换新)(了|成|为)?", "").trim();
                // 去掉「后重新上电测试正常」这类后续动作
                s = s.split("(后|然后|接着|再|重新)")[0].trim();
                s = s.replaceFirst("^[0-9A-Za-z\\-]+\\s*(?=[\\u4e00-\\u9fa5]{2,})", "").trim();
                if (s.length() >= 2 && s.length() <= 24) {
                    addPart(parts, s);
                }
            }
        }

        // 3. 维修方案：按分句顺序整理为步骤（去掉纯原因分句，若只剩一条则不加编号）
        List<String> steps = new ArrayList<>();
        for (int i = 0; i < clauses.size(); i++) {
            if (i == causeIdx && clauses.size() > 2) {
                continue;
            }
            String c = clauses.get(i);
            if (containsAny(c, "你好", "您好", "谢谢")) {
                continue;
            }
            steps.add(c);
        }
        if (steps.isEmpty()) {
            steps.addAll(clauses);
        }
        StringBuilder solution = new StringBuilder();
        if (steps.size() == 1) {
            solution.append(steps.get(0));
        } else {
            for (int i = 0; i < steps.size(); i++) {
                if (i > 0) {
                    solution.append("\n");
                }
                solution.append(i + 1).append(". ").append(steps.get(i));
            }
        }
        if (solution.length() > 400) {
            solution.setLength(400);
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rootCause", rootCause);
        m.put("solution", solution.toString());
        m.put("parts", String.join("、", parts));
        return m;
    }

    // ==================== 工具方法 ====================

    private void addPart(List<String> parts, String p) {
        if (!StringUtils.hasText(p) || p.length() < 2) {
            return;
        }
        for (String existing : parts) {
            if (existing.equals(p) || existing.contains(p) || p.contains(existing)) {
                return;
            }
        }
        parts.add(p);
    }

    private boolean containsAny(String text, String... keys) {
        if (!StringUtils.hasText(text)) {
            return false;
        }
        for (String k : keys) {
            if (text.contains(k)) {
                return true;
            }
        }
        return false;
    }

    private String clean(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("**", "").replaceAll("^#{1,6}\\s*", "").trim();
    }
}
