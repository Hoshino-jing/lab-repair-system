package edu.gzit.campusbooklab.controller;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import edu.gzit.campusbooklab.common.ApiResult;
import edu.gzit.campusbooklab.dto.AgentChatReq;
import edu.gzit.campusbooklab.dto.AgentConfirmReq;
import edu.gzit.campusbooklab.dto.DeviceReq;
import edu.gzit.campusbooklab.dto.DispatchReq;
import edu.gzit.campusbooklab.dto.JobCronReq;
import edu.gzit.campusbooklab.dto.JobToggleReq;
import edu.gzit.campusbooklab.dto.ReasonReq;
import edu.gzit.campusbooklab.dto.UserReq;
import edu.gzit.campusbooklab.entity.Device;
import edu.gzit.campusbooklab.entity.Notification;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.entity.ScheduledJob;
import edu.gzit.campusbooklab.entity.ScheduledJobLog;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.NotificationMapper;
import edu.gzit.campusbooklab.mapper.RepairOrderMapper;
import edu.gzit.campusbooklab.security.LoginUser;
import edu.gzit.campusbooklab.service.AdminAgentService;
import edu.gzit.campusbooklab.service.DeviceService;
import edu.gzit.campusbooklab.service.FaultLevelService;
import edu.gzit.campusbooklab.service.JobSchedulerService;
import edu.gzit.campusbooklab.service.OrderService;
import edu.gzit.campusbooklab.service.StatsService;
import edu.gzit.campusbooklab.service.UserService;
import edu.gzit.campusbooklab.task.TimeoutChecker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理员接口：全部工单/手动分派/强制取消、设备台账、人员管理、
 * 统计报表与导出、超时预警、通知记录
 */
@RestController
public class AdminController {

    @Autowired
    private OrderService orderService;
    @Autowired
    private DeviceService deviceService;
    @Autowired
    private UserService userService;
    @Autowired
    private StatsService statsService;
    @Autowired
    private RepairOrderMapper orderMapper;
    @Autowired
    private NotificationMapper notificationMapper;
    @Autowired
    private TimeoutChecker timeoutChecker;
    @Autowired
    private FaultLevelService faultLevelService;
    @Autowired
    private edu.gzit.campusbooklab.service.EnhanceService enhanceService;
    @Autowired
    private JobSchedulerService jobSchedulerService;
    @Autowired
    private AdminAgentService adminAgentService;

    // ==================== 工单管理 ====================

    /** 全部工单分页查询（状态/关键字筛选） */
    @GetMapping("/api/admin/orders")
    public ApiResult<Page<RepairOrder>> orders(@RequestParam(required = false) String status,
                                               @RequestParam(required = false) String keyword,
                                               @RequestParam(defaultValue = "1") int page,
                                               @RequestParam(defaultValue = "10") int size) {
        return ApiResult.ok(orderService.adminPage(status, keyword, page, size));
    }

    /** 超时预警工单列表 */
    @GetMapping("/api/admin/overdue")
    public ApiResult<List<RepairOrder>> overdue() {
        return ApiResult.ok(orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                .eq(RepairOrder::getOverdue, true)
                .orderByDesc(RepairOrder::getUpdateTime)));
    }

    /** 手动分派工单 */
    @PostMapping("/api/admin/orders/{id}/dispatch")
    public ApiResult<Void> dispatch(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                    @Validated @RequestBody DispatchReq req) {
        orderService.dispatch(toUser(me), id, req.getEngineerId());
        return ApiResult.ok();
    }

    /** 强制取消异常工单 */
    @PostMapping("/api/admin/orders/{id}/force-cancel")
    public ApiResult<Void> forceCancel(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                       @Validated @RequestBody ReasonReq req) {
        orderService.forceCancel(toUser(me), id, req);
        return ApiResult.ok();
    }

    /** 智能派单推荐：按分类/区域/负载综合打分（不执行） */
    @GetMapping("/api/admin/orders/{id}/recommend")
    public ApiResult<List<Map<String, Object>>> recommend(@PathVariable Long id) {
        return ApiResult.ok(enhanceService.recommendEngineers(id));
    }

    /** 一键智能分派：取推荐第一名 */
    @PostMapping("/api/admin/orders/{id}/smart-dispatch")
    public ApiResult<Map<String, Object>> smartDispatch(@AuthenticationPrincipal LoginUser me, @PathVariable Long id) {
        return ApiResult.ok(enhanceService.smartDispatch(id, me.getRealName()));
    }

    /** 手动触发超时检测 */
    @PostMapping("/api/admin/timeout/check")
    public ApiResult<Map<String, Object>> timeoutCheck() {
        int marked = timeoutChecker.check();
        Map<String, Object> m = new HashMap<>();
        m.put("marked", marked);
        m.put("checkTime", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        return ApiResult.ok(m);
    }

    /** AI 补判历史工单故障等级 */
    @PostMapping("/api/admin/orders/judge-priority")
    public ApiResult<Map<String, Object>> judgePriority() {
        // 补判所有工单（包括已有默认值的）
        List<RepairOrder> orders = orderMapper.selectList(null);
        int success = 0;
        int failed = 0;
        for (RepairOrder o : orders) {
            try {
                Device device = o.getDeviceId() != null ? deviceService.getById(o.getDeviceId()) : null;
                FaultLevelService.FaultLevelResult result = faultLevelService.judge(device, o.getFaultDesc(), o.getDeviceCode());
                o.setPriority(result.getLevel());
                orderMapper.updateById(o);
                success++;
            } catch (Exception e) {
                failed++;
            }
        }
        Map<String, Object> m = new HashMap<>();
        m.put("total", orders.size());
        m.put("success", success);
        m.put("failed", failed);
        return ApiResult.ok(m);
    }

    /** 可分派的工程师列表 */
    @GetMapping("/api/admin/engineers")
    public ApiResult<List<User>> engineers() {
        // 复制对象后再脱敏，避免修改 @Cacheable 缓存中的实例
        List<User> list = userService.enabledEngineers().stream().map(src -> {
            User u = new User();
            org.springframework.beans.BeanUtils.copyProperties(src, u);
            u.setPassword(null); // 不回传密码（含 BCrypt 哈希）
            return u;
        }).collect(java.util.stream.Collectors.toList());
        return ApiResult.ok(list);
    }

    // ==================== 设备台账 ====================

    @GetMapping("/api/admin/devices")
    public ApiResult<List<Device>> devices(@RequestParam(required = false) String keyword) {
        return ApiResult.ok(deviceService.adminList(keyword));
    }

    @PostMapping("/api/admin/devices")
    public ApiResult<Device> addDevice(@Validated @RequestBody DeviceReq req) {
        return ApiResult.ok(deviceService.add(req));
    }

    @PutMapping("/api/admin/devices/{id}")
    public ApiResult<Device> updateDevice(@PathVariable Long id, @Validated @RequestBody DeviceReq req) {
        return ApiResult.ok(deviceService.update(id, req));
    }

    @DeleteMapping("/api/admin/devices/{id}")
    public ApiResult<Void> deleteDevice(@PathVariable Long id) {
        deviceService.delete(id);
        return ApiResult.ok();
    }

    // ==================== 设备保养提醒 ====================

    /** 保养到期设备列表 */
    @GetMapping("/api/admin/maintenance/due")
    public ApiResult<List<Map<String, Object>>> maintenanceDue() {
        return ApiResult.ok(enhanceService.maintenanceDue());
    }

    /** 保养概览统计 */
    @GetMapping("/api/admin/maintenance/summary")
    public ApiResult<Map<String, Object>> maintenanceSummary() {
        return ApiResult.ok(enhanceService.maintenanceSummary());
    }

    /** 登记保养 */
    @PostMapping("/api/admin/devices/{id}/maintain")
    public ApiResult<Void> maintain(@AuthenticationPrincipal LoginUser me, @PathVariable Long id,
                                    @Validated @RequestBody edu.gzit.campusbooklab.dto.MaintenanceReq req) {
        enhanceService.recordMaintenance(id, req, me.getRealName());
        return ApiResult.ok();
    }

    /** 设备保养历史 */
    @GetMapping("/api/admin/devices/{id}/maintenance")
    public ApiResult<List<edu.gzit.campusbooklab.entity.DeviceMaintenance>> maintenanceHistory(@PathVariable Long id) {
        return ApiResult.ok(enhanceService.maintenanceHistory(id));
    }

    // ==================== 人员管理 ====================

    @GetMapping("/api/admin/users")
    public ApiResult<List<User>> users(@RequestParam(required = false) String role) {
        List<User> list = userService.adminList(role);
        // 不回传密码
        list.forEach(u -> u.setPassword(null));
        return ApiResult.ok(list);
    }

    @PostMapping("/api/admin/users")
    public ApiResult<User> addUser(@Validated @RequestBody UserReq req) {
        User u = userService.add(req);
        u.setPassword(null);
        return ApiResult.ok(u);
    }

    @PutMapping("/api/admin/users/{id}/status")
    public ApiResult<Void> updateUserStatus(@PathVariable Long id, @RequestParam boolean enabled) {
        userService.updateStatus(id, enabled);
        return ApiResult.ok();
    }

    // ==================== 统计报表 ====================

    @GetMapping("/api/stats/summary")
    public ApiResult<Map<String, Object>> summary() {
        return ApiResult.ok(statsService.summary());
    }

    @GetMapping("/api/stats/category")
    public ApiResult<Map<String, Long>> category() {
        return ApiResult.ok(statsService.categoryStats());
    }

    @GetMapping("/api/stats/trend")
    public ApiResult<List<Map<String, Object>>> trend() {
        return ApiResult.ok(statsService.trend());
    }

    /** 导出全部工单 CSV 报表 */
    @GetMapping("/api/admin/export")
    public ResponseEntity<byte[]> export() {
        String csv = statsService.exportCsv();
        String fileName = "repair-orders-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")) + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + fileName)
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(csv.getBytes(StandardCharsets.UTF_8));
    }

    // ==================== 操作审计日志 ====================

    /** 审计日志分页查询 */
    @GetMapping("/api/admin/audit-logs")
    public ApiResult<Page<edu.gzit.campusbooklab.entity.OperationLog>> auditLogs(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String orderNo,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ApiResult.ok(enhanceService.auditLogs(keyword, action, orderNo, page, size));
    }

    /** 审计动作字典 */
    @GetMapping("/api/admin/audit-actions")
    public ApiResult<Map<String, String>> auditActions() {
        return ApiResult.ok(enhanceService.actionDict());
    }

    // ==================== 任务调度中心 ====================

    /** 定时任务列表（含下次执行时间、上次执行结果） */
    @GetMapping("/api/admin/jobs")
    public ApiResult<List<ScheduledJob>> jobs() {
        return ApiResult.ok(jobSchedulerService.listJobs());
    }

    /** 修改任务 Cron 表达式（立即重新注册） */
    @PutMapping("/api/admin/jobs/{id}/cron")
    public ApiResult<ScheduledJob> updateJobCron(@PathVariable Long id,
                                                 @Validated @RequestBody JobCronReq req) {
        return ApiResult.ok(jobSchedulerService.updateCron(id, req));
    }

    /** 启用 / 停用任务 */
    @PutMapping("/api/admin/jobs/{id}/enabled")
    public ApiResult<ScheduledJob> toggleJob(@PathVariable Long id,
                                             @Validated @RequestBody JobToggleReq req) {
        return ApiResult.ok(jobSchedulerService.toggle(id, req));
    }

    /** 立即执行任务（同步返回结果） */
    @PostMapping("/api/admin/jobs/{id}/run")
    public ApiResult<Map<String, Object>> runJob(@PathVariable Long id) {
        return ApiResult.ok(jobSchedulerService.runNow(id));
    }

    /** 任务执行记录（最近 50 条） */
    @GetMapping("/api/admin/jobs/{id}/logs")
    public ApiResult<List<ScheduledJobLog>> jobLogs(@PathVariable Long id) {
        return ApiResult.ok(jobSchedulerService.logs(id));
    }

    // ==================== 智能运营助手（Agent） ====================

    /** AI 助手状态：是否已配置模型（未配置时前端降级为本地规则助手） */
    @GetMapping("/api/admin/agent/status")
    public ApiResult<Map<String, Object>> agentStatus() {
        return ApiResult.ok(adminAgentService.status());
    }

    /** 运营助手对话：模型自动调用只读工具查询，写操作返回待确认卡片 */
    @PostMapping("/api/admin/agent/chat")
    public ApiResult<Map<String, Object>> agentChat(@AuthenticationPrincipal LoginUser me,
                                                    @Validated @RequestBody AgentChatReq req) {
        return ApiResult.ok(adminAgentService.chat(toUser(me), req.getMessage(), req.getHistory()));
    }

    /** 确认执行助手生成的待办操作（催办/分派/智能分派） */
    @PostMapping("/api/admin/agent/confirm")
    public ApiResult<Map<String, Object>> agentConfirm(@AuthenticationPrincipal LoginUser me,
                                                       @RequestBody AgentConfirmReq req) {
        return ApiResult.ok(adminAgentService.confirm(toUser(me), req));
    }

    // ==================== 通知记录 ====================

    @GetMapping("/api/admin/notifications")
    public ApiResult<Page<Notification>> notifications(@RequestParam(defaultValue = "1") int page,
                                                       @RequestParam(defaultValue = "10") int size) {
        return ApiResult.ok(notificationMapper.selectPage(new Page<>(page, size),
                Wrappers.<Notification>lambdaQuery().orderByDesc(Notification::getId)));
    }

    private User toUser(LoginUser me) {
        User u = new User();
        u.setId(me.getId());
        u.setUsername(me.getUsername());
        u.setRealName(me.getRealName());
        u.setRole(me.getRole());
        return u;
    }
}
