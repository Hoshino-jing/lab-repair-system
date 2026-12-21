package edu.gzit.campusbooklab.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import edu.gzit.campusbooklab.common.BizException;
import edu.gzit.campusbooklab.dto.ReporterChatReq;
import edu.gzit.campusbooklab.entity.Device;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.DeviceMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 报修端「对话式报修助手」：
 * 1. 多轮对话引导用户描述故障，识别台账设备/位置，整理为通顺的故障现象描述并返回可预填表单的草稿
 * 2. 复用 FaultLevelService 给出故障等级 + 判断依据 + 建议措施（与建单时口径一致）
 * 3. AI 不可用（未配置密钥或调用失败）时降级为本地规则解析，仍可完成设备识别、描述生成与追问
 */
@Slf4j
@Service
public class ReporterAssistantService {

    @Autowired
    private AiGatewayService aiGateway;
    @Autowired
    private DeviceMapper deviceMapper;
    @Autowired
    private FaultLevelService faultLevelService;

    /** 设备名称常见前缀（用于从口语里识别「示波器」「车床」等简称） */
    private static final String[] NAME_PREFIXES = {
            "激光", "气相", "数控", "立式", "数字", "图形", "高速", "老式", "服务器", "便携式", "台式", "电子", "精密"
    };

    /** 位置：实验楼A-301 / B203 等 */
    private static final Pattern LOCATION_PATTERN =
            Pattern.compile("(?:实验楼|实训楼|教学楼|综合楼)?\\s*([A-Za-z])\\s*-?\\s*(\\d{3,4})");
    /** 未入台账的设备编号 */
    private static final Pattern MANUAL_CODE_PATTERN =
            Pattern.compile("([A-Za-z]{2,3}\\s*-?\\s*\\d{4}\\s*-?\\s*\\d{3,4})");

    /** 故障现象关键词 → 规范化描述模板（按优先级排序，安全类在前） */
    private static final String[][] FAULT_RULES = {
            {"漏电", "设备出现漏电现象，接触外壳有麻手感，存在触电安全隐患。"},
            {"冒烟", "设备运行时出现冒烟现象，伴有焦糊异味，存在电气安全隐患。"},
            {"火花", "设备通电或运行时出现火花，存在电气安全隐患。"},
            {"起火", "设备出现起火现象，存在严重安全隐患。"},
            {"焦糊", "设备运行时散发焦糊异味，疑似内部元器件过热烧蚀。"},
            {"异味", "设备运行时散发异常异味，疑似内部元器件过热或烧蚀。"},
            {"触电", "设备外壳带电，存在触电安全隐患。"},
            {"无法开机", "设备按下电源开关后无任何反应，无法正常开机。"},
            {"开不了机", "设备按下电源开关后无任何反应，无法正常开机。"},
            {"无法启动", "设备接通电源后无法启动，无任何运行响应。"},
            {"启动不了", "设备接通电源后无法启动，无任何运行响应。"},
            {"不能启动", "设备接通电源后无法启动，无任何运行响应。"},
            {"没反应", "设备通电后无任何反应，无法正常开机运行。"},
            {"不开机", "设备按下电源开关后无任何反应，无法正常开机。"},
            {"黑屏", "设备通电后显示屏无显示（黑屏），无法观察运行状态。"},
            {"无显示", "设备通电后无任何显示，无法确认运行状态。"},
            {"无信号", "设备通电后无信号输出，无法正常使用。"},
            {"蓝屏", "设备运行中系统出现蓝屏死机，无法继续操作。"},
            {"死机", "设备运行中系统死机卡住，无法继续操作。"},
            {"无法进入系统", "设备开机后无法进入操作系统，停留在启动界面。"},
            {"反复重启", "设备运行过程中反复自动重启，无法稳定工作。"},
            {"重启", "设备运行过程中出现自动重启现象。"},
            {"报警", "设备运行时出现报警提示，无法继续正常使用。"},
            {"报错", "设备运行时出现报错信息，无法继续正常使用。"},
            {"故障代码", "设备运行时显示故障代码，无法继续正常使用。"},
            {"漏液", "设备运行过程中出现漏液现象，台面可见液体渗出。"},
            {"漏水", "设备运行过程中出现漏水现象。"},
            {"漏气", "设备运行过程中出现漏气现象，可闻到异常气味或听到漏气声。"},
            {"过热", "设备运行短时间内外壳发烫，温度明显异常升高。"},
            {"发烫", "设备运行短时间内外壳发烫，温度明显异常升高。"},
            {"温度高", "设备运行温度明显偏高，存在过热风险。"},
            {"异响", "设备运行过程中出现明显异常响声。"},
            {"噪音", "设备运行过程中噪音明显增大。"},
            {"声音大", "设备运行过程中声音明显异常增大。"},
            {"震动", "设备运行时出现明显震动。"},
            {"抖动", "设备运行时出现明显抖动。"},
            {"卡住", "设备运行过程中出现卡住现象，无法继续运转。"},
            {"卡死", "设备运行过程中出现卡死现象，无法继续运转。"},
            {"卡顿", "设备运行过程中动作卡顿、不顺畅。"},
            {"不动作", "设备执行机构无动作，无法完成正常操作。"},
            {"不转", "设备电机或主轴不转动，无法正常工作。"},
            {"不工作", "设备通电后不工作，无法正常使用。"},
            {"失灵", "设备按键或功能失灵，操作无响应。"},
            {"进样", "设备进样异常，无法正常进样分析。"},
            {"堵塞", "设备管路或进样通道出现堵塞，无法正常流通。"},
            {"数据不准", "设备测量数据不准确，结果偏差明显。"},
            {"漂移", "设备测量数据出现明显漂移，结果不稳定。"},
            {"误差", "设备测量结果误差偏大，无法满足实验要求。"},
            {"模糊", "设备成像画面模糊，无法清晰观察样品。"},
            {"无图像", "设备无法采集图像，画面无显示。"},
            {"不能联网", "设备无法连接网络，系统功能受限。"}
    };

    // ==================== 对外入口 ====================

    /** 助手状态（供前端展示 AI/规则模式） */
    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("available", aiGateway.isAvailable());
        m.put("model", aiGateway.getModel());
        return m;
    }

    /** 对话入口：一轮对话 → 回复 + 预填草稿 + 故障定级 */
    public Map<String, Object> chat(User reporter, ReporterChatReq req) {
        if (req == null || !StringUtils.hasText(req.getMessage())) {
            throw new BizException("请输入您想描述的故障情况");
        }
        String message = req.getMessage().trim();
        if (message.length() > 500) {
            throw new BizException("内容过长，请精简到 500 字以内");
        }
        List<Device> devices = deviceMapper.selectList(Wrappers.<Device>lambdaQuery().orderByAsc(Device::getId));
        Map<String, Object> draftIn = req.getDraft() == null ? new LinkedHashMap<>() : req.getDraft();

        // 1. 表单当前草稿（用户可能已手动选择/修改）
        Device draftDevice = resolveDraftDevice(draftIn, devices);
        String draftLocation = str(draftIn.get("location"));
        String draftFault = str(draftIn.get("faultDesc"));
        String draftManualCode = draftDevice == null ? str(draftIn.get("deviceCode")) : null;
        String draftManualName = draftDevice == null ? str(draftIn.get("deviceName")) : null;

        // 2. 本地规则解析（AI 模式下作为兜底与补充）
        Device ruleDevice = matchDevice(message, devices);
        if (ruleDevice == null) {
            ruleDevice = draftDevice;
        }
        String ruleLocation = extractLocation(message);
        if (ruleLocation == null) {
            ruleLocation = ruleDevice != null && StringUtils.hasText(ruleDevice.getLocation())
                    ? ruleDevice.getLocation() : draftLocation;
        }
        // 只说了位置没提设备：该位置若只有一台可报修设备则自动带出
        if (ruleDevice == null && ruleLocation != null) {
            List<Device> atLoc = new ArrayList<>();
            for (Device d : devices) {
                if ("NORMAL".equals(d.getStatus()) && ruleLocation.equals(d.getLocation())) {
                    atLoc.add(d);
                }
            }
            if (atLoc.size() == 1) {
                ruleDevice = atLoc.get(0);
            }
        }
        String ruleFault = buildFaultDesc(message);
        if (ruleFault == null) {
            // 用户只是在补充时间/影响等信息时，将补充内容并入已有描述
            ruleFault = appendFaultContext(draftFault, message);
        }
        if (ruleFault == null) {
            ruleFault = draftFault;
        }
        String ruleManualCode = draftManualCode;
        String ruleManualName = draftManualName;
        if (ruleDevice == null) {
            String code = extractManualCode(message);
            if (code != null) {
                Device hit = findByCode(code, devices);
                if (hit != null) {
                    ruleDevice = hit;
                    ruleManualCode = null;
                } else {
                    ruleManualCode = code;
                }
            }
        }

        // 3. AI 解析（可用时）
        boolean aiOk = false;
        String reply = null;
        String source = "RULE";
        String aiCode = null;
        String aiLocation = null;
        String aiFault = null;
        if (aiGateway.isAvailable()) {
            try {
                Map<String, String> ai = askAi(message, req.getHistory(), ruleDevice, ruleLocation, draftFault, devices);
                if (ai != null) {
                    reply = ai.get("reply");
                    aiCode = ai.get("deviceCode");
                    aiLocation = ai.get("location");
                    aiFault = ai.get("faultDesc");
                    aiOk = true;
                    source = "AI";
                }
            } catch (Exception e) {
                log.warn("[报修助手] AI 调用失败，降级为本地规则：{}", e.getMessage());
            }
        }

        // 4. 合并 AI 与规则结果
        Device device = ruleDevice;
        String location = ruleLocation;
        String faultDesc = ruleFault;
        String manualCode = ruleManualCode;
        String manualName = ruleManualName;
        boolean scrapped = false;
        if (aiOk) {
            if (StringUtils.hasText(aiCode)) {
                Device aiDevice = findByCode(aiCode, devices);
                if (aiDevice != null) {
                    device = aiDevice;
                    manualCode = null;
                    manualName = null;
                }
            }
            if (StringUtils.hasText(aiLocation)) {
                location = normalizeLocation(aiLocation);
            }
            if (StringUtils.hasText(aiFault) && aiFault.trim().length() >= 4) {
                faultDesc = cleanText(aiFault);
            }
        }
        if (device != null && "SCRAPPED".equals(device.getStatus())) {
            scrapped = true;
            manualCode = null;
            manualName = null;
        }
        if (device != null && device.getStatus() != null && !"SCRAPPED".equals(device.getStatus())) {
            if (!StringUtils.hasText(location)) {
                location = device.getLocation();
            }
            manualCode = null;
            manualName = null;
        }
        if (device == null && StringUtils.hasText(manualCode)) {
            // 未入台账的手动编号：保留用户输入的设备名称（如有）
            if (!StringUtils.hasText(manualName)) {
                Device named = matchDeviceByName(message, devices);
                if (named == null) {
                    manualName = guessDeviceName(message);
                }
            }
        }
        if (!StringUtils.hasText(faultDesc)) {
            faultDesc = null;
        }
        if (!StringUtils.hasText(location)) {
            location = null;
        }

        // 5. 组装预填草稿
        Map<String, Object> draft = new LinkedHashMap<>();
        if (device != null && !scrapped) {
            draft.put("deviceId", device.getId());
            draft.put("deviceCode", device.getDeviceCode());
            draft.put("deviceName", device.getDeviceName());
            draft.put("category", device.getCategory());
            draft.put("location", StringUtils.hasText(location) ? location : device.getLocation());
        } else if (device == null && StringUtils.hasText(manualCode)) {
            draft.put("deviceId", null);
            draft.put("deviceCode", manualCode);
            draft.put("deviceName", manualName);
            draft.put("category", null);
            draft.put("location", location);
        } else {
            draft.put("deviceId", null);
            draft.put("deviceCode", null);
            draft.put("deviceName", null);
            draft.put("category", null);
            draft.put("location", location);
        }
        draft.put("faultDesc", faultDesc);
        draft.put("contact", null);

        // 6. 回复兜底
        if (!StringUtils.hasText(reply)) {
            reply = ruleReply(device, scrapped, draft, faultDesc, devices, manualCode);
        } else if (scrapped) {
            reply = "设备【" + device.getDeviceCode() + " " + device.getDeviceName() + "】已报废，不能再提交报修，请确认是否选错设备。";
        }

        // 7. 故障定级（与建单同一套服务，AI 不可用时自动走规则）
        String priority = null;
        String priorityName = null;
        String priorityReason = null;
        String prioritySuggestion = null;
        boolean safetyWarning = false;
        if (StringUtils.hasText(faultDesc) && !scrapped) {
            try {
                FaultLevelService.FaultLevelResult lv = faultLevelService.judge(device, faultDesc,
                        device != null ? device.getDeviceCode() : manualCode);
                priority = lv.getLevel();
                priorityName = lv.getLevelName();
                priorityReason = lv.getReason();
                prioritySuggestion = lv.getSuggestion();
                safetyWarning = lv.isSafetyWarning();
            } catch (Exception e) {
                log.warn("[报修助手] 故障定级失败：{}", e.getMessage());
            }
        }

        boolean hasDevice = device != null || StringUtils.hasText(manualCode);
        boolean hasFault = StringUtils.hasText(faultDesc);
        List<String> missing = new ArrayList<>();
        if (!hasDevice) {
            missing.add("设备");
        }
        if (!hasFault) {
            missing.add("故障现象");
        }

        // 8. 处理轨迹（前端以标签展示，增强可解释性）
        List<Map<String, Object>> trace = new ArrayList<>();
        trace.add(traceItem("识别设备", device != null
                ? device.getDeviceCode() + " " + device.getDeviceName()
                : (StringUtils.hasText(manualCode) ? "未入台账：" + manualCode : "待确认"), hasDevice));
        trace.add(traceItem("整理故障描述", hasFault ? aiGateway.shortText(faultDesc, 22) : "待补充", hasFault));
        trace.add(traceItem("故障定级", priority != null ? priority + " " + priorityName : "待定级", priority != null));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reply", reply);
        result.put("source", source);
        result.put("draft", draft);
        result.put("priority", priority);
        result.put("priorityName", priorityName);
        result.put("priorityReason", priorityReason);
        result.put("prioritySuggestion", prioritySuggestion);
        result.put("safetyWarning", safetyWarning);
        result.put("scrapped", scrapped);
        result.put("ready", hasDevice && hasFault && !scrapped);
        result.put("missing", missing);
        result.put("trace", trace);
        result.put("aiAvailable", aiGateway.isAvailable());
        return result;
    }

    // ==================== AI 调用 ====================

    private Map<String, String> askAi(String message, List<Map<String, String>> history,
                                      Device draftDevice, String location, String draftFault, List<Device> devices) {
        StringBuilder sys = new StringBuilder();
        sys.append("你是高校「实验室设备报修工单系统」的报修助手，服务对象是前来报修的学生和教师。\n\n")
                .append("【设备台账】（设备编号只能从以下列表中选择，不得编造编号或名称）\n");
        for (Device d : devices) {
            sys.append("- ").append(d.getDeviceCode()).append(" ").append(d.getDeviceName())
                    .append("｜").append(d.getCategory() == null ? "未分类" : d.getCategory())
                    .append("｜").append(d.getLocation() == null ? "位置未知" : d.getLocation())
                    .append("SCRAPPED".equals(d.getStatus()) ? "｜已报废（不可报修）" : "")
                    .append("\n");
        }
        sys.append("\n【当前草稿】\n")
                .append("设备：").append(draftDevice == null ? "未确定" : draftDevice.getDeviceCode() + " " + draftDevice.getDeviceName()).append("\n")
                .append("位置：").append(StringUtils.hasText(location) ? location : "未确定").append("\n")
                .append("故障描述：").append(StringUtils.hasText(draftFault) ? draftFault : "未填写").append("\n")
                .append("\n工作规则：\n")
                .append("1. 结合用户这一轮的话和当前草稿，识别设备、位置，并把用户口语化的描述整理成一段客观通顺的故障现象描述（30~120字，写清现象、发生时机或频率、影响；不得编造用户没说过的细节）。\n")
                .append("2. 用户提到的是台账设备时，deviceCode 填对应编号；如果是在更正设备，覆盖草稿里的旧设备；如果无法判断是哪台设备，deviceCode 留空，并在 reply 中询问是哪台设备（可提示让用户提供设备编号或所在实验室）。\n")
                .append("3. 用户还没说清故障现象时，faultDesc 保留草稿原值（草稿为空就返回空字符串），并在 reply 中追问 1~2 个关键问题（如能否开机、有无报警/异响/异味/漏液、出现多久）。\n")
                .append("4. 设备和故障现象都已明确时，reply 告知用户已自动预填表单，请核对设备与故障描述、补充联系方式后提交；若涉及漏电、冒烟、火花、起火、焦糊异味等安全隐患，必须提醒立即断电并远离设备。\n")
                .append("5. 若用户说的设备在台账中已报废，deviceCode 填该设备编号，reply 明确告知已报废无法报修。\n")
                .append("6. reply 用简体中文，口语化、简短（不超过 120 字），不要使用 **、#、- 列表等 Markdown 标记。\n")
                .append("7. 只返回 JSON，不要任何额外文字或代码围栏：\n")
                .append("{\"reply\":\"给用户的回复\",\"deviceCode\":\"台账设备编号或空字符串\",\"location\":\"实验室位置或空字符串\",\"faultDesc\":\"整理后的故障描述或空字符串\"}");

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(aiGateway.textMessage("system", sys.toString()));
        if (history != null) {
            int start = Math.max(0, history.size() - 12);
            for (int i = start; i < history.size(); i++) {
                Map<String, String> h = history.get(i);
                if (h == null) {
                    continue;
                }
                String role = h.get("role");
                String content = h.get("content");
                if (!StringUtils.hasText(content)) {
                    continue;
                }
                if ("user".equals(role) || "assistant".equals(role)) {
                    messages.add(aiGateway.textMessage(role, content));
                }
            }
        }
        messages.add(aiGateway.textMessage("user", message));

        JsonNode msg = aiGateway.chat(messages, null, 0.2);
        String content = msg.path("content").asText("");
        JsonNode root = aiGateway.extractJson(content);
        if (root == null) {
            return null;
        }
        Map<String, String> out = new LinkedHashMap<>();
        out.put("reply", cleanText(root.path("reply").asText("")));
        out.put("deviceCode", root.path("deviceCode").asText("").trim());
        out.put("location", root.path("location").asText("").trim());
        out.put("faultDesc", cleanText(root.path("faultDesc").asText("")));
        if (!StringUtils.hasText(out.get("reply")) && !StringUtils.hasText(out.get("deviceCode"))
                && !StringUtils.hasText(out.get("faultDesc"))) {
            return null;
        }
        return out;
    }

    // ==================== 本地规则解析 ====================

    private Device resolveDraftDevice(Map<String, Object> draft, List<Device> devices) {
        Object idObj = draft.get("deviceId");
        if (idObj instanceof Number) {
            long id = ((Number) idObj).longValue();
            for (Device d : devices) {
                if (d.getId() != null && d.getId() == id) {
                    return d;
                }
            }
        } else if (idObj != null && StringUtils.hasText(String.valueOf(idObj))) {
            try {
                long id = Long.parseLong(String.valueOf(idObj).trim());
                for (Device d : devices) {
                    if (d.getId() != null && d.getId() == id) {
                        return d;
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        String code = str(draft.get("deviceCode"));
        if (StringUtils.hasText(code)) {
            Device d = findByCode(code, devices);
            if (d != null) {
                return d;
            }
        }
        return null;
    }

    private Device findByCode(String code, List<Device> devices) {
        if (!StringUtils.hasText(code)) {
            return null;
        }
        String c = code.trim().toUpperCase().replace(" ", "");
        for (Device d : devices) {
            if (d.getDeviceCode() != null && d.getDeviceCode().toUpperCase().equals(c)) {
                return d;
            }
        }
        return null;
    }

    /** 通过编号、全称或简称（如「示波器」「离心机」）匹配台账设备 */
    private Device matchDevice(String message, List<Device> devices) {
        String msg = message == null ? "" : message.toUpperCase();
        for (Device d : devices) {
            if (d.getDeviceCode() != null && msg.contains(d.getDeviceCode().toUpperCase())) {
                return d;
            }
        }
        Device byName = matchDeviceByName(message, devices);
        if (byName != null) {
            return byName;
        }
        // 去掉常见前缀后的简称匹配
        for (Device d : devices) {
            String name = d.getDeviceName();
            if (!StringUtils.hasText(name)) {
                continue;
            }
            for (String prefix : NAME_PREFIXES) {
                if (name.startsWith(prefix) && name.length() - prefix.length() >= 2) {
                    String shortName = name.substring(prefix.length());
                    if (message.contains(shortName)) {
                        return d;
                    }
                }
            }
        }
        return null;
    }

    private Device matchDeviceByName(String message, List<Device> devices) {
        if (!StringUtils.hasText(message)) {
            return null;
        }
        for (Device d : devices) {
            String name = d.getDeviceName();
            if (!StringUtils.hasText(name)) {
                continue;
            }
            if (message.contains(name)) {
                return d;
            }
            if (name.length() >= 3 && message.contains(name.substring(name.length() - 3))) {
                return d;
            }
            if (name.length() >= 4 && message.contains(name.substring(name.length() - 4))) {
                return d;
            }
            if (name.length() >= 2 && message.contains(name.substring(name.length() - 2))) {
                return d;
            }
        }
        return null;
    }

    /** 识别「实验楼A-301」「B203」等位置，统一为「实验楼A-301」格式 */
    private String extractLocation(String message) {
        if (!StringUtils.hasText(message)) {
            return null;
        }
        Matcher m = LOCATION_PATTERN.matcher(message);
        if (m.find()) {
            return "实验楼" + m.group(1).toUpperCase() + "-" + m.group(2);
        }
        return null;
    }

    private String normalizeLocation(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        Matcher m = LOCATION_PATTERN.matcher(raw);
        if (m.find()) {
            return "实验楼" + m.group(1).toUpperCase() + "-" + m.group(2);
        }
        return raw.trim();
    }

    private String extractManualCode(String message) {
        Matcher m = MANUAL_CODE_PATTERN.matcher(message);
        if (m.find()) {
            return m.group(1).toUpperCase().replace(" ", "");
        }
        return null;
    }

    /** 根据故障关键词生成规范化故障描述；未命中返回 null */
    private String buildFaultDesc(String message) {
        if (!StringUtils.hasText(message)) {
            return null;
        }
        for (String[] rule : FAULT_RULES) {
            if (message.contains(rule[0])) {
                return rule[1];
            }
        }
        return null;
    }

    /**
     * 用户补充了时间/影响等信息（如「今天早上开始的」「影响下午的实验」）时并入已有描述。
     * 仅当草稿已有描述且本轮内容不像新的设备/问候时追加。
     */
    private String appendFaultContext(String draftFault, String message) {
        if (!StringUtils.hasText(draftFault) || !StringUtils.hasText(message)) {
            return null;
        }
        String msg = message.trim();
        if (msg.length() < 3 || msg.length() > 60) {
            return null;
        }
        boolean isContext = msg.matches(".*(昨天|今天|今早|早上|上午|下午|晚上|刚才|刚刚|一直|经常|偶尔|开始|出现|影响|实验|课程|上课|已经|持续|大概|左右).*");
        if (!isContext) {
            return null;
        }
        String extra = msg.replaceAll("^[，,。.;；\\s]+", "").replaceAll("[。.;；\\s]+$", "");
        if (!StringUtils.hasText(extra) || draftFault.contains(extra)) {
            return null;
        }
        String merged = draftFault.endsWith("。") ? draftFault.substring(0, draftFault.length() - 1) : draftFault;
        merged = merged + "，" + extra;
        if (!merged.endsWith("。")) {
            merged = merged + "。";
        }
        return merged.length() > 200 ? merged.substring(0, 200) : merged;
    }

    private String guessDeviceName(String message) {
        // 从「XX的YY」中取「的」之后到现象关键词之前的部分作为设备名称，失败则返回空
        if (!StringUtils.hasText(message)) {
            return null;
        }
        int idx = message.indexOf("的");
        if (idx >= 0 && idx + 1 < message.length()) {
            String rest = message.substring(idx + 1).trim();
            rest = rest.split("[，,。;；\\s]")[0];
            if (rest.length() >= 2 && rest.length() <= 20) {
                return rest;
            }
        }
        return null;
    }

    /** 规则模式回复 */
    private String ruleReply(Device device, boolean scrapped, Map<String, Object> draft, String faultDesc,
                             List<Device> devices, String manualCode) {
        if (scrapped && device != null) {
            return "设备【" + device.getDeviceCode() + " " + device.getDeviceName() + "】已报废，不能再提交报修，请确认是否选错设备。";
        }
        boolean hasDevice = device != null || StringUtils.hasText(manualCode);
        boolean hasFault = StringUtils.hasText(faultDesc);
        if (hasDevice && hasFault) {
            String loc = draft.get("location") == null ? null : String.valueOf(draft.get("location"));
            String dev = device != null
                    ? "【" + device.getDeviceCode() + " " + device.getDeviceName() + "】（" + (device.getCategory() == null ? "未分类" : device.getCategory())
                    + (StringUtils.hasText(loc) ? "，" + loc : "") + "）"
                    : "【" + manualCode + "】（未在设备台账中，将标记为“设备待核实”）";
            return "已根据您的描述整理报修信息并预填表单：设备 " + dev
                    + "，故障描述已生成。请核对后补充联系方式并提交；如涉及漏电、冒烟、焦糊异味等，请立即断电并远离设备。";
        }
        if (hasDevice && !hasFault) {
            String dev = device != null
                    ? "已识别设备：" + device.getDeviceCode() + " " + device.getDeviceName()
                    + "（" + (device.getCategory() == null ? "未分类" : device.getCategory()) + "，" + device.getLocation() + "）。"
                    : "已记录设备编号 " + manualCode + "（台账中未找到）。";
            return dev + "请再描述一下故障现象：能否正常开机？有没有报警、异响、漏液或异味？出现多久了？";
        }
        if (!hasDevice && hasFault) {
            StringBuilder sb = new StringBuilder("已记录故障现象。请问是哪台设备？可以说设备名称或编号");
            StringBuilder names = new StringBuilder();
            int n = 0;
            for (Device d : devices) {
                if ("NORMAL".equals(d.getStatus())) {
                    if (n > 0) {
                        names.append("、");
                    }
                    names.append(d.getDeviceName());
                    if (++n >= 6) {
                        break;
                    }
                }
            }
            if (names.length() > 0) {
                sb.append("，例如：").append(names).append("。");
            }
            return sb.toString();
        }
        return "您好，我是报修助手。请告诉我哪台设备出了什么问题，例如：「实验楼A-301 的激光干涉仪开机没反应，今早开始的」；也可以直接输入设备编号。";
    }

    private Map<String, Object> traceItem(String label, String brief, boolean ok) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        m.put("brief", brief);
        m.put("ok", ok);
        return m;
    }

    private String cleanText(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("**", "").replaceAll("^#{1,6}\\s*", "").trim();
    }

    private String str(Object o) {
        if (o == null) {
            return null;
        }
        String s = String.valueOf(o).trim();
        return StringUtils.hasText(s) && !"null".equals(s) ? s : null;
    }
}
