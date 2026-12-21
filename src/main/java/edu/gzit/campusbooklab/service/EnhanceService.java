package edu.gzit.campusbooklab.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.gzit.campusbooklab.common.BizException;
import edu.gzit.campusbooklab.common.OrderStatus;
import edu.gzit.campusbooklab.common.Roles;
import edu.gzit.campusbooklab.dto.MaintenanceReq;
import edu.gzit.campusbooklab.entity.Device;
import edu.gzit.campusbooklab.entity.DeviceMaintenance;
import edu.gzit.campusbooklab.entity.OperationLog;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.DeviceMaintenanceMapper;
import edu.gzit.campusbooklab.mapper.DeviceMapper;
import edu.gzit.campusbooklab.mapper.OperationLogMapper;
import edu.gzit.campusbooklab.mapper.RepairOrderMapper;
import edu.gzit.campusbooklab.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 增强功能服务：
 * 1) 设备保养提醒（复用维保周期字段，计算应维保日期）
 * 2) 智能派单推荐（按负责分类/区域/负载综合打分）
 * 3) 操作审计日志（分页 + 多维筛选）
 */
@Service
public class EnhanceService {

    @Autowired private DeviceMapper deviceMapper;
    @Autowired private DeviceMaintenanceMapper maintenanceMapper;
    @Autowired private RepairOrderMapper orderMapper;
    @Autowired private UserMapper userMapper;
    @Autowired private OperationLogMapper logMapper;
    @Autowired private UserService userService;

    // ==================== 设备保养提醒 ====================

    /** 设备下次应维保日期：以最近维保日为准，否则以建档日为准 */
    private LocalDate nextDueDate(Device d) {
        if (d.getMaintenanceCycleMonths() == null || d.getMaintenanceCycleMonths() <= 0) {
            return null;
        }
        LocalDate base = d.getLastMaintenanceDate() != null
                ? d.getLastMaintenanceDate()
                : (d.getCreateTime() != null ? d.getCreateTime().toLocalDate() : LocalDate.now());
        return base.plusMonths(d.getMaintenanceCycleMonths());
    }

    /** 保养到期设备列表：返回全部有周期设备的状态（OVERDUE 已逾期 / DUE 7天内 / NORMAL） */
    public List<Map<String, Object>> maintenanceDue() {
        LocalDate today = LocalDate.now();
        List<Device> devices = deviceMapper.selectList(Wrappers.<Device>lambdaQuery()
                .eq(Device::getStatus, "NORMAL").orderByAsc(Device::getDeviceCode));
        List<Map<String, Object>> result = new ArrayList<>();
        for (Device d : devices) {
            LocalDate due = nextDueDate(d);
            if (due == null) continue;
            long days = java.time.temporal.ChronoUnit.DAYS.between(today, due); // 负数=已逾期
            String level = days < 0 ? "OVERDUE" : (days <= 7 ? "DUE" : "NORMAL");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.getId());
            m.put("deviceCode", d.getDeviceCode());
            m.put("deviceName", d.getDeviceName());
            m.put("category", d.getCategory());
            m.put("location", d.getLocation());
            m.put("ownerDept", d.getOwnerDept());
            m.put("cycleMonths", d.getMaintenanceCycleMonths());
            m.put("lastMaintenanceDate", d.getLastMaintenanceDate());
            m.put("dueDate", due);
            m.put("daysRemaining", days);
            m.put("level", level);
            result.add(m);
        }
        // 逾期优先，其次即将到期，再正常
        result.sort(Comparator.comparingLong(m -> {
            String lv = (String) m.get("level");
            long order = "OVERDUE".equals(lv) ? 0 : ("DUE".equals(lv) ? 1 : 2);
            return order * 100000L + ((Long) m.get("daysRemaining"));
        }));
        return result;
    }

    /** 保养概览统计 */
    public Map<String, Object> maintenanceSummary() {
        List<Map<String, Object>> list = maintenanceDue();
        long overdue = list.stream().filter(m -> "OVERDUE".equals(m.get("level"))).count();
        long due = list.stream().filter(m -> "DUE".equals(m.get("level"))).count();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", list.size());
        m.put("overdue", overdue);
        m.put("dueSoon", due);
        return m;
    }

    /** 登记一次保养：更新设备最近维保日 + 写保养记录 + 清缓存 */
    public void recordMaintenance(Long deviceId, MaintenanceReq req, String operatorName) {
        Device d = deviceMapper.selectById(deviceId);
        if (d == null) throw new BizException("设备不存在");
        DeviceMaintenance rec = new DeviceMaintenance();
        rec.setDeviceId(deviceId);
        rec.setDeviceCode(d.getDeviceCode());
        rec.setDeviceName(d.getDeviceName());
        rec.setMaintainDate(req.getMaintainDate());
        rec.setOperatorName(StringUtils.hasText(req.getOperatorName()) ? req.getOperatorName() : operatorName);
        rec.setContent(req.getContent());
        maintenanceMapper.insert(rec);
        d.setLastMaintenanceDate(req.getMaintainDate());
        d.setUpdateTime(LocalDateTime.now());
        deviceMapper.updateById(d);
        clearDeviceCache();
    }

    /** 某设备的保养历史 */
    public List<DeviceMaintenance> maintenanceHistory(Long deviceId) {
        return maintenanceMapper.selectList(Wrappers.<DeviceMaintenance>lambdaQuery()
                .eq(DeviceMaintenance::getDeviceId, deviceId)
                .orderByDesc(DeviceMaintenance::getMaintainDate));
    }

    private void clearDeviceCache() {
        try {
            org.springframework.cache.Cache cache = cacheManager.getCache("devices");
            if (cache != null) cache.clear();
        } catch (Exception ignored) { }
    }
    @Autowired private org.springframework.cache.CacheManager cacheManager;

    // ==================== 智能派单推荐 ====================

    /** 对指定工单计算工程师推荐得分：分类40 + 区域30 + 负载30 */
    public List<Map<String, Object>> recommendEngineers(Long orderId) {
        RepairOrder o = orderMapper.selectById(orderId);
        if (o == null) throw new BizException("工单不存在");
        // 直接查库，避免 @Cacheable 经 Redis 反序列化后变成 LinkedHashMap 导致类型强转失败
        List<User> engineers = userMapper.selectList(Wrappers.<User>lambdaQuery()
                .eq(User::getRole, Roles.ENGINEER)
                .eq(User::getEnabled, true)
                .orderByAsc(User::getId));
        List<Map<String, Object>> result = new ArrayList<>();
        for (User e : engineers) {
            int score = 0;
            List<String> reasons = new ArrayList<>();
            // 分类匹配
            if (StringUtils.hasText(o.getCategory()) && StringUtils.hasText(e.getResponsibleCategories())) {
                List<String> cats = Arrays.stream(e.getResponsibleCategories().split("[,，]"))
                        .map(String::trim).collect(Collectors.toList());
                if (cats.contains(o.getCategory().trim())) {
                    score += 40;
                    reasons.add("擅长分类：" + o.getCategory());
                }
            }
            // 区域匹配
            if (StringUtils.hasText(o.getLocation()) && StringUtils.hasText(e.getResponsibleArea())) {
                String area = e.getResponsibleArea().trim();
                if (o.getLocation().contains(area)) {
                    score += 30;
                    reasons.add("负责区域：" + area);
                }
            }
            // 负载（活跃工单越少分越高，最多 30）
            int active = orderMapper.selectCount(Wrappers.<RepairOrder>lambdaQuery()
                    .eq(RepairOrder::getEngineerId, e.getId())
                    .in(RepairOrder::getStatus, Arrays.asList(OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT))).intValue();
            int loadScore = (int) Math.max(0, 30 - active * 10);
            score += loadScore;
            reasons.add("当前在手 " + active + " 单");

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.getId());
            m.put("realName", e.getRealName());
            m.put("username", e.getUsername());
            m.put("responsibleCategories", e.getResponsibleCategories());
            m.put("responsibleArea", e.getResponsibleArea());
            m.put("activeOrders", active);
            m.put("score", score);
            m.put("reasons", reasons);
            result.add(m);
        }
        result.sort(Comparator.comparingInt((Map<String, Object> m) -> (Integer) m.get("score")).reversed());
        return result;
    }

    /** 一键智能分派：取推荐第一名 */
    public Map<String, Object> smartDispatch(Long orderId, String operatorName) {
        List<Map<String, Object>> recs = recommendEngineers(orderId);
        if (recs.isEmpty()) throw new BizException("没有可用的维修工程师");
        Map<String, Object> best = recs.get(0);
        Long engineerId = ((Number) best.get("id")).longValue();
        RepairOrder o = orderMapper.selectById(orderId);
        if (o == null) throw new BizException("工单不存在");
        if (!OrderStatus.PENDING_DISPATCH.equals(o.getStatus())) {
            throw new BizException("仅【待分派】状态的工单可以智能分派");
        }
        User eng = userMapper.selectById(engineerId);
        int rows = orderMapper.update(null, Wrappers.<RepairOrder>lambdaUpdate()
                .eq(RepairOrder::getId, orderId)
                .eq(RepairOrder::getStatus, OrderStatus.PENDING_DISPATCH)
                .set(RepairOrder::getStatus, OrderStatus.CLAIMED)
                .set(RepairOrder::getEngineerId, engineerId)
                .set(RepairOrder::getEngineerName, eng.getRealName()));
        if (rows == 0) throw new BizException("工单状态已变更，请刷新后重试");
        OperationLog l = new OperationLog();
        l.setOrderId(orderId);
        l.setOperatorName(operatorName == null ? "系统" : operatorName);
        l.setAction("SMART_DISPATCH");
        l.setDetail("智能分派给 " + eng.getRealName() + "（匹配分 " + best.get("score") + "：" + best.get("reasons") + "）");
        l.setFromStatus(OrderStatus.PENDING_DISPATCH);
        l.setToStatus(OrderStatus.CLAIMED);
        logMapper.insert(l);
        notifyDispatch(orderId, o.getOrderNo(), engineerId);
        return best;
    }

    private void notifyDispatch(Long orderId, String orderNo, Long engineerId) {
        try {
            notifyService.publish("smart.dispatch", orderId, orderNo, "新工单智能分派给您",
                    "工单 " + orderNo + " 已按智能匹配规则分派给您，请及时处理",
                    java.util.Collections.singletonList(engineerId));
        } catch (Exception ignored) { }
    }
    @Autowired private NotifyService notifyService;

    // ==================== 操作审计日志 ====================

    /** 操作审计日志分页查询：支持关键字/动作/工单号筛选 */
    public com.baomidou.mybatisplus.extension.plugins.pagination.Page<OperationLog> auditLogs(
            String keyword, String action, String orderNo, int page, int size) {
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<OperationLog> p =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size);
        // 先按工单号解析出 orderId 列表
        List<Long> orderIds = null;
        if (StringUtils.hasText(orderNo)) {
            orderIds = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                            .like(RepairOrder::getOrderNo, orderNo))
                    .stream().map(RepairOrder::getId).collect(Collectors.toList());
            if (orderIds.isEmpty()) {
                return p;
            }
        }
        final List<Long> ids = orderIds;
        return logMapper.selectPage(p, Wrappers.<OperationLog>lambdaQuery()
                .in(ids != null, OperationLog::getOrderId, ids == null ? java.util.Collections.emptyList() : ids)
                .eq(StringUtils.hasText(action), OperationLog::getAction, action)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(OperationLog::getOperatorName, keyword)
                        .or().like(OperationLog::getDetail, keyword))
                .orderByDesc(OperationLog::getId));
    }

    /** 审计日志动作字典（供前端展示） */
    public Map<String, String> actionDict() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("CREATE", "提交报修");
        m.put("CLAIM", "接单");
        m.put("REPAIR_SUBMIT", "维修提交");
        m.put("ACCEPT", "验收通过");
        m.put("ACCEPT_FAIL", "验收不通过");
        m.put("REJECT", "驳回");
        m.put("RESUBMIT", "重新提交");
        m.put("CANCEL", "报修人取消");
        m.put("DISPATCH", "手动分派");
        m.put("SMART_DISPATCH", "智能分派");
        m.put("TRANSFER", "工单转派");
        m.put("URGE", "工单催办");
        m.put("FORCE_CANCEL", "强制取消");
        m.put("OVERDUE", "超时预警");
        m.put("RATE", "服务评价");
        return m;
    }

    // ==================== 全局搜索 ====================

    /**
     * 全局搜索：工单号 / 设备 / 报修人 一键检索
     * 工单按角色做数据权限过滤（报修人仅检索自己的工单）；报修人账号列表仅管理员可检索
     */
    public Map<String, Object> globalSearch(User me, String keyword) {
        String kw = keyword == null ? "" : keyword.trim();
        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> orders = new ArrayList<>();
        List<Map<String, Object>> devices = new ArrayList<>();
        List<Map<String, Object>> users = new ArrayList<>();
        result.put("orders", orders);
        result.put("devices", devices);
        result.put("users", users);
        if (!StringUtils.hasText(kw)) {
            return result;
        }

        // 1) 工单：工单号 / 设备编号 / 设备名称 / 报修人 / 联系方式 / 工程师
        boolean isReporter = Roles.REPORTER.equals(me.getRole());
        List<RepairOrder> orderList = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                .eq(isReporter, RepairOrder::getReporterId, me.getId())
                .and(w -> w.like(RepairOrder::getOrderNo, kw)
                        .or().like(RepairOrder::getDeviceCode, kw)
                        .or().like(RepairOrder::getDeviceName, kw)
                        .or().like(RepairOrder::getReporterName, kw)
                        .or().like(RepairOrder::getContact, kw)
                        .or().like(RepairOrder::getEngineerName, kw))
                .orderByDesc(RepairOrder::getId)
                .last("LIMIT 8"));
        for (RepairOrder o : orderList) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o.getId());
            m.put("orderNo", o.getOrderNo());
            m.put("deviceCode", o.getDeviceCode());
            m.put("deviceName", o.getDeviceName());
            m.put("reporterName", o.getReporterName());
            m.put("engineerName", o.getEngineerName());
            m.put("status", o.getStatus());
            m.put("priority", o.getPriority());
            m.put("location", o.getLocation());
            m.put("createTime", o.getCreateTime());
            orders.add(m);
        }

        // 2) 设备台账：编号 / 名称 / 分类 / 位置 / 归属
        List<Device> deviceList = deviceMapper.selectList(Wrappers.<Device>lambdaQuery()
                .and(w -> w.like(Device::getDeviceCode, kw)
                        .or().like(Device::getDeviceName, kw)
                        .or().like(Device::getCategory, kw)
                        .or().like(Device::getLocation, kw)
                        .or().like(Device::getOwnerDept, kw))
                .orderByAsc(Device::getDeviceCode)
                .last("LIMIT 6"));
        for (Device d : deviceList) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.getId());
            m.put("deviceCode", d.getDeviceCode());
            m.put("deviceName", d.getDeviceName());
            m.put("category", d.getCategory());
            m.put("location", d.getLocation());
            m.put("ownerDept", d.getOwnerDept());
            m.put("status", d.getStatus());
            m.put("purchaseInfo", d.getPurchaseInfo());
            m.put("maintenanceCycleMonths", d.getMaintenanceCycleMonths());
            m.put("lastMaintenanceDate", d.getLastMaintenanceDate());
            devices.add(m);
        }

        // 3) 人员（仅管理员可检索）：账号 / 姓名 / 电话
        if (Roles.ADMIN.equals(me.getRole())) {
            List<User> userList = userMapper.selectList(Wrappers.<User>lambdaQuery()
                    .and(w -> w.like(User::getUsername, kw)
                            .or().like(User::getRealName, kw)
                            .or().like(User::getPhone, kw))
                    .orderByAsc(User::getId)
                    .last("LIMIT 6"));
            for (User u : userList) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", u.getId());
                m.put("username", u.getUsername());
                m.put("realName", u.getRealName());
                m.put("role", u.getRole());
                m.put("phone", u.getPhone());
                m.put("enabled", u.getEnabled());
                m.put("responsibleCategories", u.getResponsibleCategories());
                m.put("responsibleArea", u.getResponsibleArea());
                users.add(m);
            }
        }
        return result;
    }

    /** 动作标签配色（前端复用） */
    public static String actionTag(String action) {
        if (action == null) return "info";
        if (Arrays.asList("CREATE", "DISPATCH", "SMART_DISPATCH", "TRANSFER", "CLAIM").contains(action)) return "primary";
        if (Arrays.asList("ACCEPT", "REPAIR_SUBMIT", "RATE").contains(action)) return "success";
        if (Arrays.asList("REJECT", "CANCEL", "FORCE_CANCEL", "ACCEPT_FAIL", "OVERDUE").contains(action)) return "danger";
        return "warning";
    }
}
