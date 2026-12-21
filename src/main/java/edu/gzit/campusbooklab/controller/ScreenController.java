package edu.gzit.campusbooklab.controller;

import edu.gzit.campusbooklab.common.ApiResult;
import edu.gzit.campusbooklab.common.OrderStatus;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.mapper.RepairOrderMapper;
import edu.gzit.campusbooklab.service.EnhanceService;
import edu.gzit.campusbooklab.service.StatsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 数据可视化大屏专用接口（只读聚合 / 脱敏 / 无需登录）。
 * 供投屏展示使用，仅返回统计类数据，不包含手机号、报修人等隐私字段。
 * 统计口径统一复用 StatsService（管理端看板）与 EnhanceService（保养提醒），保证大屏与后台数据同步。
 */
@RestController
public class ScreenController {

    @Autowired
    private RepairOrderMapper orderMapper;
    @Autowired
    private StatsService statsService;
    @Autowired
    private EnhanceService enhanceService;

    /** 大屏一次性聚合数据 */
    @GetMapping("/api/screen/data")
    public ApiResult<Map<String, Object>> data() {
        List<RepairOrder> all = orderMapper.selectList(null);
        // 与管理端「统计看板」共用同一套汇总口径，避免大屏与后台数字不一致
        Map<String, Object> summary = statsService.summary();
        Map<String, Object> maint = enhanceService.maintenanceSummary();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updateTime", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));

        // ===== KPI（与管理端看板同源）=====
        Map<String, Long> byStatus = all.stream().collect(Collectors.groupingBy(
                RepairOrder::getStatus, Collectors.counting()));
        long claimed = byStatus.getOrDefault(OrderStatus.CLAIMED, 0L);
        long waiting = byStatus.getOrDefault(OrderStatus.WAITING_ACCEPT, 0L);

        Map<String, Object> kpi = new LinkedHashMap<>();
        kpi.put("total", summary.get("total"));
        kpi.put("todayNew", summary.get("todayNew"));
        kpi.put("pending", summary.get("pending"));
        kpi.put("claimed", claimed);
        kpi.put("waiting", waiting);
        kpi.put("processing", claimed + waiting);           // 处理中 = 已接单 + 待验收
        kpi.put("completed", summary.get("completed"));
        kpi.put("rejected", summary.get("rejected"));
        kpi.put("cancelled", summary.get("cancelled"));
        kpi.put("overdue", summary.get("overdue"));
        kpi.put("avgCompleteHours", summary.get("avgCompleteHours"));
        kpi.put("acceptPassRate", summary.get("acceptPassRate"));
        kpi.put("avgRating", summary.get("avgRating"));
        kpi.put("ratedCount", summary.get("ratedCount"));
        kpi.put("maintOverdue", maint.get("overdue"));
        kpi.put("maintDueSoon", maint.get("dueSoon"));
        kpi.put("maintTotal", maint.get("total"));
        result.put("kpi", kpi);

        // ===== 状态分布（环形图，与管理端 byStatus 一一对应）=====
        List<Map<String, Object>> statusDist = new ArrayList<>();
        addPair(statusDist, "待分派", byStatus.getOrDefault(OrderStatus.PENDING_DISPATCH, 0L));
        addPair(statusDist, "已接单", claimed);
        addPair(statusDist, "待验收", waiting);
        addPair(statusDist, "已完成", byStatus.getOrDefault(OrderStatus.COMPLETED, 0L));
        addPair(statusDist, "已驳回", byStatus.getOrDefault(OrderStatus.REJECTED, 0L));
        addPair(statusDist, "已取消", byStatus.getOrDefault(OrderStatus.CANCELLED, 0L));
        result.put("statusDist", statusDist);

        // ===== 设备分类 TOP5（横向柱）=====
        List<Map<String, Object>> categoryTop = all.stream()
                .filter(o -> o.getCategory() != null && !o.getCategory().isEmpty())
                .collect(Collectors.groupingBy(RepairOrder::getCategory, Collectors.counting()))
                .entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(5)
                .map(e -> pair(e.getKey(), e.getValue()))
                .collect(Collectors.toList());
        result.put("categoryTop", categoryTop);

        // ===== 实验楼分布（地图点位）=====
        List<Map<String, Object>> buildingDist = all.stream()
                .filter(o -> o.getLocation() != null && !o.getLocation().isEmpty())
                .map(o -> buildingOf(o.getLocation()))
                .filter(b -> b != null)
                .collect(Collectors.groupingBy(b -> b, Collectors.counting()))
                .entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .map(e -> pair(e.getKey(), e.getValue()))
                .collect(Collectors.toList());
        result.put("buildingDist", buildingDist);

        // ===== 近 7 日趋势（折线/柱）=====
        LocalDateTime start = LocalDate.now().minusDays(6).atStartOfDay();
        Map<String, Long> byDay = all.stream()
                .filter(o -> o.getCreateTime() != null && !o.getCreateTime().isBefore(start))
                .collect(Collectors.groupingBy(o -> o.getCreateTime().toLocalDate().toString(), Collectors.counting()));
        List<Map<String, Object>> trend = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            String day = LocalDate.now().minusDays(i).toString();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("date", day.substring(5));
            m.put("count", byDay.getOrDefault(day, 0L));
            trend.add(m);
        }
        result.put("trend", trend);

        // ===== AI 故障等级分布 =====
        List<Map<String, Object>> priorityDist = new ArrayList<>();
        for (String p : new String[]{"P0", "P1", "P2", "P3"}) {
            final String lv = p;
            long c = all.stream().filter(o -> lv.equals(o.getPriority())).count();
            addPair(priorityDist, p, c);
        }
        result.put("priorityDist", priorityDist);

        // ===== 实时工单动态（脱敏：仅编号/设备/位置/状态/等级/时间）=====
        List<Map<String, Object>> live = all.stream()
                .sorted((a, b) -> {
                    if (a.getCreateTime() == null) return 1;
                    if (b.getCreateTime() == null) return -1;
                    return b.getCreateTime().compareTo(a.getCreateTime());
                })
                .limit(8)
                .map(o -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("orderNo", o.getOrderNo());
                    m.put("deviceName", o.getDeviceName());
                    m.put("location", o.getLocation());
                    m.put("status", o.getStatus());
                    m.put("statusLabel", statusLabel(o.getStatus()));
                    m.put("priority", o.getPriority());
                    m.put("overdue", Boolean.TRUE.equals(o.getOverdue()));
                    m.put("createTime", o.getCreateTime() == null ? ""
                            : o.getCreateTime().format(DateTimeFormatter.ofPattern("MM-dd HH:mm")));
                    return m;
                })
                .collect(Collectors.toList());
        result.put("liveOrders", live);

        return ApiResult.ok(result);
    }

    /** 从 "实验楼A-301" 提取 "实验楼A" */
    private String buildingOf(String location) {
        String s = location.trim();
        int idx = s.indexOf('-');
        return idx > 0 ? s.substring(0, idx) : s;
    }

    private void addPair(List<Map<String, Object>> list, String name, long value) {
        list.add(pair(name, value));
    }

    private Map<String, Object> pair(String name, long value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("value", value);
        return m;
    }

    private String statusLabel(String s) {
        if (s == null) return "-";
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
}
