package edu.gzit.campusbooklab.controller;

import edu.gzit.campusbooklab.common.ApiResult;
import edu.gzit.campusbooklab.dto.OrderCreateReq;
import edu.gzit.campusbooklab.dto.ReasonReq;
import edu.gzit.campusbooklab.dto.RepairSubmitReq;
import edu.gzit.campusbooklab.dto.ResubmitReq;
import edu.gzit.campusbooklab.entity.OperationLog;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.entity.RepairRecord;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.security.LoginUser;
import edu.gzit.campusbooklab.service.OrderService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 工单接口：报修人 / 工程师 / 详情（数据权限在 Service 层校验） */
@RestController
public class OrderController {

    @Autowired
    private OrderService orderService;
    @Autowired
    private edu.gzit.campusbooklab.service.EnhanceService enhanceService;
    @Autowired
    private edu.gzit.campusbooklab.service.RepairAdviceService repairAdviceService;
    @Autowired
    private edu.gzit.campusbooklab.service.ReporterAssistantService reporterAssistantService;
    @Autowired
    private edu.gzit.campusbooklab.service.RepairSummaryService repairSummaryService;

    // ---------- 报修人员 ----------

    /** 对话式报修助手：状态（AI 是否可用） */
    @GetMapping("/api/reporter/assistant/status")
    public ApiResult<Map<String, Object>> assistantStatus() {
        return ApiResult.ok(reporterAssistantService.status());
    }

    /** 对话式报修助手：一轮对话 → 回复 + 预填表单草稿 + AI 故障定级理由 */
    @PostMapping("/api/reporter/assistant/chat")
    public ApiResult<Map<String, Object>> assistantChat(@AuthenticationPrincipal LoginUser me,
                                                        @RequestBody edu.gzit.campusbooklab.dto.ReporterChatReq req) {
        return ApiResult.ok(reporterAssistantService.chat(toUser(me), req));
    }

    /** 提交报修（含设备合法性校验、重复报修拦截） */
    @PostMapping("/api/orders")
    public ApiResult<RepairOrder> create(@AuthenticationPrincipal LoginUser me, @Validated @RequestBody OrderCreateReq req) {
        User reporter = toUser(me);
        return ApiResult.ok(orderService.create(reporter, req));
    }

    /** 我的工单 */
    @GetMapping("/api/orders/my")
    public ApiResult<List<RepairOrder>> my(@AuthenticationPrincipal LoginUser me) {
        return ApiResult.ok(orderService.listMy(me.getId()));
    }

    /** 确认验收 → 已完成归档 */
    @PostMapping("/api/orders/{id}/accept")
    public ApiResult<Void> accept(@AuthenticationPrincipal LoginUser me, @PathVariable Long id) {
        orderService.accept(toUser(me), id);
        return ApiResult.ok();
    }

    /** 服务评价：已完成工单由报修人打分 */
    @PostMapping("/api/orders/{id}/rate")
    public ApiResult<Void> rate(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                @Validated @RequestBody edu.gzit.campusbooklab.dto.RateReq req) {
        orderService.rate(toUser(me), id, req);
        return ApiResult.ok();
    }

    /** 验收不通过：填写异议理由，工单回流工程师二次维修 */
    @PostMapping("/api/orders/{id}/accept-fail")
    public ApiResult<Void> acceptFail(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                      @Validated @RequestBody ReasonReq req) {
        orderService.acceptFail(toUser(me), id, req);
        return ApiResult.ok();
    }

    /** 取消未接单工单 */
    @PostMapping("/api/orders/{id}/cancel")
    public ApiResult<Void> cancel(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                  @Validated @RequestBody ReasonReq req) {
        orderService.cancel(toUser(me), id, req);
        return ApiResult.ok();
    }

    /** 被驳回后补充信息重新提交 */
    @PostMapping("/api/orders/{id}/resubmit")
    public ApiResult<Void> resubmit(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                    @Validated @RequestBody ResubmitReq req) {
        orderService.resubmit(toUser(me), id, req);
        return ApiResult.ok();
    }

    /** 工单催办：报修人本人或管理员一键催办，通知负责工程师/管理员 */
    @PostMapping("/api/orders/{id}/urge")
    public ApiResult<Map<String, Object>> urge(@AuthenticationPrincipal LoginUser me, @PathVariable Long id) {
        return ApiResult.ok(orderService.urge(toUser(me), id));
    }

    // ---------- 全局搜索 ----------

    /** 全局搜索：工单号 / 设备 / 报修人 一键检索（按角色过滤数据权限） */
    @GetMapping("/api/search")
    public ApiResult<Map<String, Object>> search(@AuthenticationPrincipal LoginUser me,
                                                 @RequestParam(required = false) String keyword) {
        return ApiResult.ok(enhanceService.globalSearch(toUser(me), keyword));
    }

    // ---------- 维修工程师 ----------

    /** 待分派工单池（抢单列表） */
    @GetMapping("/api/orders/pool")
    public ApiResult<List<RepairOrder>> pool() {
        return ApiResult.ok(orderService.listPool());
    }

    /** 分派/名下工单列表 */
    @GetMapping("/api/orders/mine")
    public ApiResult<List<RepairOrder>> mine(@AuthenticationPrincipal LoginUser me) {
        return ApiResult.ok(orderService.listMine(me.getId()));
    }

    /** 抢单/接单 */
    @PostMapping("/api/orders/{id}/claim")
    public ApiResult<Void> claim(@AuthenticationPrincipal LoginUser me, @PathVariable Long id) {
        orderService.claim(toUser(me), id);
        return ApiResult.ok();
    }

    /** 提交维修记录（维修详情、配件、凭证照片）→ 待验收 */
    @PostMapping("/api/orders/{id}/repair")
    public ApiResult<Void> repair(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                  @Validated @RequestBody RepairSubmitReq req) {
        orderService.submitRepair(toUser(me), id, req);
        return ApiResult.ok();
    }

    /** 驳回不合规工单 */
    @PostMapping("/api/orders/{id}/reject")
    public ApiResult<Void> reject(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                  @Validated @RequestBody ReasonReq req) {
        orderService.reject(toUser(me), id, req);
        return ApiResult.ok();
    }

    /** 可接收转派的工程师列表（转派弹窗选择用，含在手负载） */
    @GetMapping("/api/orders/engineers")
    public ApiResult<List<Map<String, Object>>> transferCandidates(@AuthenticationPrincipal LoginUser me) {
        return ApiResult.ok(orderService.transferCandidates(me.getId()));
    }

    /** 工单转派：接单后转交其他工程师协作 */
    @PostMapping("/api/orders/{id}/transfer")
    public ApiResult<Void> transfer(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                    @Validated @RequestBody edu.gzit.campusbooklab.dto.TransferReq req) {
        orderService.transfer(toUser(me), id, req);
        return ApiResult.ok();
    }

    /** AI 维修建议：结合设备档案与历史相似维修案例，给出可能原因、处理步骤与备件（仅工程师/管理员） */
    @GetMapping("/api/orders/{id}/repair-advice")
    public ApiResult<Map<String, Object>> repairAdvice(@AuthenticationPrincipal LoginUser me, @PathVariable Long id) {
        return ApiResult.ok(repairAdviceService.advise(toUser(me), id));
    }

    /** 维修记录自动总结：口述/零散记录 → 故障根因 / 维修方案 / 更换配件 草稿（仅负责工程师/管理员） */
    @PostMapping("/api/orders/{id}/repair-summary")
    public ApiResult<Map<String, Object>> repairSummary(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                                        @RequestBody edu.gzit.campusbooklab.dto.RepairSummaryReq req) {
        return ApiResult.ok(repairSummaryService.summarize(toUser(me), id, req));
    }

    // ---------- 详情（登录即可访问，Service 层做数据权限校验） ----------

    /** 工单详情：工单 + 操作日志 + 维修记录 */
    @GetMapping("/api/orders/{id}")
    public ApiResult<Map<String, Object>> detail(@AuthenticationPrincipal LoginUser me, @PathVariable Long id) {
        RepairOrder order = orderService.getForView(toUser(me), id);
        List<OperationLog> logs = orderService.logs(id);
        List<RepairRecord> records = orderService.records(id);
        Map<String, Object> m = new HashMap<>();
        m.put("order", order);
        m.put("logs", logs);
        m.put("records", records);
        return ApiResult.ok(m);
    }

    /** 兼容包装：转成业务 User（仅取 id/realName） */
    private User toUser(LoginUser me) {
        User u = new User();
        u.setId(me.getId());
        u.setUsername(me.getUsername());
        u.setRealName(me.getRealName());
        u.setRole(me.getRole());
        return u;
    }
}
