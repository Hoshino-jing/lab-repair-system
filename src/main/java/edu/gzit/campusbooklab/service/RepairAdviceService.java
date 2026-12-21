package edu.gzit.campusbooklab.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import edu.gzit.campusbooklab.common.BizException;
import edu.gzit.campusbooklab.common.OrderStatus;
import edu.gzit.campusbooklab.common.Roles;
import edu.gzit.campusbooklab.entity.Device;
import edu.gzit.campusbooklab.entity.DeviceMaintenance;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.entity.RepairRecord;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.DeviceMaintenanceMapper;
import edu.gzit.campusbooklab.mapper.DeviceMapper;
import edu.gzit.campusbooklab.mapper.RepairOrderMapper;
import edu.gzit.campusbooklab.mapper.RepairRecordMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工程师端「维修方案推荐」（RAG 风格）：
 * 1. 检索本单历史维修记录 + 同设备/同分类/故障描述相似的历史工单作为参考案例
 * 2. 汇总设备档案与保养记录，交给通义千问生成结构化建议（可能原因 / 处理步骤 / 备件 / 安全提示）
 * 3. AI 不可用时降级为关键词规则 + 历史案例拼接，仍可给出可用建议
 */
@Slf4j
@Service
public class RepairAdviceService {

    @Autowired private AiGatewayService aiGateway;
    @Autowired private RepairOrderMapper orderMapper;
    @Autowired private RepairRecordMapper recordMapper;
    @Autowired private DeviceMapper deviceMapper;
    @Autowired private DeviceMaintenanceMapper maintenanceMapper;

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    // ==================== 对外入口 ====================

    public Map<String, Object> advise(User me, Long orderId) {
        RepairOrder o = orderMapper.selectById(orderId);
        if (o == null) {
            throw new BizException("工单不存在");
        }
        // 权限：工程师仅能查看自己负责的工单或待接单池中的工单；管理员可查看
        if (!Roles.ADMIN.equals(me.getRole())) {
            if (!Roles.ENGINEER.equals(me.getRole())) {
                throw new BizException("仅维修工程师可查看维修建议");
            }
            boolean isOwner = me.getId().equals(o.getEngineerId());
            boolean isPool = OrderStatus.PENDING_DISPATCH.equals(o.getStatus()) && o.getEngineerId() == null;
            if (!isOwner && !isPool) {
                throw new BizException("仅该工单当前负责工程师可查看维修建议");
            }
        }

        Device device = resolveDevice(o);
        List<Map<String, Object>> cases = similarCases(o);
        List<Map<String, Object>> maintenance = maintenanceRecords(device);

        Map<String, Object> result = new LinkedHashMap<>();
        boolean aiOk = false;
        if (aiGateway.isAvailable()) {
            try {
                Map<String, Object> ai = adviseByAi(o, device, cases, maintenance);
                if (ai != null) {
                    result.putAll(ai);
                    result.put("source", "AI");
                    aiOk = true;
                }
            } catch (Exception e) {
                log.warn("[维修建议] AI 调用失败，降级为规则匹配：{}", e.getMessage());
            }
        }
        if (!aiOk) {
            result.putAll(ruleAdvice(o, device, cases));
            result.put("source", "RULE");
        }

        result.put("similarCases", cases);
        result.put("deviceInfo", deviceInfo(o, device));
        result.put("maintenanceRecords", maintenance);
        result.put("aiAvailable", aiGateway.isAvailable());
        result.put("generatedAt", LocalDateTime.now().format(TIME_FMT));
        return result;
    }

    // ==================== 历史案例检索 ====================

    private Device resolveDevice(RepairOrder o) {
        if (o.getDeviceId() != null) {
            Device d = deviceMapper.selectById(o.getDeviceId());
            if (d != null) {
                return d;
            }
        }
        if (StringUtils.hasText(o.getDeviceCode())) {
            return deviceMapper.selectOne(Wrappers.<Device>lambdaQuery()
                    .eq(Device::getDeviceCode, o.getDeviceCode()).last("LIMIT 1"));
        }
        return null;
    }

    /** 相似历史维修案例：同设备/同分类/故障描述重合度高者优先，最多返回 4 条 */
    private List<Map<String, Object>> similarCases(RepairOrder cur) {
        List<RepairRecord> records = recordMapper.selectList(Wrappers.<RepairRecord>lambdaQuery()
                .orderByDesc(RepairRecord::getId).last("LIMIT 200"));
        Map<Long, RepairOrder> orderCache = new HashMap<>();
        Set<String> curBigrams = bigrams(cur.getFaultDesc());
        List<Map<String, Object>> scored = new ArrayList<>();

        for (RepairRecord rec : records) {
            RepairOrder o = orderCache.computeIfAbsent(rec.getOrderId(), id -> orderMapper.selectById(id));
            if (o == null) {
                continue;
            }
            int score = 0;
            if (StringUtils.hasText(cur.getDeviceCode()) && cur.getDeviceCode().equals(o.getDeviceCode())) {
                score += 5;
            } else if (cur.getDeviceId() != null && cur.getDeviceId().equals(o.getDeviceId())) {
                score += 5;
            } else if (StringUtils.hasText(cur.getDeviceName()) && cur.getDeviceName().equals(o.getDeviceName())) {
                score += 4;
            } else if (StringUtils.hasText(cur.getCategory()) && cur.getCategory().equals(o.getCategory())) {
                score += 2;
            }
            score += Math.min(overlap(curBigrams, bigrams(o.getFaultDesc())), 4);
            if (score == 0) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("orderNo", o.getOrderNo());
            m.put("deviceCode", o.getDeviceCode());
            m.put("deviceName", o.getDeviceName());
            m.put("faultDesc", o.getFaultDesc());
            m.put("rootCause", rec.getRootCause());
            m.put("solution", rec.getSolution());
            m.put("parts", rec.getParts());
            m.put("cost", rec.getCost());
            m.put("repairTime", rec.getRepairTime() == null ? null : rec.getRepairTime().format(TIME_FMT));
            m.put("similarity", score);
            m.put("currentOrder", o.getId() != null && o.getId().equals(cur.getId()));
            scored.add(m);
        }
        scored.sort((a, b) -> {
            int sa = (Integer) a.get("similarity");
            int sb = (Integer) b.get("similarity");
            if (sa != sb) {
                return sb - sa;
            }
            return String.valueOf(b.get("repairTime")).compareTo(String.valueOf(a.get("repairTime")));
        });
        return scored.size() > 4 ? new ArrayList<>(scored.subList(0, 4)) : scored;
    }

    private Set<String> bigrams(String s) {
        Set<String> set = new HashSet<>();
        if (!StringUtils.hasText(s)) {
            return set;
        }
        String clean = s.replaceAll("[\\s，。,.、；;：:（）()\\[\\]【】\"\"''!?！？/\\\\-]", "");
        for (int i = 0; i + 1 < clean.length(); i++) {
            set.add(clean.substring(i, i + 2));
        }
        return set;
    }

    private int overlap(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int n = 0;
        for (String x : a) {
            if (b.contains(x)) {
                n++;
            }
        }
        return n;
    }

    private List<Map<String, Object>> maintenanceRecords(Device d) {
        List<Map<String, Object>> list = new ArrayList<>();
        if (d == null) {
            return list;
        }
        List<DeviceMaintenance> recs = maintenanceMapper.selectList(Wrappers.<DeviceMaintenance>lambdaQuery()
                .eq(DeviceMaintenance::getDeviceId, d.getId())
                .orderByDesc(DeviceMaintenance::getMaintainDate).last("LIMIT 3"));
        for (DeviceMaintenance m : recs) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("maintainDate", String.valueOf(m.getMaintainDate()));
            item.put("operatorName", m.getOperatorName());
            item.put("content", m.getContent());
            list.add(item);
        }
        return list;
    }

    private Map<String, Object> deviceInfo(RepairOrder o, Device d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deviceCode", o.getDeviceCode());
        m.put("deviceName", o.getDeviceName());
        m.put("category", o.getCategory());
        m.put("location", o.getLocation());
        if (d != null) {
            m.put("purchaseInfo", d.getPurchaseInfo());
            m.put("ownerDept", d.getOwnerDept());
            m.put("maintenanceCycleMonths", d.getMaintenanceCycleMonths());
            m.put("lastMaintenanceDate", d.getLastMaintenanceDate() == null ? null : String.valueOf(d.getLastMaintenanceDate()));
        }
        return m;
    }

    // ==================== AI 生成建议 ====================

    private Map<String, Object> adviseByAi(RepairOrder o, Device d, List<Map<String, Object>> cases,
                                           List<Map<String, Object>> maintenance) {
        StringBuilder sb = new StringBuilder();
        sb.append("【当前工单】\n")
                .append("工单号：").append(o.getOrderNo()).append("\n")
                .append("设备：").append(o.getDeviceCode()).append(" · ").append(o.getDeviceName())
                .append("（分类：").append(o.getCategory() == null ? "未知" : o.getCategory()).append("）\n")
                .append("位置：").append(o.getLocation() == null ? "未知" : o.getLocation()).append("\n")
                .append("故障等级：").append(o.getPriority() == null ? "未定级" : o.getPriority()).append("\n")
                .append("故障描述：").append(o.getFaultDesc()).append("\n");
        if (StringUtils.hasText(o.getAiReason())) {
            sb.append("系统定级依据：").append(o.getAiReason()).append("\n");
        }
        if (d != null) {
            sb.append("\n【设备档案】\n")
                    .append("购置信息：").append(d.getPurchaseInfo() == null ? "未知" : d.getPurchaseInfo()).append("\n")
                    .append("归属：").append(d.getOwnerDept() == null ? "未知" : d.getOwnerDept()).append("\n")
                    .append("维保周期：").append(d.getMaintenanceCycleMonths() == null ? "未设置" : d.getMaintenanceCycleMonths() + " 个月").append("\n")
                    .append("上次维保：").append(d.getLastMaintenanceDate() == null ? "无记录" : String.valueOf(d.getLastMaintenanceDate())).append("\n");
        }
        if (!maintenance.isEmpty()) {
            sb.append("\n【近期保养记录】\n");
            for (Map<String, Object> m : maintenance) {
                sb.append("- ").append(m.get("maintainDate")).append(" ").append(m.get("operatorName"))
                        .append("：").append(m.get("content")).append("\n");
            }
        }
        if (!cases.isEmpty()) {
            sb.append("\n【历史相似维修案例】\n");
            for (int i = 0; i < cases.size(); i++) {
                Map<String, Object> c = cases.get(i);
                sb.append(i + 1).append(". 工单 ").append(c.get("orderNo"))
                        .append("（").append(c.get("deviceName")).append("）故障：").append(c.get("faultDesc"))
                        .append("；根因：").append(c.get("rootCause") == null ? "未记录" : c.get("rootCause"))
                        .append("；方案：").append(c.get("solution") == null ? "未记录" : c.get("solution"))
                        .append("；配件：").append(c.get("parts") == null ? "无" : c.get("parts")).append("\n");
            }
        } else {
            sb.append("\n【历史相似维修案例】暂无高度相似的历史案例，请基于设备类型与故障描述给出通用检修思路。\n");
        }
        sb.append("\n请给出可执行的维修建议，严格只返回如下 JSON（不要任何额外文字或代码围栏）：\n")
                .append("{\"summary\":\"一句话判断故障方向\",")
                .append("\"possibleCauses\":[{\"cause\":\"可能原因\",\"likelihood\":\"高/中/低\",\"reason\":\"依据\"}],")
                .append("\"steps\":[\"按顺序的排查/处理步骤\"],")
                .append("\"parts\":[\"可能需要更换的备件，没有则为空数组\"],")
                .append("\"safetyTips\":[\"安全注意事项\"],")
                .append("\"estimatedTime\":\"预计处理时长\"}\n")
                .append("要求：possibleCauses 2-4 条；steps 3-6 条且可直接照做；结合历史案例但不要编造具体型号；语言为简体中文。");

        String system = "你是高校实验室设备维修专家，擅长光学仪器、分析仪器、机床、电子与计算机设备的故障诊断。"
                + "你的建议必须基于给定信息，条理清晰、可操作，不输出 JSON 以外的内容。";
        String content = aiGateway.chatText(system, sb.toString(), 0.2);
        JsonNode root = aiGateway.extractJson(content);
        if (root == null) {
            throw new IllegalStateException("AI 未返回合法 JSON");
        }
        String summary = root.path("summary").asText("");
        if (!StringUtils.hasText(summary)) {
            throw new IllegalStateException("AI 返回缺少 summary");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary);

        List<Map<String, Object>> causes = new ArrayList<>();
        JsonNode causesNode = root.path("possibleCauses");
        if (causesNode.isArray()) {
            for (JsonNode c : causesNode) {
                String cause = c.path("cause").asText("");
                if (!StringUtils.hasText(cause)) {
                    continue;
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("cause", cause);
                m.put("likelihood", c.path("likelihood").asText("中"));
                m.put("reason", c.path("reason").asText(""));
                causes.add(m);
            }
        }
        result.put("possibleCauses", causes);
        result.put("steps", normalizeSteps(root.path("steps")));
        result.put("parts", stringList(root.path("parts")));
        result.put("safetyTips", stringList(root.path("safetyTips")));
        result.put("estimatedTime", root.path("estimatedTime").asText(""));
        if (causes.isEmpty() || ((List<?>) result.get("steps")).isEmpty()) {
            throw new IllegalStateException("AI 返回内容不完整");
        }
        return result;
    }

    /**
     * 规整步骤列表：数组元素或单个字符串中用「；/。/换行 + 序号」分隔的步骤，自动拆分为多条
     */
    private List<String> normalizeSteps(JsonNode node) {
        List<String> raw = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode n : node) {
                if (StringUtils.hasText(n.asText(""))) {
                    raw.add(n.asText(""));
                }
            }
        } else if (node != null && node.isTextual() && StringUtils.hasText(node.asText(""))) {
            raw.add(node.asText(""));
        }
        List<String> list = new ArrayList<>();
        for (String s : raw) {
            // 仅在句末标点或换行之后、紧跟「序号.」的位置拆分，避免误拆小数或型号中的数字
            String[] parts = s.split("(?<=[；;。\\n])\\s*(?=\\d+\\s*[.、)）])");
            for (String p : parts) {
                String t = p.replaceFirst("^\\s*\\d+\\s*[.、)）]\\s*", "").trim();
                if (StringUtils.hasText(t)) {
                    list.add(t);
                }
            }
        }
        return list;
    }

    private List<String> stringList(JsonNode arr) {
        List<String> list = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                String s = n.asText("");
                if (StringUtils.hasText(s)) {
                    list.add(s.trim());
                }
            }
        }
        return list;
    }

    // ==================== 本地规则降级 ====================

    private static class Rule {
        String cause;
        String likelihood;
        String reason;
        String[] steps;
        String[] parts;
        boolean safety;
        String[] keys;

        Rule(String cause, String likelihood, String reason, String[] steps, String[] parts, boolean safety, String... keys) {
            this.cause = cause;
            this.likelihood = likelihood;
            this.reason = reason;
            this.steps = steps;
            this.parts = parts;
            this.safety = safety;
            this.keys = keys;
        }
    }

    private static final List<Rule> RULES = Arrays.asList(
            new Rule("电气安全故障（漏电/过热风险）", "高", "描述中出现安全隐患关键词，需立即断电处置",
                    new String[]{"立即切断设备电源并疏散周边人员", "检查电源线、插头及内部线路有无烧蚀、破皮", "排除安全隐患前严禁通电试机，必要时联系厂家售后"},
                    new String[]{}, true, "漏电", "冒烟", "火花", "起火", "焦糊", "异味", "爆炸", "触电"),
            new Rule("电源或启动回路故障", "高", "设备无法上电或启动，常见于供电、保险或急停回路异常",
                    new String[]{"检查电源插头、插座与电源线是否松动或破损，确认空气开关未跳闸", "检查急停按钮是否复位、电源开关与保险丝是否正常", "测量电源输出电压；若供电正常仍无法启动，检查控制板或开关电源"},
                    new String[]{"电源保险丝", "电源线"}, false, "无法启动", "无法开机", "不开机", "启动不了", "不能启动", "没反应"),
            new Rule("显示或信号链路故障", "高", "无显示/无信号多为供电、信号线或探头问题",
                    new String[]{"确认显示器供电与亮度设置，检查视频/信号线两端是否插紧", "更换已知正常的信号线或探头交叉测试，定位主机或外设", "若主机输出正常而屏幕无显示，检查显示器或显卡"},
                    new String[]{"同型号信号线", "探头"}, false, "无显示", "黑屏", "无信号", "无输出", "显示异常", "花屏"),
            new Rule("设备自检保护触发", "高", "设备报警/报错通常由传感器异常、过载或联锁保护引起",
                    new String[]{"记录报警代码或提示信息，查阅设备手册对应说明", "检查对应传感器、限位开关及负载是否异常", "排除原因后按复位流程重启并空载试运行"},
                    new String[]{"传感器"}, false, "报警", "报错", "故障代码", "错误代码", "提示代码"),
            new Rule("流路或进样部件堵塞", "高", "涉及进样针、管路时多为残留物堵塞",
                    new String[]{"拆检进样针/管路，用合适溶剂冲洗疏通", "更换进样垫、滤芯等耗材", "重新排气并做空白测试确认基线稳定"},
                    new String[]{"进样针", "进样垫", "滤芯"}, false, "堵塞", "进样", "流路", "管路", "针"),
            new Rule("密封件老化或管路接口松动", "高", "漏液/漏气多由密封件老化或接头松动引起",
                    new String[]{"关闭电源与水源/气源，清理现场积液", "检查密封圈、管路接头与阀门，更换老化密封件", "重新紧固并保压测试，确认无渗漏后再开机"},
                    new String[]{"密封圈", "管路接头"}, true, "漏液", "漏水", "漏气", "渗漏", "滴液"),
            new Rule("散热不良或负载过高", "高", "设备过热多由风扇、滤网或风道积灰堵塞导致",
                    new String[]{"停机检查风扇、散热风道与滤网是否积灰堵塞", "清理滤网并确认风扇运转正常", "检查环境温度与负载，排除后观察温升"},
                    new String[]{"散热风扇", "滤网"}, true, "过热", "温度高", "发烫", "散热", "高温"),
            new Rule("系统软件或存储/内存故障", "中", "反复重启/无法进入系统多为软件、内存或硬盘异常",
                    new String[]{"强制断电重启，观察是否能进入自检或 BIOS", "检查硬盘/内存状态，备份重要数据", "修复或重装系统与驱动，必要时更换存储部件"},
                    new String[]{"内存条", "固态硬盘"}, false, "重启", "死机", "无法进入系统", "蓝屏", "进不去系统"),
            new Rule("机械传动部件磨损或松动", "中", "运行异响/振动常见于轴承磨损、转子不平衡或紧固件松动",
                    new String[]{"断电后手动检查转动部件是否卡滞、紧固件是否松动", "检查轴承、皮带、联轴器等易损件磨损情况，必要时更换", "重新配平/对中后低速试运行，逐步升速观察"},
                    new String[]{"电机轴承", "传动皮带"}, false, "异响", "噪音", "声音大", "抖动", "震动"),
            new Rule("传动或执行机构卡滞", "中", "动作不顺畅常由异物卡阻、润滑不足或限位/传感器失灵引起",
                    new String[]{"断电检查运动部件是否被异物卡住并清理", "检查限位开关、传感器信号是否正常", "润滑传动机构并手动/点动复位后测试"},
                    new String[]{}, false, "卡顿", "不动作", "失灵", "卡死", "卡住", "卡滞", "不转"),
            new Rule("校准漂移或传感器老化", "中", "测量误差/数据漂移多与校准或探头老化有关",
                    new String[]{"按手册重新校准零点与量程", "检查传感器探头、光源或激光管是否老化衰减", "更换耗材/传感器后复测标准样品"},
                    new String[]{}, false, "误差", "漂移", "不准", "不稳定", "偏差"),
            new Rule("光学成像部件污染或对焦异常", "中", "成像模糊多由镜头污染、光路偏移或光源衰减引起",
                    new String[]{"清洁镜头、物镜与光源，检查光路是否偏移", "重新对焦并校准成像参数", "若仍模糊，检查相机/传感器或更换光源"},
                    new String[]{}, false, "模糊", "成像", "画面", "看不清")
    );

    private Map<String, Object> ruleAdvice(RepairOrder o, Device d, List<Map<String, Object>> cases) {
        String desc = o.getFaultDesc() == null ? "" : o.getFaultDesc();
        Rule hit = null;
        for (Rule r : RULES) {
            for (String k : r.keys) {
                if (desc.contains(k)) {
                    hit = r;
                    break;
                }
            }
            if (hit != null) {
                break;
            }
        }
        if (hit == null) {
            hit = new Rule("故障需现场进一步排查", "中", "故障描述未命中典型关键词，建议结合历史案例与现场检查确认",
                    new String[]{"断电检查外观、电源与连接线缆", "与使用人员确认故障前后的操作与现象", "缩小故障范围，逐项排查关键部件"},
                    new String[]{}, false);
        }

        List<Map<String, Object>> causes = new ArrayList<>();
        causes.add(causeItem(hit.cause, hit.likelihood, hit.reason));
        Set<String> seenCauses = new HashSet<>();
        seenCauses.add(hit.cause);

        Set<String> stepSet = new LinkedHashSet<>(Arrays.asList(hit.steps));
        Set<String> partSet = new LinkedHashSet<>(Arrays.asList(hit.parts));
        int addedCases = 0;
        for (Map<String, Object> c : cases) {
            if (addedCases >= 2) {
                break;
            }
            String rootCause = c.get("rootCause") == null ? "" : String.valueOf(c.get("rootCause")).trim();
            if (StringUtils.hasText(rootCause) && !seenCauses.contains(rootCause)) {
                causes.add(causeItem(rootCause, "中", "历史相似工单 " + c.get("orderNo") + " 的故障根因"));
                seenCauses.add(rootCause);
            }
            String solution = c.get("solution") == null ? "" : String.valueOf(c.get("solution")).trim();
            if (StringUtils.hasText(solution)) {
                stepSet.add("参考历史工单 " + c.get("orderNo") + " 的处理方案：" + solution);
            }
            String parts = c.get("parts") == null ? "" : String.valueOf(c.get("parts")).trim();
            if (StringUtils.hasText(parts)) {
                for (String p : parts.split("[,，、/；;]")) {
                    String ps = p.replaceAll("[×xX*]\\s*\\d+$", "").trim();
                    if (StringUtils.hasText(ps)) {
                        partSet.add(ps);
                    }
                }
            }
            addedCases++;
        }

        List<String> safety = new ArrayList<>();
        if (hit.safety) {
            safety.add("立即切断电源并疏散周边人员，排除安全隐患前严禁通电");
            safety.add("检修时佩戴绝缘手套等防护用品，避免直接接触可疑部件");
        }
        safety.add("检修前先断电并悬挂警示牌，避免误开机");
        safety.add("更换配件后先空载试运行，确认正常再交付使用");

        String summary;
        if (!cases.isEmpty()) {
            summary = "结合设备档案与 " + cases.size() + " 条历史相似工单，初步判断为「" + hit.cause + "」，建议按步骤重点排查。";
        } else {
            summary = "根据故障描述，初步判断为「" + hit.cause + "」，建议先做基础检查再定位具体部件。";
        }

        String estimated = "约 30–60 分钟";
        if ("P0".equals(o.getPriority())) {
            estimated = "立即处理，约 30–60 分钟";
        } else if ("P1".equals(o.getPriority())) {
            estimated = "约 30–60 分钟";
        } else if ("P2".equals(o.getPriority())) {
            estimated = "约 20–40 分钟";
        } else if ("P3".equals(o.getPriority())) {
            estimated = "约 15–30 分钟";
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary);
        result.put("possibleCauses", causes);
        result.put("steps", new ArrayList<>(stepSet));
        result.put("parts", new ArrayList<>(partSet));
        result.put("safetyTips", safety);
        result.put("estimatedTime", estimated);
        return result;
    }

    private Map<String, Object> causeItem(String cause, String likelihood, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("cause", cause);
        m.put("likelihood", likelihood);
        m.put("reason", reason);
        return m;
    }
}
