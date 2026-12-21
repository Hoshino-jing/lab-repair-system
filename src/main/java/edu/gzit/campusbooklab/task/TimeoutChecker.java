package edu.gzit.campusbooklab.task;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.gzit.campusbooklab.common.OrderStatus;
import edu.gzit.campusbooklab.entity.OperationLog;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.mapper.OperationLogMapper;
import edu.gzit.campusbooklab.mapper.RepairOrderMapper;
import edu.gzit.campusbooklab.service.NotifyService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 超时预警分支：
 * 待分派、已接单状态超过预设时限 → 自动标记超时（DB 标记 + Redis 预警标记），
 * 并通过 RabbitMQ 给工程师、管理员推送提醒（每张工单只提醒一次）。
 */
@Slf4j
@Component
public class TimeoutChecker {

    private static final String OVERDUE_KEY_PREFIX = "repair:overdue:";
    private static final String REMIND_KEY_PREFIX = "repair:overdue:remind:";

    @Autowired
    private RepairOrderMapper orderMapper;
    @Autowired
    private OperationLogMapper logMapper;
    @Autowired
    private NotifyService notifyService;
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    /** 待分派超时阈值（分钟） */
    @Value("${repair.timeout.pending-minutes:30}")
    private int pendingMinutes;

    /** 已接单超时阈值（分钟） */
    @Value("${repair.timeout.claimed-minutes:120}")
    private int claimedMinutes;

    /** 超时自动提醒间隔（分钟）：对仍超时未办结的工单周期性提醒负责人，默认 30 分钟 */
    @Value("${repair.timeout.remind-interval-minutes:30}")
    private int remindIntervalMinutes;

    /** 定时检测：每 60 秒执行一次 */
    @Scheduled(fixedDelay = 60000, initialDelay = 20000)
    public void autoCheck() {
        try {
            check();
        } catch (Exception e) {
            log.error("超时检测任务执行失败", e);
        }
    }

    /** 执行超时检测，返回本次新标记的工单数（管理员可手动触发） */
    public int check() {
        LocalDateTime now = LocalDateTime.now();
        int marked = 0;

        // 1. 待分派超时：无工程师，提醒全部工程师 + 管理员
        List<RepairOrder> pendings = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                .eq(RepairOrder::getStatus, OrderStatus.PENDING_DISPATCH)
                .eq(RepairOrder::getOverdue, false)
                .lt(RepairOrder::getUpdateTime, now.minusMinutes(pendingMinutes)));
        for (RepairOrder o : pendings) {
            if (markOverdue(o, "待分派超过 " + pendingMinutes + " 分钟，自动标记超时")) {
                notifyService.publish("order.overdue", o.getId(), o.getOrderNo(), "工单超时预警",
                        "工单 " + o.getOrderNo() + " 待分派超过 " + pendingMinutes + " 分钟仍未接单，请尽快处理",
                        notifyService.engineerAndAdminIds());
                marked++;
            }
        }

        // 2. 已接单超时：提醒对应工程师 + 管理员
        List<RepairOrder> claimed = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                .eq(RepairOrder::getStatus, OrderStatus.CLAIMED)
                .eq(RepairOrder::getOverdue, false)
                .lt(RepairOrder::getUpdateTime, now.minusMinutes(claimedMinutes)));
        for (RepairOrder o : claimed) {
            if (markOverdue(o, "已接单超过 " + claimedMinutes + " 分钟未完成维修，自动标记超时")) {
                List<Long> targets = new ArrayList<>();
                if (o.getEngineerId() != null) {
                    targets.add(o.getEngineerId());
                }
                targets.addAll(notifyService.adminIds());
                notifyService.publish("order.overdue", o.getId(), o.getOrderNo(), "工单超时预警",
                        "工单 " + o.getOrderNo() + " 已接单超过 " + claimedMinutes + " 分钟仍未完成，请加急处理",
                        targets);
                marked++;
            }
        }
        if (marked > 0) {
            log.info("[超时预警] 本次新标记 {} 张超时工单", marked);
        }
        // 3. 超时自动提醒负责人：对仍超时未办结的工单按间隔重复提醒
        int reminded = remindOverdue();
        if (reminded > 0) {
            log.info("[超时提醒] 本次向负责人自动催办 {} 张超时工单", reminded);
        }
        return marked;
    }

    /** 超时自动提醒负责人：待分派提醒工程师+管理员，已接单提醒负责工程师+管理员（Redis 限频，默认每 30 分钟一次） */
    private int remindOverdue() {
        List<RepairOrder> activeOverdue = orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                .eq(RepairOrder::getOverdue, true)
                .in(RepairOrder::getStatus, java.util.Arrays.asList(OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED))
                .orderByAsc(RepairOrder::getId));
        int reminded = 0;
        for (RepairOrder o : activeOverdue) {
            // 达到提醒间隔才再次提醒（Redis setIfAbsent 成功 = 本轮需要提醒）
            Boolean first;
            try {
                first = stringRedisTemplate.opsForValue().setIfAbsent(REMIND_KEY_PREFIX + o.getId(), "1",
                        Duration.ofMinutes(remindIntervalMinutes));
            } catch (Exception e) {
                log.warn("[Redis] 超时提醒限频不可用，跳过本轮提醒：{}", e.getMessage());
                return reminded;
            }
            if (!Boolean.TRUE.equals(first)) {
                continue;
            }
            List<Long> targets = new ArrayList<>();
            if (OrderStatus.CLAIMED.equals(o.getStatus()) && o.getEngineerId() != null) {
                targets.add(o.getEngineerId());
            }
            targets.addAll(notifyService.adminIds());
            if (targets.isEmpty()) {
                continue;
            }
            boolean pending = OrderStatus.PENDING_DISPATCH.equals(o.getStatus());
            notifyService.publish("order.overdue.remind", o.getId(), o.getOrderNo(), "【超时催办】工单超时仍未处理",
                    "工单 " + o.getOrderNo() + "（" + o.getDeviceName() + "）已超时且"
                            + (pending ? "仍待分派" : "仍由" + (o.getEngineerName() == null ? "工程师" : "工程师 " + o.getEngineerName()) + "处理中")
                            + "，请负责人尽快处理", targets);
            reminded++;
        }
        return reminded;
    }

    /** 标记超时：DB overdue 标记 + Redis 预警标记；返回是否首次标记成功 */
    private boolean markOverdue(RepairOrder o, String detail) {
        int rows = orderMapper.update(null, Wrappers.<RepairOrder>lambdaUpdate()
                .eq(RepairOrder::getId, o.getId())
                .eq(RepairOrder::getOverdue, false)
                .set(RepairOrder::getOverdue, true));
        if (rows == 0) {
            return false;
        }
        OperationLog l = new OperationLog();
        l.setOrderId(o.getId());
        l.setOperatorId(null);
        l.setOperatorName("系统");
        l.setAction("OVERDUE");
        l.setDetail(detail);
        logMapper.insert(l);
        try {
            // Redis 超时预警标记（7 天过期，供看板快速读取）
            stringRedisTemplate.opsForValue().set(OVERDUE_KEY_PREFIX + o.getId(), o.getOrderNo(), Duration.ofDays(7));
            // 首次标记后写入提醒限频键，间隔 remindIntervalMinutes 后才触发自动提醒负责人
            stringRedisTemplate.opsForValue().set(REMIND_KEY_PREFIX + o.getId(), "1", Duration.ofMinutes(remindIntervalMinutes));
        } catch (Exception e) {
            log.warn("[Redis] 超时标记写入失败（不影响 DB 标记）：{}", e.getMessage());
        }
        return true;
    }
}
