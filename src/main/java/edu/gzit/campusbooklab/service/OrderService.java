package edu.gzit.campusbooklab.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import edu.gzit.campusbooklab.common.BizException;
import edu.gzit.campusbooklab.common.OrderStatus;
import edu.gzit.campusbooklab.common.Roles;
import edu.gzit.campusbooklab.dto.OrderCreateReq;
import edu.gzit.campusbooklab.dto.ReasonReq;
import edu.gzit.campusbooklab.dto.RepairSubmitReq;
import edu.gzit.campusbooklab.dto.ResubmitReq;
import edu.gzit.campusbooklab.entity.Device;
import edu.gzit.campusbooklab.entity.OperationLog;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.entity.RepairRecord;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.DeviceMapper;
import edu.gzit.campusbooklab.mapper.OperationLogMapper;
import edu.gzit.campusbooklab.mapper.RepairOrderMapper;
import edu.gzit.campusbooklab.mapper.RepairRecordMapper;
import edu.gzit.campusbooklab.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 工单核心服务：标准闭环 + 业务分支
 * 主流程：提交报修 → 校验（重复拦截/设备合法性）→ 待分派 → 分派/抢单 → 已接单
 *        → 提交维修 → 待验收 → 确认验收 → 已完成归档
 * 分支：工程师驳回、报修人取消、重复报修拦截、验收不通过回流、超时预警（见 TimeoutChecker）
 */
@Slf4j
@Service
public class OrderService {

    private static final String DUP_KEY_PREFIX = "repair:dup:";

    @Autowired
    private RepairOrderMapper orderMapper;
    @Autowired
    private RepairRecordMapper recordMapper;
    @Autowired
    private OperationLogMapper logMapper;
    @Autowired
    private DeviceMapper deviceMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private UserService userService;
    @Autowired
    private NotifyService notifyService;
    @Autowired
    private StringRedisTemplate stringRedisTemplate;
    @Autowired
    private FaultLevelService faultLevelService;

    /** 重复报修拦截窗口（秒），默认 3600 = 1 小时，可在 application.yml 调整 */
    @Value("${repair.duplicate-window-seconds:3600}")
    private long duplicateWindowSeconds;

    /** 是否开启预设规则自动分派 */
    @Value("${repair.auto-dispatch-enabled:false}")
    private boolean autoDispatchEnabled;

    /** 催办限频间隔（分钟），默认 10 分钟 */
    @Value("${repair.urge-interval-minutes:10}")
    private long urgeIntervalMinutes;

    // ==================== 主流程 ====================

    /** 报修人提交报修：设备合法性校验 + 重复报修拦截 + 建单 + 通知 + 可选规则分派 */
    public RepairOrder create(User reporter, OrderCreateReq req) {
        // 0. 故障现象必填校验
        if (!StringUtils.hasText(req.getFaultDesc())) {
            throw new BizException("请填写故障现象描述");
        }

        // 1. 设备合法性校验：台账存在则绑定，不存在则标记"设备待核实"（可被工程师驳回）
        Device device = resolveDevice(req.getDeviceId(), req.getDeviceCode(), req.getDeviceName());
        if (device != null && "SCRAPPED".equals(device.getStatus())) {
            throw new BizException("设备【" + device.getDeviceCode() + "】已报废，不能报修");
        }

        // 2. 重复报修拦截：同一设备短时间内存在未办结工单则拦截
        RepairOrder dup = findActiveDuplicate(device, req.getDeviceCode(), null);
        if (dup != null) {
            markDupKey(device, req.getDeviceCode(), dup.getOrderNo());
            throw new BizException("重复报修拦截：该设备近 " + duplicateWindowSeconds / 60 + " 分钟内已存在未办结工单【"
                    + dup.getOrderNo() + "】，请勿重复提交，可查看原工单进度");
        }

        // 3. 生成工单存入数据库
        RepairOrder o = new RepairOrder();
        o.setReporterId(reporter.getId());
        o.setReporterName(reporter.getRealName());
        if (device != null) {
            o.setDeviceId(device.getId());
            o.setDeviceCode(device.getDeviceCode());
            o.setDeviceName(device.getDeviceName());
            o.setCategory(device.getCategory());
            o.setLocation(StringUtils.hasText(req.getLocation()) ? req.getLocation() : device.getLocation());
        } else {
            o.setDeviceCode(StringUtils.hasText(req.getDeviceCode()) ? req.getDeviceCode().trim() : "未提供");
            o.setDeviceName(StringUtils.hasText(req.getDeviceName()) ? req.getDeviceName() : "设备待核实");
            o.setLocation(req.getLocation());
        }
        o.setFaultDesc(req.getFaultDesc());
        o.setFaultPhotos(joinUrls(req.getFaultPhotos()));
        o.setContact(req.getContact());
        o.setStatus(OrderStatus.PENDING_DISPATCH);
        o.setAcceptStatus(OrderStatus.ACCEPT_NONE);
        o.setOverdue(false);
        o.setResubmitCount(0);

        // 3.1 AI 智能判断故障等级 + 依据 + 建议
        FaultLevelService.FaultLevelResult levelResult = faultLevelService.judge(device, req.getFaultDesc(), req.getDeviceCode());
        o.setPriority(levelResult.getLevel());
        o.setAiReason(levelResult.getReason());
        o.setAiSuggestion(levelResult.getSuggestion());
        log.info("[建单] AI 故障等级判断：{} - {}，依据：{}，建议：{}", levelResult.getLevel(), levelResult.getLevelName(), levelResult.getReason(), levelResult.getSuggestion());

        orderMapper.insert(o);
        o.setOrderNo(String.format("RO%08d", o.getId()));
        orderMapper.updateById(o);

        log(o.getId(), reporter.getId(), reporter.getRealName(), "CREATE",
                "提交报修，等待分派（等级：" + levelResult.getLevelName() + "）", null, OrderStatus.PENDING_DISPATCH);

        // 4. 标记重复报修窗口（Redis，TTL=拦截窗口）
        markDupKey(device, req.getDeviceCode(), o.getOrderNo());

        // 5. MQ 异步通知工程师
        notifyService.publish("order.created", o.getId(), o.getOrderNo(), "新报修工单",
                reporter.getRealName() + " 提交了新工单 " + o.getOrderNo() + "（" + o.getDeviceName() + "），请及时处理",
                notifyService.engineerAndAdminIds());

        // 5.1 P0 紧急工单：额外通知全部管理员
        if ("P0".equals(levelResult.getLevel())) {
            notifyService.publish("order.urgent", o.getId(), o.getOrderNo(), "【紧急】P0 级故障工单",
                    "【安全隐患】工单 " + o.getOrderNo() + " 判定为 P0 紧急等级：" + levelResult.getReason() + "。建议：" + levelResult.getSuggestion(),
                    notifyService.adminIds());
        }

        // 6. 预设规则分派（按工程师负责分类匹配，负载最小者优先）
        if (autoDispatchEnabled) {
            tryAutoDispatch(o, "系统");
        }
        return o;
    }

    /** 工程师抢单/接单：乐观更新防止并发重复接单 */
    public void claim(User engineer, Long orderId) {
        int rows = orderMapper.update(null, Wrappers.<RepairOrder>lambdaUpdate()
                .eq(RepairOrder::getId, orderId)
                .eq(RepairOrder::getStatus, OrderStatus.PENDING_DISPATCH)
                .set(RepairOrder::getStatus, OrderStatus.CLAIMED)
                .set(RepairOrder::getEngineerId, engineer.getId())
                .set(RepairOrder::getEngineerName, engineer.getRealName()));
        if (rows == 0) {
            throw new BizException("手慢了，该工单已被其他工程师接单");
        }
        log(orderId, engineer.getId(), engineer.getRealName(), "CLAIM",
                "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED);

        RepairOrder o = orderMapper.selectById(orderId);
        notifyService.publish("order.claimed", orderId, o.getOrderNo(), "工单已接单",
                "工程师 " + engineer.getRealName() + " 已接单，将尽快与您联系处理", List.of(o.getReporterId()));
    }

    /** 工程师提交维修结果 → 待报修人验收 */
    public void submitRepair(User engineer, Long orderId, RepairSubmitReq req) {
        RepairOrder o = orderMapper.selectById(orderId);
        checkExists(o);
        if (!OrderStatus.CLAIMED.equals(o.getStatus())) {
            throw new BizException("当前工单状态不可提交维修记录");
        }
        if (!engineer.getId().equals(o.getEngineerId())) {
            throw new BizException("该工单未分派给您，无权操作");
        }

        int round = recordMapper.selectCount(Wrappers.<RepairRecord>lambdaQuery()
                .eq(RepairRecord::getOrderId, orderId)).intValue() + 1;
        RepairRecord r = new RepairRecord();
        r.setOrderId(orderId);
        r.setEngineerId(engineer.getId());
        r.setEngineerName(engineer.getRealName());
        r.setRepairRound(round);
        r.setRootCause(req.getRootCause());
        r.setSolution(req.getSolution());
        r.setParts(req.getParts());
        r.setCost(req.getCost());
        r.setPhotos(joinUrls(req.getPhotos()));
        r.setRepairTime(LocalDateTime.now());
        recordMapper.insert(r);

        o.setStatus(OrderStatus.WAITING_ACCEPT);
        o.setAcceptStatus(OrderStatus.ACCEPT_NONE);
        orderMapper.updateById(o);

        log(orderId, engineer.getId(), engineer.getRealName(), "REPAIR_SUBMIT",
                "第 " + round + " 次维修提交：根因 " + req.getRootCause(),
                OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT);

        notifyService.publish("order.repair.done", orderId, o.getOrderNo(), "维修完成待验收",
                "工单 " + o.getOrderNo() + " 维修完成（第 " + round + " 轮），请前往确认验收", List.of(o.getReporterId()));
    }

    /** 报修人确认验收 → 已完成，自动归档 */
    public void accept(User reporter, Long orderId) {
        RepairOrder o = checkMineAndStatus(reporter, orderId, OrderStatus.WAITING_ACCEPT, "验收");
        o.setStatus(OrderStatus.COMPLETED);
        o.setAcceptStatus(OrderStatus.ACCEPT_PASSED);
        o.setFinishTime(LocalDateTime.now());
        orderMapper.updateById(o);
        log(orderId, reporter.getId(), reporter.getRealName(), "ACCEPT",
                "验收通过，工单完成并归档", OrderStatus.WAITING_ACCEPT, OrderStatus.COMPLETED);

        List<Long> targets = o.getEngineerId() == null
                ? notifyService.adminIds()
                : List.of(o.getEngineerId());
        notifyService.publish("order.accepted", orderId, o.getOrderNo(), "工单验收通过",
                "工单 " + o.getOrderNo() + " 已验收通过并归档完成", targets);
    }

    /** 报修人对已完成工单进行服务评价：仅本人、已完成、未评价过 */
    public void rate(User reporter, Long orderId, edu.gzit.campusbooklab.dto.RateReq req) {
        RepairOrder o = orderMapper.selectById(orderId);
        checkExists(o);
        if (!reporter.getId().equals(o.getReporterId())) {
            throw new BizException("无权评价他人工单");
        }
        if (!OrderStatus.COMPLETED.equals(o.getStatus())) {
            throw new BizException("仅【已完成】的工单可以评价服务");
        }
        if (o.getRating() != null) {
            throw new BizException("该工单已评价，请勿重复提交");
        }
        o.setRating(req.getRating());
        o.setRatingComment(req.getComment());
        o.setRateTime(LocalDateTime.now());
        orderMapper.updateById(o);
        log(orderId, reporter.getId(), reporter.getRealName(), "RATE",
                "服务评价：" + req.getRating() + " 星" + (StringUtils.hasText(req.getComment()) ? "（" + req.getComment() + "）" : ""),
                OrderStatus.COMPLETED, OrderStatus.COMPLETED);

        if (o.getEngineerId() != null) {
            notifyService.publish("order.rated", orderId, o.getOrderNo(), "收到服务评价",
                    "工单 " + o.getOrderNo() + " 收到报修人 " + reporter.getRealName() + " 的 " + req.getRating() + " 星服务评价",
                    List.of(o.getEngineerId()));
        }
    }

    /** 报修人验收不通过：填写异议理由，工单回流工程师重新检修（二次维修） */
    public void acceptFail(User reporter, Long orderId, ReasonReq req) {
        RepairOrder o = checkMineAndStatus(reporter, orderId, OrderStatus.WAITING_ACCEPT, "验收不通过操作");
        o.setStatus(OrderStatus.CLAIMED);
        o.setAcceptStatus(OrderStatus.ACCEPT_FAILED);
        o.setAcceptFailReason(req.getReason());
        o.setFinishTime(null);
        orderMapper.updateById(o);
        log(orderId, reporter.getId(), reporter.getRealName(), "ACCEPT_FAIL",
                "验收不通过：" + req.getReason() + "，工单回流二次维修",
                OrderStatus.WAITING_ACCEPT, OrderStatus.CLAIMED);

        notifyService.publish("order.acceptfail", orderId, o.getOrderNo(), "验收不通过，请重新检修",
                "工单 " + o.getOrderNo() + " 验收不通过：" + req.getReason() + "，请重新检修",
                List.of(o.getEngineerId()));
    }

    // ==================== 业务分支 ====================

    /** 工程师驳回工单：不在负责范围 / 设备不在台账 / 信息严重缺失 / 非故障类问题 */
    public void reject(User engineer, Long orderId, ReasonReq req) {
        RepairOrder o = orderMapper.selectById(orderId);
        checkExists(o);
        if (!OrderStatus.CLAIMED.equals(o.getStatus())) {
            throw new BizException("仅【已接单】状态的工单可以驳回");
        }
        if (!engineer.getId().equals(o.getEngineerId())) {
            throw new BizException("该工单未分派给您，无权驳回");
        }
        o.setStatus(OrderStatus.REJECTED);
        o.setRejectReason(req.getReason());
        orderMapper.updateById(o);
        log(orderId, engineer.getId(), engineer.getRealName(), "REJECT",
                "驳回工单：" + req.getReason(), OrderStatus.CLAIMED, OrderStatus.REJECTED);

        notifyService.publish("order.rejected", orderId, o.getOrderNo(), "工单被驳回",
                "工单 " + o.getOrderNo() + " 被驳回：" + req.getReason() + "，请补充信息后重新提交",
                List.of(o.getReporterId()));
    }

    /** 报修人补充信息后重新提交：工单保留历史记录，回到待分派 */
    public void resubmit(User reporter, Long orderId, ResubmitReq req) {
        RepairOrder o = checkMineAndStatus(reporter, orderId, OrderStatus.REJECTED, "重新提交");

        // 重新解析设备（报修人可修正设备编号；未填写时保留原设备信息）
        Device device = null;
        if (req.getDeviceId() != null || StringUtils.hasText(req.getDeviceCode())) {
            device = resolveDevice(req.getDeviceId(), req.getDeviceCode(), req.getDeviceName());
            if (device != null && "SCRAPPED".equals(device.getStatus())) {
                throw new BizException("设备【" + device.getDeviceCode() + "】已报废，不能报修");
            }
        }

        // 重复报修拦截（排除本工单自身）
        RepairOrder dup = findActiveDuplicate(device, device != null ? device.getDeviceCode() : req.getDeviceCode(), orderId);
        if (dup != null) {
            throw new BizException("重复报修拦截：该设备已存在未办结工单【" + dup.getOrderNo() + "】");
        }

        if (device != null) {
            o.setDeviceId(device.getId());
            o.setDeviceCode(device.getDeviceCode());
            o.setDeviceName(device.getDeviceName());
            o.setCategory(device.getCategory());
            o.setLocation(StringUtils.hasText(req.getLocation()) ? req.getLocation() : device.getLocation());
        } else if (StringUtils.hasText(req.getDeviceCode())) {
            o.setDeviceId(null);
            o.setDeviceCode(req.getDeviceCode().trim());
            o.setDeviceName(StringUtils.hasText(req.getDeviceName()) ? req.getDeviceName() : "设备待核实");
            o.setCategory("");
        }
        o.setFaultDesc(req.getFaultDesc());
        o.setFaultPhotos(joinUrls(req.getFaultPhotos()) != null ? joinUrls(req.getFaultPhotos()) : o.getFaultPhotos());
        if (StringUtils.hasText(req.getContact())) {
            o.setContact(req.getContact());
        }
        o.setStatus(OrderStatus.PENDING_DISPATCH);
        o.setRejectReason(null);
        o.setEngineerId(null);
        o.setEngineerName(null);
        o.setResubmitCount(o.getResubmitCount() == null ? 1 : o.getResubmitCount() + 1);
        orderMapper.updateById(o);
        log(orderId, reporter.getId(), reporter.getRealName(), "RESUBMIT",
                "补充信息后重新提交（第 " + o.getResubmitCount() + " 次）", OrderStatus.REJECTED, OrderStatus.PENDING_DISPATCH);

        notifyService.publish("order.resubmitted", orderId, o.getOrderNo(), "工单重新提交",
                "工单 " + o.getOrderNo() + " 已补充信息重新提交，等待接单", notifyService.engineerAndAdminIds());
    }

    /** 报修人取消工单：仅【待分派】可取消；已接单需联系管理员 */
    public void cancel(User reporter, Long orderId, ReasonReq req) {
        RepairOrder o = checkMineAndStatus(reporter, orderId, OrderStatus.PENDING_DISPATCH, "取消");
        o.setStatus(OrderStatus.CANCELLED);
        o.setCancelReason(req.getReason());
        orderMapper.updateById(o);
        log(orderId, reporter.getId(), reporter.getRealName(), "CANCEL",
                "报修人取消工单：" + req.getReason(), OrderStatus.PENDING_DISPATCH, OrderStatus.CANCELLED);

        notifyService.publish("order.cancelled", orderId, o.getOrderNo(), "工单已取消",
                "报修人 " + o.getReporterName() + " 取消了工单 " + o.getOrderNo() + "：" + req.getReason(),
                notifyService.adminIds());
    }

    /** 管理员手动分派 */
    public void dispatch(User admin, Long orderId, Long engineerId) {        RepairOrder o = orderMapper.selectById(orderId);
        checkExists(o);
        if (!OrderStatus.PENDING_DISPATCH.equals(o.getStatus())) {
            throw new BizException("仅【待分派】状态的工单可以手动分派");
        }
        User eng = userMapper.selectById(engineerId);
        if (eng == null || !Roles.ENGINEER.equals(eng.getRole()) || !Boolean.TRUE.equals(eng.getEnabled())) {
            throw new BizException("维修工程师不存在或已停用");
        }
        o.setStatus(OrderStatus.CLAIMED);
        o.setEngineerId(eng.getId());
        o.setEngineerName(eng.getRealName());
        orderMapper.updateById(o);
        log(orderId, admin.getId(), admin.getRealName(), "DISPATCH",
                "管理员手动分派给 " + eng.getRealName(), OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED);

        notifyService.publish("order.dispatched", orderId, o.getOrderNo(), "新工单分派给您",
                "管理员将工单 " + o.getOrderNo() + " 分派给您，请及时处理", List.of(eng.getId()));
    }

    /** 可接收转派的工程师列表（启用中的工程师 + 当前在手工单数，按负载升序） */
    public List<java.util.Map<String, Object>> transferCandidates(Long excludeEngineerId) {
        List<User> engineers = userMapper.selectList(Wrappers.<User>lambdaQuery()
                .eq(User::getRole, Roles.ENGINEER)
                .eq(User::getEnabled, true)
                .orderByAsc(User::getId));
        List<java.util.Map<String, Object>> result = new java.util.ArrayList<>();
        for (User e : engineers) {
            if (excludeEngineerId != null && excludeEngineerId.equals(e.getId())) {
                continue;
            }
            int active = orderMapper.selectCount(Wrappers.<RepairOrder>lambdaQuery()
                    .eq(RepairOrder::getEngineerId, e.getId())
                    .in(RepairOrder::getStatus, Arrays.asList(OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT))).intValue();
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", e.getId());
            m.put("realName", e.getRealName());
            m.put("responsibleCategories", e.getResponsibleCategories());
            m.put("responsibleArea", e.getResponsibleArea());
            m.put("activeOrders", active);
            result.add(m);
        }
        result.sort(java.util.Comparator.comparingInt(x -> (Integer) x.get("activeOrders")));
        return result;
    }

    /** 工单转派：工程师接单后转交其他工程师协作（仅当前负责工程师、仅已接单状态） */
    public void transfer(User engineer, Long orderId, edu.gzit.campusbooklab.dto.TransferReq req) {
        RepairOrder o = orderMapper.selectById(orderId);
        checkExists(o);
        if (!OrderStatus.CLAIMED.equals(o.getStatus())) {
            throw new BizException("仅【已接单】状态的工单可以转派（待验收/已完成工单不可转派）");
        }
        if (!engineer.getId().equals(o.getEngineerId())) {
            throw new BizException("仅该工单当前负责工程师可以转派");
        }
        if (engineer.getId().equals(req.getEngineerId())) {
            throw new BizException("不能转派给自己");
        }
        User target = userMapper.selectById(req.getEngineerId());
        if (target == null || !Roles.ENGINEER.equals(target.getRole()) || !Boolean.TRUE.equals(target.getEnabled())) {
            throw new BizException("接收转派的工程师不存在或已停用");
        }
        String fromName = o.getEngineerName();
        o.setEngineerId(target.getId());
        o.setEngineerName(target.getRealName());
        o.setTransferCount(o.getTransferCount() == null ? 1 : o.getTransferCount() + 1);
        orderMapper.updateById(o);

        String detail = "工单转派：" + fromName + " → " + target.getRealName()
                + (StringUtils.hasText(req.getReason()) ? "（原因：" + req.getReason() + "）" : "");
        log(orderId, engineer.getId(), engineer.getRealName(), "TRANSFER", detail,
                OrderStatus.CLAIMED, OrderStatus.CLAIMED);

        notifyService.publish("order.transfer", orderId, o.getOrderNo(), "工单转派协作",
                "工程师 " + fromName + " 将工单 " + o.getOrderNo() + "（" + o.getDeviceName() + "）转派给您"
                        + (StringUtils.hasText(req.getReason()) ? "，原因：" + req.getReason() : "")
                        + "，请及时处理", List.of(target.getId()));
        notifyService.publish("order.transfer.reporter", orderId, o.getOrderNo(), "工单工程师变更",
                "您的工单 " + o.getOrderNo() + " 已由 " + fromName + " 转交给工程师 " + target.getRealName() + " 继续处理",
                List.of(o.getReporterId()));
    }

    /** 工单催办：报修人（仅本人）或管理员一键催办，10 分钟内限频防止骚扰 */
    public java.util.Map<String, Object> urge(User user, Long orderId) {
        RepairOrder o = orderMapper.selectById(orderId);
        checkExists(o);
        boolean isAdmin = Roles.ADMIN.equals(user.getRole());
        if (!isAdmin && !user.getId().equals(o.getReporterId())) {
            throw new BizException("无权催办他人工单");
        }
        if (!Arrays.asList(OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT)
                .contains(o.getStatus())) {
            throw new BizException("该工单当前状态无需催办（仅待分派/已接单/待验收可催办）");
        }
        LocalDateTime now = LocalDateTime.now();
        if (o.getLastUrgeTime() != null && o.getLastUrgeTime().plusMinutes(urgeIntervalMinutes).isAfter(now)) {
            long waitMinutes = Duration.between(now, o.getLastUrgeTime().plusMinutes(urgeIntervalMinutes)).toMinutes() + 1;
            throw new BizException("该工单刚催办过，请 " + waitMinutes + " 分钟后再试");
        }
        int count = (o.getUrgeCount() == null ? 0 : o.getUrgeCount()) + 1;
        orderMapper.update(null, Wrappers.<RepairOrder>lambdaUpdate()
                .eq(RepairOrder::getId, orderId)
                .set(RepairOrder::getUrgeCount, count)
                .set(RepairOrder::getLastUrgeTime, now));
        log(orderId, user.getId(), user.getRealName(), "URGE",
                "第 " + count + " 次催办工单（当前状态：" + statusLabel(o.getStatus()) + "）",
                o.getStatus(), o.getStatus());

        // 通知对象：待分派 → 全部工程师 + 管理员；已接单/待验收 → 负责工程师 + 管理员
        List<Long> targets = new java.util.ArrayList<>();
        if (OrderStatus.PENDING_DISPATCH.equals(o.getStatus())) {
            targets.addAll(notifyService.engineerAndAdminIds());
        } else {
            if (o.getEngineerId() != null) {
                targets.add(o.getEngineerId());
            }
            targets.addAll(notifyService.adminIds());
        }
        if (!targets.isEmpty()) {
            notifyService.publish("order.urge", orderId, o.getOrderNo(), "工单催办提醒",
                    user.getRealName() + " 催办了工单 " + o.getOrderNo() + "（" + o.getDeviceName() + "），请尽快处理",
                    targets);
        }
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("urgeCount", count);
        m.put("urgeTime", now);
        return m;
    }

    /** 管理员异常工单干预：强制取消 */
    public void forceCancel(User admin, Long orderId, ReasonReq req) {
        RepairOrder o = orderMapper.selectById(orderId);
        checkExists(o);
        if (!OrderStatus.ACTIVE_STATUSES.contains(o.getStatus())) {
            throw new BizException("该工单已办结，无需干预");
        }
        String from = o.getStatus();
        o.setStatus(OrderStatus.CANCELLED);
        o.setCancelReason("管理员强制取消：" + req.getReason());
        orderMapper.updateById(o);
        log(orderId, admin.getId(), admin.getRealName(), "FORCE_CANCEL",
                "管理员强制取消：" + req.getReason(), from, OrderStatus.CANCELLED);

        // 通知对象：报修人 + 工程师（可能为 null）+ 管理员兜底；List.of 不允许 null，需过滤
        java.util.List<Long> forceCancelTargets = new java.util.ArrayList<>();
        if (o.getReporterId() != null) {
            forceCancelTargets.add(o.getReporterId());
        }
        if (o.getEngineerId() != null) {
            forceCancelTargets.add(o.getEngineerId());
        }
        if (forceCancelTargets.isEmpty()) {
            forceCancelTargets.addAll(notifyService.adminIds());
        }
        notifyService.publish("order.force.cancel", orderId, o.getOrderNo(), "工单被管理员取消",
                "工单 " + o.getOrderNo() + " 被管理员强制取消：" + req.getReason(), forceCancelTargets);
    }

    /** 预设规则分派：负责分类匹配 + 当前活跃工单数最少者优先 */
    public void tryAutoDispatch(RepairOrder order, String operatorName) {
        if (order.getDeviceId() == null || !StringUtils.hasText(order.getCategory())) {
            return;
        }
        List<User> matched = userService.enabledEngineers().stream()
                .filter(e -> StringUtils.hasText(e.getResponsibleCategories())
                        && Arrays.asList(e.getResponsibleCategories().split("[,，]"))
                        .contains(order.getCategory()))
                .collect(Collectors.toList());
        if (matched.isEmpty()) {
            log.info("工单 {} 无匹配负责分类的工程师，留在待分派池", order.getOrderNo());
            return;
        }
        User best = null;
        int minActive = Integer.MAX_VALUE;
        for (User e : matched) {
            Integer cnt = orderMapper.selectCount(Wrappers.<RepairOrder>lambdaQuery()
                    .eq(RepairOrder::getEngineerId, e.getId())
                    .in(RepairOrder::getStatus, Arrays.asList(OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT)));
            if (cnt < minActive) {
                minActive = cnt;
                best = e;
            }
        }
        int rows = orderMapper.update(null, Wrappers.<RepairOrder>lambdaUpdate()
                .eq(RepairOrder::getId, order.getId())
                .eq(RepairOrder::getStatus, OrderStatus.PENDING_DISPATCH)
                .set(RepairOrder::getStatus, OrderStatus.CLAIMED)
                .set(RepairOrder::getEngineerId, best.getId())
                .set(RepairOrder::getEngineerName, best.getRealName()));
        if (rows > 0) {
            log(order.getId(), null, operatorName, "DISPATCH",
                    "预设规则自动分派：负责分类【" + order.getCategory() + "】匹配 → " + best.getRealName(),
                    OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED);
            notifyService.publish("order.dispatched", order.getId(), order.getOrderNo(), "新工单分派给您",
                    "工单 " + order.getOrderNo() + " 已按负责分类规则分派给您，请及时处理", List.of(best.getId()));
        }
    }

    // ==================== 查询 ====================

    /** 报修人自己的工单 */
    public List<RepairOrder> listMy(Long reporterId) {
        return orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                .eq(RepairOrder::getReporterId, reporterId)
                .orderByDesc(RepairOrder::getId));
    }

    /** 待分派工单池（抢单列表，先到先得） */
    public List<RepairOrder> listPool() {
        return orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                .eq(RepairOrder::getStatus, OrderStatus.PENDING_DISPATCH)
                .orderByAsc(RepairOrder::getId));
    }

    /** 工程师名下工单（已接单/待验收/已驳回/已完成） */
    public List<RepairOrder> listMine(Long engineerId) {
        return orderMapper.selectList(Wrappers.<RepairOrder>lambdaQuery()
                .eq(RepairOrder::getEngineerId, engineerId)
                .notIn(RepairOrder::getStatus, OrderStatus.PENDING_DISPATCH, OrderStatus.CANCELLED)
                .orderByDesc(RepairOrder::getId));
    }

    /** 管理员全部分页查询 */
    public Page<RepairOrder> adminPage(String status, String keyword, int pageNum, int pageSize) {
        Page<RepairOrder> page = new Page<>(pageNum, pageSize);
        return orderMapper.selectPage(page, Wrappers.<RepairOrder>lambdaQuery()
                .eq(StringUtils.hasText(status), RepairOrder::getStatus, status)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(RepairOrder::getOrderNo, keyword)
                        .or().like(RepairOrder::getDeviceCode, keyword)
                        .or().like(RepairOrder::getDeviceName, keyword)
                        .or().like(RepairOrder::getReporterName, keyword)
                        .or().like(RepairOrder::getContact, keyword))
                .orderByDesc(RepairOrder::getId));
    }

    /** 工单详情（含操作日志与维修记录），带数据权限校验 */
    public RepairOrder getForView(User me, Long orderId) {
        RepairOrder o = orderMapper.selectById(orderId);
        checkExists(o);
        if (Roles.REPORTER.equals(me.getRole()) && !me.getId().equals(o.getReporterId())) {
            throw new BizException("无权查看他人工单");
        }
        return o;
    }

    public List<OperationLog> logs(Long orderId) {
        return logMapper.selectList(Wrappers.<OperationLog>lambdaQuery()
                .eq(OperationLog::getOrderId, orderId)
                .orderByAsc(OperationLog::getId));
    }

    public List<RepairRecord> records(Long orderId) {
        return recordMapper.selectList(Wrappers.<RepairRecord>lambdaQuery()
                .eq(RepairRecord::getOrderId, orderId)
                .orderByAsc(RepairRecord::getId));
    }

    // ==================== 内部方法 ====================

    /** 设备解析与合法性校验：台账存在绑定；不存在返回 null（建单后由工程师核实） */
    private Device resolveDevice(Long deviceId, String deviceCode, String deviceName) {
        if (deviceId != null) {
            Device d = deviceMapper.selectById(deviceId);
            if (d == null) {
                throw new BizException("所选设备不存在，请重新选择");
            }
            return d;
        }
        if (StringUtils.hasText(deviceCode)) {
            return deviceMapper.selectOne(Wrappers.<Device>lambdaQuery()
                    .eq(Device::getDeviceCode, deviceCode.trim()));
        }
        throw new BizException("请选择台账设备或填写设备编号");
    }

    /** 重复报修判断：Redis 快速标记 + 数据库为准（同一设备 + 拦截窗口内 + 未办结状态） */
    private RepairOrder findActiveDuplicate(Device device, String deviceCode, Long excludeOrderId) {
        if (device == null && !StringUtils.hasText(deviceCode)) {
            return null;
        }
        LocalDateTime windowStart = LocalDateTime.now().minusSeconds(duplicateWindowSeconds);
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<RepairOrder> qw =
                Wrappers.<RepairOrder>lambdaQuery()
                        .in(RepairOrder::getStatus, OrderStatus.ACTIVE_STATUSES)
                        .and(w -> w.ge(RepairOrder::getCreateTime, windowStart)
                                .or().ge(RepairOrder::getUpdateTime, windowStart))
                        .ne(excludeOrderId != null, RepairOrder::getId, excludeOrderId)
                        .orderByDesc(RepairOrder::getId)
                        .last("LIMIT 1");
        if (device != null) {
            qw.eq(RepairOrder::getDeviceId, device.getId());
        } else {
            qw.eq(RepairOrder::getDeviceCode, deviceCode.trim());
        }
        return orderMapper.selectOne(qw);
    }

    /** 写入重复报修 Redis 标记（TTL = 拦截窗口），Redis 不可用时忽略 */
    private void markDupKey(Device device, String deviceCode, String orderNo) {
        String key = DUP_KEY_PREFIX + (device != null ? "D" + device.getId() : "C" + deviceCode);
        try {
            stringRedisTemplate.opsForValue().set(key, orderNo, Duration.ofSeconds(duplicateWindowSeconds));
        } catch (Exception e) {
            log.warn("[Redis] 重复报修标记写入失败（降级为数据库校验）：{}", e.getMessage());
        }
    }

    /** 校验工单存在 + 归属 + 状态 */
    private RepairOrder checkMineAndStatus(User reporter, Long orderId, String expectStatus, String action) {
        RepairOrder o = orderMapper.selectById(orderId);
        checkExists(o);
        if (!reporter.getId().equals(o.getReporterId())) {
            throw new BizException("无权操作他人工单");
        }
        if (!expectStatus.equals(o.getStatus())) {
            String hint = OrderStatus.PENDING_DISPATCH.equals(expectStatus)
                    ? "仅【待分派】状态可" + action + "（已接单工单如需撤销请联系管理员处理）"
                    : "仅【" + statusLabel(expectStatus) + "】状态可" + action;
            throw new BizException(hint);
        }
        return o;
    }

    private void checkExists(RepairOrder o) {
        if (o == null) {
            throw new BizException("工单不存在");
        }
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

    /** 写操作日志 */
    private void log(Long orderId, Long operatorId, String operatorName, String action, String detail,
                     String fromStatus, String toStatus) {
        OperationLog l = new OperationLog();
        l.setOrderId(orderId);
        l.setOperatorId(operatorId);
        l.setOperatorName(operatorName == null ? "系统" : operatorName);
        l.setAction(action);
        l.setDetail(detail);
        l.setFromStatus(fromStatus);
        l.setToStatus(toStatus);
        logMapper.insert(l);
    }

    /** URL 列表合并为逗号分隔字符串 */
    private String joinUrls(List<String> urls) {
        if (urls == null || urls.isEmpty()) {
            return null;
        }
        return urls.stream().filter(StringUtils::hasText).collect(Collectors.joining(","));
    }
}
