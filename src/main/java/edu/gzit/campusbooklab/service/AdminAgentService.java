package edu.gzit.campusbooklab.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import edu.gzit.campusbooklab.common.BizException;
import edu.gzit.campusbooklab.common.OrderStatus;
import edu.gzit.campusbooklab.common.Roles;
import edu.gzit.campusbooklab.dto.AgentConfirmReq;
import edu.gzit.campusbooklab.entity.OperationLog;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.entity.RepairRecord;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.OperationLogMapper;
import edu.gzit.campusbooklab.mapper.RepairOrderMapper;
import edu.gzit.campusbooklab.mapper.RepairRecordMapper;
import edu.gzit.campusbooklab.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 管理端「运营助手」智能体：
 * 1. 基于通义千问 function calling：模型自行决定调用哪些查询工具，汇总后回答
 * 2. 只读工具自动执行；催办/分派/智能分派会生成「待确认操作」卡片，由管理员点击确认后才真正执行
 * 3. AI 不可用（未配置密钥或调用失败）时自动降级为本地规则助手，保证演示不中断
 */
@Slf4j
@Service
public class AdminAgentService {

    @Autowired private AiGatewayService aiGateway;
    @Autowired private StatsService statsService;
    @Autowired private EnhanceService enhanceService;
    @Autowired private OrderService orderService;
    @Autowired private RepairOrderMapper orderMapper;
    @Autowired private RepairRecordMapper recordMapper;
    @Autowired private OperationLogMapper logMapper;
    @Autowired private UserMapper userMapper;

    private static final int MAX_STEPS = 6;
    private static final Pattern ORDER_NO = Pattern.compile("RO\\d{6,}", Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    // ==================== 对外入口 ====================

    /** AI 状态（前端显示是否降级） */
    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("available", aiGateway.isAvailable());
        m.put("model", aiGateway.getModel());
        return m;
    }

    /** 对话入口 */
    public Map<String, Object> chat(User admin, String message, List<Map<String, String>> history) {
        if (!StringUtils.hasText(message)) {
            throw new BizException("请输入您的问题");
        }
        if (message.length() > 500) {
            throw new BizException("问题过长，请精简到 500 字以内");
        }
        // 明确的写操作指令（如「催办 RO00000005」「把 RO00000006 分派给王芳」）直接走确定性解析，避免模型漏调工具
        Map<String, Object> direct = tryDirectAction(message);
        if (direct != null) {
            return direct;
        }
        if (!aiGateway.isAvailable()) {
            return fallback(admin, message, "（未配置 AI 密钥，已使用本地规则助手）\n");
        }

        List<Map<String, Object>> actions = new ArrayList<>();
        List<Map<String, Object>> toolTrace = new ArrayList<>();
        try {
            List<Map<String, Object>> messages = new ArrayList<>();
            messages.add(aiGateway.textMessage("system", systemPrompt()));
            appendHistory(messages, history);
            messages.add(aiGateway.textMessage("user", message));
            List<Map<String, Object>> tools = toolDefs();

            String finalReply = null;
            for (int step = 0; step < MAX_STEPS; step++) {
                JsonNode msg = aiGateway.chat(messages, tools, 0.2);
                String content = msg.path("content").asText("");
                JsonNode toolCalls = msg.path("tool_calls");

                if (toolCalls.isArray() && toolCalls.size() > 0) {
                    // 1) 先追加 assistant 的 tool_calls 消息
                    Map<String, Object> assistantMsg = new LinkedHashMap<>();
                    assistantMsg.put("role", "assistant");
                    assistantMsg.put("content", StringUtils.hasText(content) ? content : "");
                    List<Map<String, Object>> tcList = new ArrayList<>();
                    List<Map<String, Object>> toolMsgs = new ArrayList<>();

                    for (JsonNode tc : toolCalls) {
                        String id = tc.path("id").asText("call_" + step);
                        String fn = tc.path("function").path("name").asText("");
                        String argsStr = tc.path("function").path("arguments").asText("{}");

                        Map<String, Object> fnMap = new LinkedHashMap<>();
                        fnMap.put("name", fn);
                        fnMap.put("arguments", argsStr);
                        Map<String, Object> tcMap = new LinkedHashMap<>();
                        tcMap.put("id", id);
                        tcMap.put("type", "function");
                        tcMap.put("function", fnMap);
                        tcList.add(tcMap);

                        JsonNode args = parseArgs(argsStr);
                        Map<String, Object> execResult = executeTool(admin, fn, args, actions);

                        // 记录工具调用轨迹（供前端展示）
                        Map<String, Object> trace = new LinkedHashMap<>();
                        trace.put("name", fn);
                        trace.put("label", toolLabel(fn));
                        trace.put("brief", aiGateway.shortText(String.valueOf(execResult.getOrDefault("brief", "")), 60));
                        trace.put("ok", !execResult.containsKey("error"));
                        toolTrace.add(trace);

                        Map<String, Object> toolMsg = new LinkedHashMap<>();
                        toolMsg.put("role", "tool");
                        toolMsg.put("tool_call_id", id);
                        toolMsg.put("content", aiGateway.toJson(execResult));
                        toolMsgs.add(toolMsg);
                    }
                    assistantMsg.put("tool_calls", tcList);
                    messages.add(assistantMsg);
                    messages.addAll(toolMsgs);
                    continue;
                }

                finalReply = content;
                break;
            }

            if (!StringUtils.hasText(finalReply)) {
                finalReply = actions.isEmpty() ? "已完成查询，但暂时无法生成总结，请换个问法再试一次。"
                        : "已为您准备操作草稿，请在下方卡片中确认执行。";
            }
            return buildResult(finalReply, actions, toolTrace, "AI");
        } catch (Exception e) {
            log.warn("[运营助手] AI 调用失败，降级为本地规则助手：{}", e.getMessage());
            actions.clear();
            toolTrace.clear();
            return fallback(admin, message, "（AI 服务暂不可用，已切换为本地规则助手）\n");
        }
    }

    /** 确认执行待办操作（管理员在界面点击确认后调用） */
    public Map<String, Object> confirm(User admin, AgentConfirmReq req) {
        if (req == null || !StringUtils.hasText(req.getType())) {
            throw new BizException("缺少操作类型");
        }
        Map<String, Object> p = req.getParams() == null ? new LinkedHashMap<>() : req.getParams();
        String type = req.getType().trim().toUpperCase();
        Long orderId = resolveOrderId(p);
        RepairOrder o = orderMapper.selectById(orderId);
        if (o == null) {
            throw new BizException("工单不存在或已被删除");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("type", type);
        result.put("orderId", orderId);
        result.put("orderNo", o.getOrderNo());

        switch (type) {
            case "URGE": {
                Map<String, Object> r = orderService.urge(admin, orderId);
                result.put("message", "已催办工单 " + o.getOrderNo() + "（第 " + r.get("urgeCount") + " 次），负责人已收到提醒");
                return result;
            }
            case "DISPATCH": {
                Long engineerId = toLong(p.get("engineerId"));
                if (engineerId == null) {
                    User eng = findEngineerByName(String.valueOf(p.getOrDefault("engineerName", "")));
                    if (eng == null) {
                        throw new BizException("未找到接收分派的工程师，请重新选择");
                    }
                    engineerId = eng.getId();
                }
                orderService.dispatch(admin, orderId, engineerId);
                User eng = userMapper.selectById(engineerId);
                result.put("message", "已将工单 " + o.getOrderNo() + " 分派给 " + (eng != null ? eng.getRealName() : "工程师") + "，已通知对方");
                return result;
            }
            case "SMART_DISPATCH": {
                Map<String, Object> best = enhanceService.smartDispatch(orderId, admin.getRealName());
                result.put("message", "已智能分派工单 " + o.getOrderNo() + " 给 " + best.get("realName") + "（匹配 " + best.get("score") + " 分）");
                result.put("engineerName", best.get("realName"));
                result.put("score", best.get("score"));
                return result;
            }
            default:
                throw new BizException("不支持的操作类型：" + req.getType());
        }
    }

    // ==================== 明确指令的确定性解析 ====================

    /**
     * 识别「催办 / 分派给某某 / 智能分派」这类明确指令并直接生成待确认操作。
     * 问句（含「谁/哪些/怎么/吗」等）或信息不完整时返回 null，交给 AI 工具判断。
     */
    private Map<String, Object> tryDirectAction(String message) {
        String msg = message == null ? "" : message.trim();
        if (msg.isEmpty() || containsAny(msg, "?", "？", "谁", "哪些", "哪个", "怎么", "如何", "为什么", "是否", "能不能", "可以吗", "吗", "建议", "推荐", "合适")) {
            return null;
        }
        String orderNo = extractOrderNo(msg);
        if (orderNo == null) {
            return null;
        }
        RepairOrder o = findOrderByNo(orderNo);
        if (o == null) {
            return null;
        }
        List<Map<String, Object>> actions = new ArrayList<>();
        List<Map<String, Object>> trace = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("orderId", o.getId());
        params.put("orderNo", o.getOrderNo());

        // 1) 催办
        if (containsAny(msg, "催办", "催一下", "催一催", "催下", "提醒一下") && !containsAny(msg, "取消", "撤销")) {
            if (!Arrays.asList(OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT)
                    .contains(o.getStatus())) {
                trace.add(simpleTrace("propose_urge", "校验工单状态"));
                return buildResult("工单 " + o.getOrderNo() + " 当前为「" + statusLabel(o.getStatus()) + "」，无需催办。", actions, trace, "COMMAND");
            }
            String targets = OrderStatus.PENDING_DISPATCH.equals(o.getStatus())
                    ? "全部工程师与管理员"
                    : ("负责工程师 " + (o.getEngineerName() == null ? "" : o.getEngineerName()) + " 与管理员");
            actions.add(action("URGE", "催办工单 " + o.getOrderNo(),
                    "将向" + targets + "发送催办提醒（当前状态：" + statusLabel(o.getStatus()) + "）", params));
            trace.add(simpleTrace("propose_urge", "生成催办草稿 " + o.getOrderNo()));
            return buildResult("已为工单 " + o.getOrderNo() + "（" + o.getDeviceName() + "）生成催办草稿，请在下方卡片点击「确认执行」。", actions, trace, "COMMAND");
        }

        // 2) 智能分派
        if (containsAny(msg, "智能分派", "智能分配", "自动分派", "自动分配")) {
            if (!OrderStatus.PENDING_DISPATCH.equals(o.getStatus())) {
                trace.add(simpleTrace("propose_smart_dispatch", "校验工单状态"));
                return buildResult("工单 " + o.getOrderNo() + " 当前为「" + statusLabel(o.getStatus()) + "」，仅待分派工单可以智能分派。", actions, trace, "COMMAND");
            }
            List<Map<String, Object>> recs = enhanceService.recommendEngineers(o.getId());
            String extra = "";
            if (!recs.isEmpty()) {
                Map<String, Object> best = recs.get(0);
                extra = "；当前综合评分最高：" + best.get("realName") + "（" + best.get("score") + " 分）";
            }
            actions.add(action("SMART_DISPATCH", "智能分派工单 " + o.getOrderNo(),
                    "将按「分类 + 区域 + 负载」综合评分自动选出最佳工程师并分派" + extra, params));
            trace.add(simpleTrace("propose_smart_dispatch", "生成智能分派草稿 " + o.getOrderNo()));
            return buildResult("已为工单 " + o.getOrderNo() + " 生成智能分派草稿，请在下方卡片点击「确认执行」。", actions, trace, "COMMAND");
        }

        // 3) 分派给指定工程师
        if (containsAny(msg, "分派", "派给", "指派", "安排给", "交给")) {
            User eng = null;
            for (User e : enabledEngineers()) {
                if (StringUtils.hasText(e.getRealName()) && msg.contains(e.getRealName())) {
                    eng = e;
                    break;
                }
            }
            if (eng == null) {
                return null;
            }
            if (!OrderStatus.PENDING_DISPATCH.equals(o.getStatus())) {
                trace.add(simpleTrace("propose_dispatch", "校验工单状态"));
                return buildResult("工单 " + o.getOrderNo() + " 当前为「" + statusLabel(o.getStatus()) + "」，仅待分派工单可以分派。", actions, trace, "COMMAND");
            }
            params.put("engineerId", eng.getId());
            params.put("engineerName", eng.getRealName());
            actions.add(action("DISPATCH", "分派工单 " + o.getOrderNo() + " 给 " + eng.getRealName(),
                    "设备：" + o.getDeviceCode() + " · " + o.getDeviceName() + "；当前在职工程师 " + eng.getRealName()
                            + "（在手 " + activeCount(eng.getId()) + " 单）；确认后立即分派并通知工程师", params));
            trace.add(simpleTrace("propose_dispatch", "生成分派草稿 " + o.getOrderNo() + " → " + eng.getRealName()));
            return buildResult("已为工单 " + o.getOrderNo() + " 生成分派给 " + eng.getRealName() + " 的草稿，请在下方卡片点击「确认执行」。", actions, trace, "COMMAND");
        }
        return null;
    }

    // ==================== AI 工具定义 ====================

    private String systemPrompt() {
        return "你是「实验室设备报修工单系统」的管理端智能运营助手，服务对象是系统管理员。\n"
                + "当前时间：" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + "（周一至周日）。\n"
                + "工作规则：\n"
                + "1. 涉及工单、设备、工程师、统计、保养等实时数据的问题，必须先调用工具查询，绝不编造数据；工具返回为空就如实说明。\n"
                + "2. 催办、分派属于写操作：必须调用 propose_urge / propose_dispatch / propose_smart_dispatch 生成待确认操作，"
                + "然后提示用户在下方卡片点击「确认执行」。绝不要在回复中声称操作已经执行成功；"
                + "如果工具没有返回 status=PENDING_CONFIRM 的待确认操作，不得声称已生成卡片。\n"
                + "3. 工单号格式为 RO + 8 位数字（如 RO00000005）。用户没给工单号时，先用 list_orders 查看近期工单并按上下文判断；"
                + "无法确定对应哪张工单时，列出候选并请用户确认。\n"
                + "4. 回答使用简体中文，简洁清晰，可用短句分行或「1. 2. 3.」分点；不要使用 **、# 等 Markdown 标记；数字必须准确。\n"
                + "5. 若用户要求的是报修、维修提交、验收等非管理员操作，说明该操作需在对应角色页面完成。";
    }

    private List<Map<String, Object>> toolDefs() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(tool("get_overview",
                "获取当前工单整体概览：工单总数、各状态数量、超时数、今日新增、平均完成时长、验收通过率、平均服务评分",
                props(), required()));
        list.add(tool("list_orders",
                "按条件查询近期工单列表（最多 15 条），可按状态、关键字筛选；不传条件时返回最新工单",
                props(
                        prop("keyword", "string", "关键字：工单号/设备名称/报修人/工程师，可省略"),
                        propEnum("status", "工单状态，可省略", "PENDING_DISPATCH", "CLAIMED", "WAITING_ACCEPT", "REJECTED", "COMPLETED", "CANCELLED"),
                        prop("limit", "integer", "返回条数，默认 8，最大 15")
                ), required()));
        list.add(tool("get_order_detail",
                "查询指定工单的详细信息：状态、故障描述、设备、工程师、是否超时、催办/转派次数、最近操作日志和维修记录",
                props(prop("orderNo", "string", "工单编号，如 RO00000005")), required("orderNo")));
        list.add(tool("list_engineers",
                "查询全部启用的维修工程师及其负责分类、负责区域、当前在手工单数（负载）",
                props(), required()));
        list.add(tool("recommend_engineers",
                "对指定工单按「分类匹配 + 区域匹配 + 当前负载」计算工程师推荐得分排行榜",
                props(prop("orderNo", "string", "工单编号")), required("orderNo")));
        list.add(tool("list_overdue_orders",
                "查询当前已超时预警且尚未办结的工单列表",
                props(), required()));
        list.add(tool("get_maintenance_due",
                "查询设备保养提醒：已逾期/7 天内到期的设备数量与清单（含应维保日期、剩余天数）",
                props(), required()));
        list.add(tool("propose_urge",
                "生成「催办工单」待确认操作（不会立即执行，需用户在界面点击确认），并通知负责工程师与管理员",
                props(prop("orderNo", "string", "要催办的工单编号")), required("orderNo")));
        list.add(tool("propose_dispatch",
                "生成「手动分派工单给指定工程师」待确认操作（不会立即执行，需用户确认）；仅待分派工单可用",
                props(
                        prop("orderNo", "string", "要分派的工单编号"),
                        prop("engineerName", "string", "接收工程师姓名（须为启用中的工程师，可先调用 list_engineers 查询）")
                ), required("orderNo", "engineerName")));
        list.add(tool("propose_smart_dispatch",
                "生成「智能分派」待确认操作（不会立即执行，需用户确认），按综合评分自动选出最佳工程师；仅待分派工单可用",
                props(prop("orderNo", "string", "要智能分派的工单编号")), required("orderNo")));
        return list;
    }

    // ==================== 工具执行 ====================

    private Map<String, Object> executeTool(User admin, String name, JsonNode args, List<Map<String, Object>> actions) {
        Map<String, Object> r = new LinkedHashMap<>();
        try {
            switch (name == null ? "" : name) {
                case "get_overview": {
                    Map<String, Object> s = statsService.summary();
                    r.put("total", s.get("total"));
                    r.put("pendingDispatch", s.get("pending"));
                    r.put("claimed", s.get("claimed"));
                    r.put("waitingAccept", s.get("waiting"));
                    r.put("completed", s.get("completed"));
                    r.put("rejected", s.get("rejected"));
                    r.put("cancelled", s.get("cancelled"));
                    r.put("overdue", s.get("overdue"));
                    r.put("todayNew", s.get("todayNew"));
                    r.put("avgCompleteHours", s.get("avgCompleteHours"));
                    r.put("acceptPassRate", s.get("acceptPassRate"));
                    r.put("avgRating", s.get("avgRating"));
                    r.put("ratedCount", s.get("ratedCount"));
                    r.put("brief", "共 " + s.get("total") + " 单，待分派 " + s.get("pending") + "，超时 " + s.get("overdue"));
                    break;
                }
                case "list_orders": {
                    String kw = text(args, "keyword");
                    String status = normalizeStatus(text(args, "status"));
                    int limit = clampInt(args.path("limit").asInt(8), 1, 15);
                    List<RepairOrder> orders = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                            .eq(StringUtils.hasText(status), RepairOrder::getStatus, status)
                            .and(StringUtils.hasText(kw), w -> w.like(RepairOrder::getOrderNo, kw)
                                    .or().like(RepairOrder::getDeviceName, kw)
                                    .or().like(RepairOrder::getReporterName, kw)
                                    .or().like(RepairOrder::getEngineerName, kw))
                            .orderByDesc(RepairOrder::getId)
                            .last("LIMIT " + limit));
                    List<Map<String, Object>> items = new ArrayList<>();
                    for (RepairOrder o : orders) {
                        items.add(orderItem(o));
                    }
                    r.put("count", items.size());
                    r.put("orders", items);
                    r.put("brief", "查询到 " + items.size() + " 张工单");
                    break;
                }
                case "get_order_detail": {
                    RepairOrder o = requireOrder(text(args, "orderNo"));
                    Map<String, Object> detail = orderItem(o);
                    detail.put("faultDesc", o.getFaultDesc());
                    detail.put("priority", o.getPriority());
                    detail.put("aiReason", o.getAiReason());
                    detail.put("transferCount", o.getTransferCount());
                    detail.put("lastUrgeTime", o.getLastUrgeTime() == null ? null : o.getLastUrgeTime().format(TIME_FMT));
                    detail.put("finishTime", o.getFinishTime() == null ? null : o.getFinishTime().format(TIME_FMT));
                    detail.put("rating", o.getRating());
                    detail.put("ratingComment", o.getRatingComment());
                    List<OperationLog> logs = logMapper.selectList(Wrappers.<OperationLog>lambdaQuery()
                            .eq(OperationLog::getOrderId, o.getId())
                            .orderByDesc(OperationLog::getId).last("LIMIT 6"));
                    List<Map<String, Object>> logItems = new ArrayList<>();
                    for (OperationLog l : logs) {
                        Map<String, Object> lm = new LinkedHashMap<>();
                        lm.put("operator", l.getOperatorName());
                        lm.put("action", l.getAction());
                        lm.put("detail", l.getDetail());
                        lm.put("time", l.getCreateTime() == null ? null : l.getCreateTime().format(TIME_FMT));
                        logItems.add(lm);
                    }
                    detail.put("recentLogs", logItems);
                    List<RepairRecord> records = recordMapper.selectList(Wrappers.<RepairRecord>lambdaQuery()
                            .eq(RepairRecord::getOrderId, o.getId()).orderByAsc(RepairRecord::getId));
                    List<Map<String, Object>> recItems = new ArrayList<>();
                    for (RepairRecord rec : records) {
                        Map<String, Object> rm = new LinkedHashMap<>();
                        rm.put("round", rec.getRepairRound());
                        rm.put("engineerName", rec.getEngineerName());
                        rm.put("rootCause", rec.getRootCause());
                        rm.put("solution", rec.getSolution());
                        rm.put("parts", rec.getParts());
                        recItems.add(rm);
                    }
                    detail.put("repairRecords", recItems);
                    r.put("order", detail);
                    r.put("brief", "查看工单 " + o.getOrderNo() + "（" + statusLabel(o.getStatus()) + "）");
                    break;
                }
                case "list_engineers": {
                    List<User> engineers = enabledEngineers();
                    List<Map<String, Object>> items = new ArrayList<>();
                    for (User e : engineers) {
                        Map<String, Object> em = new LinkedHashMap<>();
                        em.put("id", e.getId());
                        em.put("realName", e.getRealName());
                        em.put("username", e.getUsername());
                        em.put("responsibleCategories", e.getResponsibleCategories());
                        em.put("responsibleArea", e.getResponsibleArea());
                        em.put("activeOrders", activeCount(e.getId()));
                        items.add(em);
                    }
                    r.put("count", items.size());
                    r.put("engineers", items);
                    r.put("brief", "查询到 " + items.size() + " 位启用工程师");
                    break;
                }
                case "recommend_engineers": {
                    RepairOrder o = requireOrder(text(args, "orderNo"));
                    List<Map<String, Object>> recs = enhanceService.recommendEngineers(o.getId());
                    r.put("orderNo", o.getOrderNo());
                    r.put("recommendations", recs);
                    r.put("brief", "工单 " + o.getOrderNo() + " 推荐 " + recs.size() + " 位工程师");
                    break;
                }
                case "list_overdue_orders": {
                    List<RepairOrder> list = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                            .eq(RepairOrder::getOverdue, true)
                            .in(RepairOrder::getStatus, OrderStatus.ACTIVE_STATUSES)
                            .orderByDesc(RepairOrder::getCreateTime)
                            .last("LIMIT 10"));
                    List<Map<String, Object>> items = new ArrayList<>();
                    for (RepairOrder o : list) {
                        Map<String, Object> m = orderItem(o);
                        m.put("overdue", true);
                        items.add(m);
                    }
                    r.put("count", items.size());
                    r.put("orders", items);
                    r.put("brief", "超时未办结 " + items.size() + " 张");
                    break;
                }
                case "get_maintenance_due": {
                    Map<String, Object> summary = enhanceService.maintenanceSummary();
                    List<Map<String, Object>> due = enhanceService.maintenanceDue();
                    List<Map<String, Object>> items = new ArrayList<>();
                    for (Map<String, Object> d : due) {
                        if (items.size() >= 8) {
                            break;
                        }
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("deviceCode", d.get("deviceCode"));
                        m.put("deviceName", d.get("deviceName"));
                        m.put("category", d.get("category"));
                        m.put("location", d.get("location"));
                        m.put("dueDate", String.valueOf(d.get("dueDate")));
                        m.put("daysRemaining", d.get("daysRemaining"));
                        String lv = String.valueOf(d.get("level"));
                        m.put("level", "OVERDUE".equals(lv) ? "已逾期" : ("DUE".equals(lv) ? "7天内到期" : "正常"));
                        items.add(m);
                    }
                    r.put("summary", summary);
                    r.put("devices", items);
                    r.put("brief", "已逾期 " + summary.get("overdue") + " 台，7天内到期 " + summary.get("dueSoon") + " 台");
                    break;
                }
                case "propose_urge": {
                    RepairOrder o = requireOrder(text(args, "orderNo"));
                    if (!Arrays.asList(OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT)
                            .contains(o.getStatus())) {
                        r.put("error", "工单 " + o.getOrderNo() + " 当前为「" + statusLabel(o.getStatus()) + "」，无需催办");
                        break;
                    }
                    String targets = OrderStatus.PENDING_DISPATCH.equals(o.getStatus())
                            ? "全部工程师与管理员"
                            : ("负责工程师 " + (o.getEngineerName() == null ? "" : o.getEngineerName()) + " 与管理员");
                    Map<String, Object> params = new LinkedHashMap<>();
                    params.put("orderId", o.getId());
                    params.put("orderNo", o.getOrderNo());
                    actions.add(action("URGE", "催办工单 " + o.getOrderNo(),
                            "将向" + targets + "发送催办提醒（工单当前状态：" + statusLabel(o.getStatus()) + "）", params));
                    r.put("status", "PENDING_CONFIRM");
                    r.put("brief", "生成催办工单 " + o.getOrderNo() + " 的待确认操作");
                    r.put("message", "已生成催办操作草稿，需用户在界面点击确认后才会执行，请提示用户确认。");
                    break;
                }
                case "propose_dispatch": {
                    RepairOrder o = requireOrder(text(args, "orderNo"));
                    if (!OrderStatus.PENDING_DISPATCH.equals(o.getStatus())) {
                        r.put("error", "工单 " + o.getOrderNo() + " 当前为「" + statusLabel(o.getStatus()) + "」，仅待分派工单可以分派");
                        break;
                    }
                    String engName = text(args, "engineerName");
                    User eng = findEngineerByName(engName);
                    if (eng == null) {
                        List<String> names = new ArrayList<>();
                        for (User e : enabledEngineers()) {
                            names.add(e.getRealName());
                        }
                        r.put("error", "未找到名为「" + engName + "」的启用工程师，可选：" + String.join("、", names));
                        break;
                    }
                    Map<String, Object> params = new LinkedHashMap<>();
                    params.put("orderId", o.getId());
                    params.put("orderNo", o.getOrderNo());
                    params.put("engineerId", eng.getId());
                    params.put("engineerName", eng.getRealName());
                    actions.add(action("DISPATCH", "分派工单 " + o.getOrderNo() + " 给 " + eng.getRealName(),
                            "设备：" + o.getDeviceCode() + " · " + o.getDeviceName() + "；确认后立即分派并通知工程师", params));
                    r.put("status", "PENDING_CONFIRM");
                    r.put("brief", "生成分派工单 " + o.getOrderNo() + " 给 " + eng.getRealName() + " 的待确认操作");
                    r.put("message", "已生成分派操作草稿，需用户在界面点击确认后才会执行，请提示用户确认。");
                    break;
                }
                case "propose_smart_dispatch": {
                    RepairOrder o = requireOrder(text(args, "orderNo"));
                    if (!OrderStatus.PENDING_DISPATCH.equals(o.getStatus())) {
                        r.put("error", "工单 " + o.getOrderNo() + " 当前为「" + statusLabel(o.getStatus()) + "」，仅待分派工单可以智能分派");
                        break;
                    }
                    List<Map<String, Object>> recs = enhanceService.recommendEngineers(o.getId());
                    String extra = "";
                    if (!recs.isEmpty()) {
                        Map<String, Object> best = recs.get(0);
                        extra = "；当前综合评分最高：" + best.get("realName") + "（" + best.get("score") + " 分）";
                    }
                    Map<String, Object> params = new LinkedHashMap<>();
                    params.put("orderId", o.getId());
                    params.put("orderNo", o.getOrderNo());
                    actions.add(action("SMART_DISPATCH", "智能分派工单 " + o.getOrderNo(),
                            "将按「分类 + 区域 + 负载」综合评分自动选出最佳工程师并分派" + extra, params));
                    r.put("status", "PENDING_CONFIRM");
                    r.put("brief", "生成工单 " + o.getOrderNo() + " 智能分派待确认操作");
                    r.put("message", "已生成智能分派操作草稿，需用户在界面点击确认后才会执行，请提示用户确认。");
                    break;
                }
                default:
                    r.put("error", "未知工具：" + name);
            }
        } catch (BizException e) {
            r.put("error", e.getMessage());
        } catch (Exception e) {
            log.warn("[运营助手] 工具 {} 执行失败：{}", name, e.getMessage());
            r.put("error", "查询失败，请稍后重试");
        }
        if (!r.containsKey("brief") && r.containsKey("error")) {
            r.put("brief", String.valueOf(r.get("error")));
        }
        return r;
    }

    // ==================== 本地规则降级 ====================

    /** AI 不可用时的本地规则助手：覆盖概览/工单/超时/工程师/保养/催办/分派等高频问法 */
    private Map<String, Object> fallback(User admin, String message, String prefix) {
        List<Map<String, Object>> actions = new ArrayList<>();
        List<Map<String, Object>> trace = new ArrayList<>();
        String msg = message == null ? "" : message.trim();
        String orderNo = extractOrderNo(msg);
        String reply;
        try {
            if (containsAny(msg, "帮助", "你能做", "怎么用", "可以做什么", "hello", "你好", "您好")) {
                reply = "我是管理端运营助手，可以帮您：\n"
                        + "1. 查概况：「今天整体情况怎么样」「有多少超时工单」\n"
                        + "2. 查工单：「待分派的工单有哪些」「查一下 RO00000005」\n"
                        + "3. 查工程师：「工程师现在谁最忙」\n"
                        + "4. 查保养：「哪些设备快到期保养了」\n"
                        + "5. 发起操作：「催办 RO00000005」「把 RO00000005 分派给王芳」「智能分派 RO00000005」（会先生成待确认卡片）";
                trace.add(simpleTrace("help", "能力说明"));
            } else if (containsAny(msg, "催办", "催一下", "催一催", "提醒")) {
                if (orderNo == null) {
                    reply = "请告诉我要催办的工单编号（如 RO00000005），或先在「工单管理」里确认。";
                } else {
                    RepairOrder o = findOrderByNo(orderNo);
                    if (o == null) {
                        reply = "未找到工单 " + orderNo + "，请核对编号。";
                    } else if (!Arrays.asList(OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT)
                            .contains(o.getStatus())) {
                        reply = "工单 " + o.getOrderNo() + " 当前为「" + statusLabel(o.getStatus()) + "」，无需催办。";
                    } else {
                        String targets = OrderStatus.PENDING_DISPATCH.equals(o.getStatus())
                                ? "全部工程师与管理员"
                                : ("负责工程师 " + (o.getEngineerName() == null ? "" : o.getEngineerName()) + " 与管理员");
                        Map<String, Object> params = new LinkedHashMap<>();
                        params.put("orderId", o.getId());
                        params.put("orderNo", o.getOrderNo());
                        actions.add(action("URGE", "催办工单 " + o.getOrderNo(),
                                "将向" + targets + "发送催办提醒（当前状态：" + statusLabel(o.getStatus()) + "）", params));
                        reply = "已为工单 " + o.getOrderNo() + "（" + o.getDeviceName() + "）生成催办草稿，请在下方卡片点击「确认执行」。";
                    }
                    trace.add(simpleTrace("propose_urge", "解析催办指令"));
                }
            } else if (containsAny(msg, "分派", "派给", "安排", "指派")) {
                if (orderNo == null) {
                    reply = "请告诉我要分派的工单编号（如 RO00000005）。";
                } else {
                    RepairOrder o = findOrderByNo(orderNo);
                    if (o == null) {
                        reply = "未找到工单 " + orderNo + "，请核对编号。";
                    } else if (!OrderStatus.PENDING_DISPATCH.equals(o.getStatus())) {
                        reply = "工单 " + o.getOrderNo() + " 当前为「" + statusLabel(o.getStatus()) + "」，仅待分派工单可以分派。";
                    } else if (containsAny(msg, "智能", "自动", "最佳", "推荐")) {
                        Map<String, Object> params = new LinkedHashMap<>();
                        params.put("orderId", o.getId());
                        params.put("orderNo", o.getOrderNo());
                        actions.add(action("SMART_DISPATCH", "智能分派工单 " + o.getOrderNo(),
                                "按「分类 + 区域 + 负载」综合评分自动选出最佳工程师并分派", params));
                        reply = "已为工单 " + o.getOrderNo() + " 生成智能分派草稿，请在下方卡片点击「确认执行」。";
                    } else {
                        User eng = null;
                        for (User e : enabledEngineers()) {
                            if (msg.contains(e.getRealName())) {
                                eng = e;
                                break;
                            }
                        }
                        if (eng == null) {
                            List<String> names = new ArrayList<>();
                            for (User e : enabledEngineers()) {
                                names.add(e.getRealName());
                            }
                            reply = "请告诉我要分派给哪位工程师，可选：" + String.join("、", names) + "。";
                        } else {
                            Map<String, Object> params = new LinkedHashMap<>();
                            params.put("orderId", o.getId());
                            params.put("orderNo", o.getOrderNo());
                            params.put("engineerId", eng.getId());
                            params.put("engineerName", eng.getRealName());
                            actions.add(action("DISPATCH", "分派工单 " + o.getOrderNo() + " 给 " + eng.getRealName(),
                                    "设备：" + o.getDeviceCode() + " · " + o.getDeviceName() + "；确认后立即分派并通知工程师", params));
                            reply = "已为工单 " + o.getOrderNo() + " 生成分派给 " + eng.getRealName() + " 的草稿，请在下方卡片点击「确认执行」。";
                        }
                    }
                    trace.add(simpleTrace("propose_dispatch", "解析分派指令"));
                }
            } else if (containsAny(msg, "超时")) {
                List<RepairOrder> list = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                        .eq(RepairOrder::getOverdue, true)
                        .in(RepairOrder::getStatus, OrderStatus.ACTIVE_STATUSES)
                        .orderByDesc(RepairOrder::getCreateTime).last("LIMIT 10"));
                StringBuilder sb = new StringBuilder("当前超时未办结工单共 " + list.size() + " 张：");
                for (RepairOrder o : list) {
                    sb.append("\n· ").append(o.getOrderNo()).append("（").append(o.getDeviceName()).append("，")
                            .append(statusLabel(o.getStatus())).append("，")
                            .append(o.getEngineerName() == null ? "未分派" : o.getEngineerName()).append("）");
                }
                reply = sb.toString();
                trace.add(simpleTrace("list_overdue_orders", "查询超时工单"));
            } else if (containsAny(msg, "保养", "维保")) {
                Map<String, Object> sum = enhanceService.maintenanceSummary();
                List<Map<String, Object>> due = enhanceService.maintenanceDue();
                StringBuilder sb = new StringBuilder("设备保养提醒：纳入维保 " + sum.get("total") + " 台，已逾期 "
                        + sum.get("overdue") + " 台，7 天内到期 " + sum.get("dueSoon") + " 台。");
                int n = 0;
                for (Map<String, Object> d : due) {
                    if (n >= 5) {
                        break;
                    }
                    if ("NORMAL".equals(String.valueOf(d.get("level")))) {
                        continue;
                    }
                    sb.append("\n· ").append(d.get("deviceCode")).append(" ").append(d.get("deviceName"))
                            .append("，应维保日期 ").append(d.get("dueDate"))
                            .append("（").append(d.get("daysRemaining")).append(" 天）");
                    n++;
                }
                reply = sb.toString();
                trace.add(simpleTrace("get_maintenance_due", "查询保养到期"));
            } else if (containsAny(msg, "工程师", "谁最忙", "负载", "忙", "在手")) {
                List<User> engineers = enabledEngineers();
                List<String> lines = new ArrayList<>();
                for (User e : engineers) {
                    lines.add(e.getRealName() + "：在手 " + activeCount(e.getId()) + " 单（擅长："
                            + (StringUtils.hasText(e.getResponsibleCategories()) ? e.getResponsibleCategories() : "未设置") + "）");
                }
                reply = "启用工程师 " + engineers.size() + " 位：\n" + String.join("\n", lines);
                trace.add(simpleTrace("list_engineers", "查询工程师负载"));
            } else if (containsAny(msg, "待分派", "待接单", "未分派", "待处理")) {
                List<RepairOrder> list = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                        .eq(RepairOrder::getStatus, OrderStatus.PENDING_DISPATCH)
                        .orderByDesc(RepairOrder::getId).last("LIMIT 10"));
                StringBuilder sb = new StringBuilder("当前待分派工单共 " + list.size() + " 张：");
                for (RepairOrder o : list) {
                    sb.append("\n· ").append(o.getOrderNo()).append("（").append(o.getDeviceCode()).append(" ")
                            .append(o.getDeviceName()).append("，")
                            .append(o.getPriority() == null ? "未定级" : o.getPriority()).append("）");
                }
                reply = sb.toString();
                trace.add(simpleTrace("list_orders", "查询待分派工单"));
            } else if (orderNo != null && containsAny(msg, "详情", "情况", "状态", "查一下", "看看")) {
                RepairOrder o = findOrderByNo(orderNo);
                if (o == null) {
                    reply = "未找到工单 " + orderNo + "，请核对编号。";
                } else {
                    reply = "工单 " + o.getOrderNo() + " 详情：\n"
                            + "· 设备：" + o.getDeviceCode() + " · " + o.getDeviceName() + "（" + o.getLocation() + "）\n"
                            + "· 状态：" + statusLabel(o.getStatus()) + (Boolean.TRUE.equals(o.getOverdue()) ? "（已超时）" : "") + "\n"
                            + "· 报修人：" + o.getReporterName() + "；工程师：" + (o.getEngineerName() == null ? "未分派" : o.getEngineerName()) + "\n"
                            + "· 故障描述：" + o.getFaultDesc() + "\n"
                            + "· 催办次数：" + (o.getUrgeCount() == null ? 0 : o.getUrgeCount())
                            + "；转派次数：" + (o.getTransferCount() == null ? 0 : o.getTransferCount());
                }
                trace.add(simpleTrace("get_order_detail", "查询工单详情"));
            } else if (containsAny(msg, "统计", "概览", "情况", "总体", "多少", "今天", "看板")) {
                Map<String, Object> s = statsService.summary();
                reply = "当前工单概览：\n"
                        + "· 工单总数 " + s.get("total") + "，今日新增 " + s.get("todayNew") + "\n"
                        + "· 待分派 " + s.get("pending") + "，已接单 " + s.get("claimed") + "，待验收 " + s.get("waiting") + "\n"
                        + "· 已完成 " + s.get("completed") + "，已驳回 " + s.get("rejected") + "，已取消 " + s.get("cancelled") + "\n"
                        + "· 超时预警 " + s.get("overdue") + "，平均完成时长 " + s.get("avgCompleteHours") + " 小时\n"
                        + "· 验收通过率 " + s.get("acceptPassRate") + "%，平均服务评分 " + s.get("avgRating") + " 星";
                trace.add(simpleTrace("get_overview", "统计工单概览"));
            } else {
                reply = "我可以帮您查询工单概览、待分派/超时工单、工程师负载、设备保养情况，也可以生成催办/分派操作草稿。\n"
                        + "试试：「今天整体情况怎么样」「待分派的工单有哪些」「工程师现在谁最忙」「催办 RO00000005」「把 RO00000005 分派给王芳」";
                trace.add(simpleTrace("help", "能力说明"));
            }
        } catch (Exception e) {
            log.warn("[运营助手] 本地规则处理失败：{}", e.getMessage());
            reply = "查询时遇到问题，请稍后再试。";
        }
        return buildResult(prefix + reply, actions, trace, "RULE");
    }

    // ==================== 内部工具方法 ====================

    private Map<String, Object> buildResult(String reply, List<Map<String, Object>> actions,
                                            List<Map<String, Object>> toolTrace, String source) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reply", reply);
        m.put("actions", actions);
        m.put("toolCalls", toolTrace);
        m.put("source", source);
        return m;
    }

    private void appendHistory(List<Map<String, Object>> messages, List<Map<String, String>> history) {
        if (history == null || history.isEmpty()) {
            return;
        }
        int from = Math.max(0, history.size() - 12);
        for (int i = from; i < history.size(); i++) {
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

    private JsonNode parseArgs(String argsStr) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(StringUtils.hasText(argsStr) ? argsStr : "{}");
        } catch (Exception e) {
            return new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        }
    }

    private Map<String, Object> action(String type, String title, String summary, Map<String, Object> params) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("id", UUID.randomUUID().toString().substring(0, 8));
        a.put("type", type);
        a.put("title", title);
        a.put("summary", summary);
        a.put("params", params);
        return a;
    }

    private Map<String, Object> simpleTrace(String name, String brief) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("name", name);
        t.put("label", toolLabel(name));
        t.put("brief", brief);
        t.put("ok", true);
        return t;
    }

    private String toolLabel(String name) {
        switch (name == null ? "" : name) {
            case "get_overview": return "统计概览";
            case "list_orders": return "查询工单";
            case "get_order_detail": return "工单详情";
            case "list_engineers": return "工程师负载";
            case "recommend_engineers": return "推荐工程师";
            case "list_overdue_orders": return "超时工单";
            case "get_maintenance_due": return "保养提醒";
            case "propose_urge": return "生成催办草稿";
            case "propose_dispatch": return "生成分派草稿";
            case "propose_smart_dispatch": return "生成智能分派草稿";
            case "help": return "能力说明";
            default: return name == null ? "工具" : name;
        }
    }

    private Map<String, Object> orderItem(RepairOrder o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("orderNo", o.getOrderNo());
        m.put("deviceCode", o.getDeviceCode());
        m.put("deviceName", o.getDeviceName());
        m.put("category", o.getCategory());
        m.put("location", o.getLocation());
        m.put("reporterName", o.getReporterName());
        m.put("engineerName", o.getEngineerName());
        m.put("status", o.getStatus());
        m.put("statusName", statusLabel(o.getStatus()));
        m.put("priority", o.getPriority());
        m.put("overdue", Boolean.TRUE.equals(o.getOverdue()));
        m.put("urgeCount", o.getUrgeCount() == null ? 0 : o.getUrgeCount());
        m.put("createTime", o.getCreateTime() == null ? null : o.getCreateTime().format(TIME_FMT));
        return m;
    }

    private RepairOrder requireOrder(String orderNo) {
        if (!StringUtils.hasText(orderNo)) {
            throw new BizException("缺少工单编号");
        }
        RepairOrder o = findOrderByNo(orderNo.trim());
        if (o == null) {
            throw new BizException("未找到工单 " + orderNo.trim() + "，请核对工单编号");
        }
        return o;
    }

    private RepairOrder findOrderByNo(String orderNo) {
        if (!StringUtils.hasText(orderNo)) {
            return null;
        }
        return orderMapper.selectOne(Wrappers.<RepairOrder>lambdaQuery()
                .eq(RepairOrder::getOrderNo, orderNo.trim().toUpperCase())
                .last("LIMIT 1"));
    }

    private List<User> enabledEngineers() {
        return userMapper.selectList(Wrappers.<User>lambdaQuery()
                .eq(User::getRole, Roles.ENGINEER)
                .eq(User::getEnabled, true)
                .orderByAsc(User::getId));
    }

    private User findEngineerByName(String name) {
        if (!StringUtils.hasText(name)) {
            return null;
        }
        String n = name.trim();
        for (User e : enabledEngineers()) {
            if (n.equals(e.getRealName()) || n.equalsIgnoreCase(e.getUsername())) {
                return e;
            }
        }
        return null;
    }

    private int activeCount(Long engineerId) {
        return orderMapper.selectCount(Wrappers.<RepairOrder>lambdaQuery()
                .eq(RepairOrder::getEngineerId, engineerId)
                .in(RepairOrder::getStatus, Arrays.asList(OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT))).intValue();
    }

    private Long resolveOrderId(Map<String, Object> params) {
        Long id = toLong(params.get("orderId"));
        if (id != null) {
            return id;
        }
        Object no = params.get("orderNo");
        if (no != null) {
            RepairOrder o = findOrderByNo(String.valueOf(no));
            if (o != null) {
                return o.getId();
            }
        }
        throw new BizException("缺少工单参数，请重新发起操作");
    }

    private Long toLong(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        try {
            String s = String.valueOf(v).trim();
            return s.isEmpty() ? null : Long.parseLong(s);
        } catch (Exception e) {
            return null;
        }
    }

    private String extractOrderNo(String msg) {
        Matcher m = ORDER_NO.matcher(msg == null ? "" : msg);
        return m.find() ? m.group().toUpperCase() : null;
    }

    private boolean containsAny(String text, String... keys) {
        if (text == null) {
            return false;
        }
        String lower = text.toLowerCase();
        for (String k : keys) {
            if (lower.contains(k.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    private String text(JsonNode args, String key) {
        if (args == null || args.isNull()) {
            return "";
        }
        JsonNode n = args.path(key);
        return n.isMissingNode() || n.isNull() ? "" : n.asText("").trim();
    }

    private String normalizeStatus(String s) {
        if (!StringUtils.hasText(s)) {
            return "";
        }
        String v = s.trim().toUpperCase();
        if (Arrays.asList("PENDING_DISPATCH", "CLAIMED", "WAITING_ACCEPT", "REJECTED", "COMPLETED", "CANCELLED").contains(v)) {
            return v;
        }
        if (s.contains("待分派") || s.contains("待接单")) return OrderStatus.PENDING_DISPATCH;
        if (s.contains("已接单") || s.contains("维修中")) return OrderStatus.CLAIMED;
        if (s.contains("待验收")) return OrderStatus.WAITING_ACCEPT;
        if (s.contains("已驳回") || s.contains("驳回")) return OrderStatus.REJECTED;
        if (s.contains("已完成") || s.contains("完成")) return OrderStatus.COMPLETED;
        if (s.contains("已取消") || s.contains("取消")) return OrderStatus.CANCELLED;
        return "";
    }

    private int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private String statusLabel(String s) {
        if (s == null) {
            return "-";
        }
        switch (s) {
            case OrderStatus.PENDING_DISPATCH: return "待分派";
            case OrderStatus.CLAIMED: return "已接单";
            case OrderStatus.WAITING_ACCEPT: return "待验收";
            case OrderStatus.REJECTED: return "已驳回";
            case OrderStatus.COMPLETED: return "已完成";
            case OrderStatus.CANCELLED: return "已取消";
            default: return s;
        }
    }

    // ---- JSON Schema 构造辅助 ----

    private Map<String, Object> tool(String name, String desc, Map<String, Object> properties, List<String> required) {
        Map<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", name);
        fn.put("description", desc);
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (required != null && !required.isEmpty()) {
            schema.put("required", required);
        }
        fn.put("parameters", schema);
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("type", "function");
        t.put("function", fn);
        return t;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> props(Object... items) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (Object it : items) {
            if (it instanceof Map) {
                m.putAll((Map<String, Object>) it);
            }
        }
        return m;
    }

    private Map<String, Object> prop(String name, String type, String desc) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", type);
        p.put("description", desc);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(name, p);
        return m;
    }

    private Map<String, Object> propEnum(String name, String desc, String... values) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", "string");
        p.put("description", desc);
        p.put("enum", Arrays.asList(values));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(name, p);
        return m;
    }

    private List<String> required(String... names) {
        return names == null ? Collections.emptyList() : Arrays.asList(names);
    }
}
