package edu.gzit.campusbooklab.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.gzit.campusbooklab.common.OrderStatus;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.mapper.RepairOrderMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 统计报表服务：看板汇总、分类分布、近 7 日趋势、CSV 导出 */
@Service
public class StatsService {

    @Autowired
    private RepairOrderMapper orderMapper;

    /** 看板汇总 */
    public Map<String, Object> summary() {
        List<RepairOrder> all = orderMapper.selectList(null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", all.size());
        Map<String, Long> byStatus = all.stream().collect(Collectors.groupingBy(
                RepairOrder::getStatus, Collectors.counting()));
        result.put("byStatus", byStatus);
        result.put("pending", byStatus.getOrDefault(OrderStatus.PENDING_DISPATCH, 0L));
        result.put("claimed", byStatus.getOrDefault(OrderStatus.CLAIMED, 0L));
        result.put("waiting", byStatus.getOrDefault(OrderStatus.WAITING_ACCEPT, 0L));
        result.put("completed", byStatus.getOrDefault(OrderStatus.COMPLETED, 0L));
        result.put("rejected", byStatus.getOrDefault(OrderStatus.REJECTED, 0L));
        result.put("cancelled", byStatus.getOrDefault(OrderStatus.CANCELLED, 0L));
        result.put("overdue", all.stream().filter(o -> Boolean.TRUE.equals(o.getOverdue())).count());
        LocalDate today = LocalDate.now();
        result.put("todayNew", all.stream()
                .filter(o -> o.getCreateTime() != null && today.equals(o.getCreateTime().toLocalDate())).count());
        // 平均完成时长（小时）
        double avgHours = all.stream()
                .filter(o -> o.getFinishTime() != null && o.getCreateTime() != null)
                .mapToLong(o -> Duration.between(o.getCreateTime(), o.getFinishTime()).toMinutes())
                .average().orElse(0) / 60.0;
        result.put("avgCompleteHours", Math.round(avgHours * 10) / 10.0);
        // 验收通过率
        long passed = all.stream().filter(o -> OrderStatus.ACCEPT_PASSED.equals(o.getAcceptStatus())).count();
        long failed = all.stream().filter(o -> OrderStatus.ACCEPT_FAILED.equals(o.getAcceptStatus())).count();
        result.put("acceptPassRate", passed + failed == 0 ? 100.0 : Math.round(passed * 1000.0 / (passed + failed)) / 10.0);
        // 服务评价：平均分与评价总数
        List<RepairOrder> rated = all.stream().filter(o -> o.getRating() != null).collect(Collectors.toList());
        double avgRating = rated.stream().mapToInt(RepairOrder::getRating).average().orElse(0);
        result.put("avgRating", Math.round(avgRating * 10) / 10.0);
        result.put("ratedCount", rated.size());
        return result;
    }

    /** 设备分类分布 */
    public Map<String, Long> categoryStats() {
        return orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                        .isNotNull(RepairOrder::getCategory))
                .stream()
                .filter(o -> StringUtils.hasText(o.getCategory()))
                .collect(Collectors.groupingBy(RepairOrder::getCategory, Collectors.counting()));
    }

    /** 近 7 日新增工单趋势 */
    public List<Map<String, Object>> trend() {
        LocalDateTime start = LocalDate.now().minusDays(6).atStartOfDay();
        List<RepairOrder> recent = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                .ge(RepairOrder::getCreateTime, start));
        Map<String, Long> byDay = recent.stream().collect(Collectors.groupingBy(
                o -> o.getCreateTime().toLocalDate().toString(), Collectors.counting()));
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            String day = LocalDate.now().minusDays(i).toString();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("date", day.substring(5));
            m.put("count", byDay.getOrDefault(day, 0L));
            list.add(m);
        }
        return list;
    }

    /** 导出全部工单 CSV（带 BOM，Excel 直接打开不乱码） */
    public String exportCsv() {
        List<RepairOrder> all = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                .orderByAsc(RepairOrder::getId));
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("工单编号,设备编号,设备名称,设备分类,实验室位置,报修人,联系方式,当前状态,维修工程师,提交时间,完成时间,超时,重新提交次数,验收状态,服务评分,服务评语,驳回原因,取消原因\n");
        for (RepairOrder o : all) {
            sb.append(csv(o.getOrderNo())).append(',')
                    .append(csv(o.getDeviceCode())).append(',')
                    .append(csv(o.getDeviceName())).append(',')
                    .append(csv(o.getCategory())).append(',')
                    .append(csv(o.getLocation())).append(',')
                    .append(csv(o.getReporterName())).append(',')
                    .append(csv(o.getContact())).append(',')
                    .append(csv(statusLabel(o.getStatus()))).append(',')
                    .append(csv(o.getEngineerName())).append(',')
                    .append(csv(o.getCreateTime() == null ? "" : o.getCreateTime().toString().replace('T', ' '))).append(',')
                    .append(csv(o.getFinishTime() == null ? "" : o.getFinishTime().toString().replace('T', ' '))).append(',')
                    .append(Boolean.TRUE.equals(o.getOverdue()) ? "是" : "否").append(',')
                    .append(o.getResubmitCount() == null ? 0 : o.getResubmitCount()).append(',')
                    .append(csv(acceptLabel(o.getAcceptStatus()))).append(',')
                    .append(o.getRating() == null ? "" : o.getRating()).append(',')
                    .append(csv(o.getRatingComment())).append(',')
                    .append(csv(o.getRejectReason())).append(',')
                    .append(csv(o.getCancelReason())).append('\n');
        }
        return sb.toString();
    }

    /** CSV 字段转义：包含逗号/引号/换行时用双引号包裹 */
    private String csv(String v) {
        if (!StringUtils.hasText(v)) {
            return "";
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n")) {
            return '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }

    private String statusLabel(String status) {
        switch (status) {
            case OrderStatus.PENDING_DISPATCH: return "待分派";
            case OrderStatus.CLAIMED: return "已接单";
            case OrderStatus.WAITING_ACCEPT: return "待验收";
            case OrderStatus.REJECTED: return "已驳回";
            case OrderStatus.COMPLETED: return "已完成";
            case OrderStatus.CANCELLED: return "已取消";
            default: return status;
        }
    }

    private String acceptLabel(String s) {
        if (OrderStatus.ACCEPT_PASSED.equals(s)) return "通过";
        if (OrderStatus.ACCEPT_FAILED.equals(s)) return "不通过";
        return "未验收";
    }
}
