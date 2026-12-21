package edu.gzit.campusbooklab.bootstrap;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.gzit.campusbooklab.common.OrderStatus;
import edu.gzit.campusbooklab.common.Roles;
import edu.gzit.campusbooklab.entity.Device;
import edu.gzit.campusbooklab.entity.Notification;
import edu.gzit.campusbooklab.entity.OperationLog;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.entity.RepairRecord;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.DeviceMapper;
import edu.gzit.campusbooklab.mapper.NotificationMapper;
import edu.gzit.campusbooklab.mapper.OperationLogMapper;
import edu.gzit.campusbooklab.mapper.RepairOrderMapper;
import edu.gzit.campusbooklab.mapper.RepairRecordMapper;
import edu.gzit.campusbooklab.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 首次启动自动初始化演示数据（账号、设备台账、示例工单），已初始化则跳过 */
@Slf4j
@Component
public class DataInitializer implements CommandLineRunner {

    @Autowired private UserMapper userMapper;
    @Autowired private DeviceMapper deviceMapper;
    @Autowired private RepairOrderMapper orderMapper;
    @Autowired private RepairRecordMapper recordMapper;
    @Autowired private OperationLogMapper logMapper;
    @Autowired private NotificationMapper notificationMapper;
    @Autowired private PasswordEncoder passwordEncoder;

    @Override
    public void run(String... args) {
        if (userMapper.selectCount(Wrappers.emptyWrapper()) > 0) {
            return;
        }
        log.info("========== 初始化演示数据 ==========");
        LocalDateTime now = LocalDateTime.now();

        // ---------- 用户 ----------
        User admin = seedUser("admin", "admin123", "系统管理员", Roles.ADMIN, "13900000001", null, null, null);
        User eng1 = seedUser("engineer1", "123456", "张伟", Roles.ENGINEER, "13900000002", null, "光学仪器,分析仪器", "实验楼A");
        User eng2 = seedUser("engineer2", "123456", "李强", Roles.ENGINEER, "13900000003", null, "机床,电子设备", "实验楼B");
        User eng3 = seedUser("engineer3", "123456", "王芳", Roles.ENGINEER, "13900000004", null, "计算机设备,电子设备", "实验楼C");
        User student = seedUser("student", "123456", "陈同学", Roles.REPORTER, "15811112222", "student@gzit.edu.cn", null, null);
        User teacher = seedUser("teacher", "123456", "刘老师", Roles.REPORTER, "15833334444", "teacher@gzit.edu.cn", null, null);

        // ---------- 设备台账 ----------
        Device d1 = seedDevice("SB-2024-001", "激光干涉仪", "光学仪器", "实验楼A-301", "2023-05 购入，单价 8.6 万", 12, "光电学院");
        Device d2 = seedDevice("SB-2024-002", "气相色谱仪", "分析仪器", "实验楼A-402", "2022-11 购入，单价 15.2 万", 6, "化学化工学院");
        Device d3 = seedDevice("SB-2024-003", "数控车床", "机床", "实验楼B-101", "2021-09 购入，单价 22 万", 12, "机械学院");
        Device d4 = seedDevice("SB-2024-004", "立式加工中心", "机床", "实验楼B-102", "2021-09 购入，单价 45 万", 12, "机械学院");
        Device d5 = seedDevice("SB-2024-005", "数字示波器", "电子设备", "实验楼B-203", "2023-03 购入，单价 1.8 万", 12, "电信学院");
        Device d6 = seedDevice("SB-2024-006", "图形工作站", "计算机设备", "实验楼C-201", "2023-08 购入，单价 3.5 万", 24, "计算机学院");
        Device d7 = seedDevice("SB-2024-007", "服务器机柜", "计算机设备", "实验楼C-202", "2022-06 购入，单价 6 万", 24, "计算机学院");
        Device d8 = seedDevice("SB-2024-008", "高速离心机", "分析仪器", "实验楼A-305", "2022-04 购入，单价 4.2 万", 6, "生命科学学院");
        seedDevice("SB-2020-009", "老式光谱仪", "光学仪器", "实验楼A-101", "2018-01 购入，已报废", 12, "光电学院（已报废）", "SCRAPPED");

        // ---------- 示例工单（覆盖各状态，看板图表有数据） ----------
        // 已完成（验收通过，自动归档）
        RepairOrder o1 = seedOrder(student, d1, null, "激光输出功率不稳定，测量误差偏大", "15811112222",
                now.minusHours(140), OrderStatus.COMPLETED, eng1, now.minusHours(120),
                OrderStatus.ACCEPT_PASSED, null, null, false);
        seedLog(o1, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(140));
        seedLog(o1, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(138));
        seedLog(o1, eng1, "REPAIR_SUBMIT", "第 1 次维修提交：根因 激光管老化", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(125));
        seedLog(o1, student, "ACCEPT", "验收通过，工单完成并归档", OrderStatus.WAITING_ACCEPT, OrderStatus.COMPLETED, now.minusHours(120));
        seedRecord(o1, eng1, 1, "激光管老化，功率衰减", "更换 He-Ne 激光管并重新校准光路", "He-Ne 激光管", "1200.00", now.minusHours(125));

        RepairOrder o2 = seedOrder(teacher, d2, null, "进样针堵塞，基线漂移严重", "15833334444",
                now.minusHours(72), OrderStatus.COMPLETED, eng1, now.minusHours(48),
                OrderStatus.ACCEPT_PASSED, null, null, false);
        seedLog(o2, teacher, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(72));
        seedLog(o2, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(70));
        seedLog(o2, eng1, "REPAIR_SUBMIT", "第 1 次维修提交：根因 进样针堵塞", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(52));
        seedLog(o2, teacher, "ACCEPT", "验收通过，工单完成并归档", OrderStatus.WAITING_ACCEPT, OrderStatus.COMPLETED, now.minusHours(48));
        seedRecord(o2, eng1, 1, "进样口残留样品碳化导致堵塞", "疏通进样针、更换进样垫、老化色谱柱", "进样针、进样垫", "260.00", now.minusHours(52));

        RepairOrder o3 = seedOrder(student, d5, null, "示波器 CH2 通道无信号输出", "15811112222",
                now.minusHours(50), OrderStatus.COMPLETED, eng2, now.minusHours(30),
                OrderStatus.ACCEPT_PASSED, null, null, false);
        seedLog(o3, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(50));
        seedLog(o3, eng2, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(48));
        seedLog(o3, eng2, "REPAIR_SUBMIT", "第 1 次维修提交：根因 探头内部断线", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(34));
        seedLog(o3, student, "ACCEPT", "验收通过，工单完成并归档", OrderStatus.WAITING_ACCEPT, OrderStatus.COMPLETED, now.minusHours(30));
        seedRecord(o3, eng2, 1, "随机探头内部断线", "更换同型号探头并完成通道校验", "示波器探头", "180.00", now.minusHours(34));

        // 已完成（含二次维修：验收不通过回流后重新检修）
        RepairOrder o10 = seedOrder(student, d8, null, "离心机高速档异响，转速不稳", "15811112222",
                now.minusHours(100), OrderStatus.COMPLETED, eng1, now.minusHours(56),
                OrderStatus.ACCEPT_PASSED, null, null, false);
        seedLog(o10, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(100));
        seedLog(o10, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(98));
        seedLog(o10, eng1, "REPAIR_SUBMIT", "第 1 次维修提交：根因 转子不平衡", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(80));
        seedLog(o10, student, "ACCEPT_FAIL", "验收不通过：高速档仍有异响，请重新检修", OrderStatus.WAITING_ACCEPT, OrderStatus.CLAIMED, now.minusHours(78));
        seedLog(o10, eng1, "REPAIR_SUBMIT", "第 2 次维修提交：根因 电机轴承磨损", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(60));
        seedLog(o10, student, "ACCEPT", "二次维修验收通过，工单完成并归档", OrderStatus.WAITING_ACCEPT, OrderStatus.COMPLETED, now.minusHours(56));
        seedRecord(o10, eng1, 1, "转子配平不佳", "重新配平转子并试运行", null, null, now.minusHours(80));
        seedRecord(o10, eng1, 2, "电机轴承磨损导致异响", "更换电机轴承并做动平衡校验", "电机轴承 ×2", "350.00", now.minusHours(60));

        // 已接单（已超时，演示超时预警）
        RepairOrder o4 = seedOrder(teacher, d3, null, "主轴启动报警，无法正常切削", "15833334444",
                now.minusHours(10), OrderStatus.CLAIMED, eng2, null,
                OrderStatus.ACCEPT_NONE, null, null, true);
        seedLog(o4, teacher, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(10));
        seedLog(o4, eng2, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(9));
        seedLog(o4, null, "OVERDUE", "已接单超过 120 分钟未完成维修，自动标记超时", OrderStatus.CLAIMED, OrderStatus.CLAIMED, now.minusHours(7));

        // 待分派（一张接近超时线、一张刚提交）
        RepairOrder o5 = seedOrder(student, d6, null, "图形工作站开机反复重启，无法进入系统", "15811112222",
                now.minusMinutes(40), OrderStatus.PENDING_DISPATCH, null, null,
                OrderStatus.ACCEPT_NONE, null, null, false);
        seedLog(o5, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusMinutes(40));

        RepairOrder o6 = seedOrder(teacher, d7, null, "机房服务器机柜风扇噪音大，温度偏高", "15833334444",
                now.minusMinutes(5), OrderStatus.PENDING_DISPATCH, null, null,
                OrderStatus.ACCEPT_NONE, null, null, false);
        seedLog(o6, teacher, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusMinutes(5));

        // 待验收（等待报修人确认）
        RepairOrder o7 = seedOrder(student, d1, null, "干涉仪气浮导轨移动时有卡顿", "15811112222",
                now.minusHours(26), OrderStatus.WAITING_ACCEPT, eng1, null,
                OrderStatus.ACCEPT_NONE, null, null, false);
        seedLog(o7, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(26));
        seedLog(o7, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(24));
        seedLog(o7, eng1, "REPAIR_SUBMIT", "第 1 次维修提交：根因 导轨异物污染", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(1));
        seedRecord(o7, eng1, 1, "气浮导轨有异物污染", "清洁导轨、更换气源滤芯并重新调试", "气源滤芯", "80.00", now.minusHours(1));

        // 已驳回（手动输入的设备编号不在台账，演示工程师驳回分支）
        RepairOrder o8 = seedOrder(teacher, null, "SB-X-999", "显微镜成像模糊（设备为借用，未入台账）", "15833334444",
                now.minusHours(8), OrderStatus.REJECTED, eng1, null,
                OrderStatus.ACCEPT_NONE, "设备不在台账：编号 SB-X-999 未录入设备台账，请核对编号或联系管理员补录台账后重新提交", null, false);
        seedLog(o8, teacher, "CREATE", "提交报修（设备待核实），等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(8));
        seedLog(o8, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(7));
        seedLog(o8, eng1, "REJECT", "驳回工单：设备不在台账，请补充设备信息", OrderStatus.CLAIMED, OrderStatus.REJECTED, now.minusHours(6));

        // 已取消（报修人主动取消）
        RepairOrder o9 = seedOrder(student, d4, null, "加工中心换刀机构偶发不动作", "15811112222",
                now.minusHours(72), OrderStatus.CANCELLED, null, null,
                OrderStatus.ACCEPT_NONE, null, "误报：经复查为操作不当，无需报修", false);
        seedLog(o9, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(72));
        seedLog(o9, student, "CANCEL", "报修人取消工单：误报，经复查为操作不当", OrderStatus.PENDING_DISPATCH, OrderStatus.CANCELLED, now.minusHours(70));

        // ---------- 通知记录 ----------
        seedNotification(student, "维修完成待验收", "工单 " + o7.getOrderNo() + " 维修完成（第 1 轮），请前往确认验收", "order.repair.done", o7);
        seedNotification(eng1, "工单超时预警", "工单 " + o4.getOrderNo() + " 已接单超过 120 分钟仍未完成，请加急处理", "order.overdue", o4);
        seedNotification(admin, "工单已取消", "报修人 陈同学 取消了工单 " + o9.getOrderNo(), "order.cancelled", o9);

        log.info("========== 演示数据初始化完成：6 个账号 / 9 台设备 / 10 张工单 ==========");
        log.info("演示账号：admin/admin123（管理员）  engineer1/123456（张伟）  engineer2/123456（李强）  engineer3/123456（王芳）  student/123456（陈同学）  teacher/123456（刘老师）");
    }

    // ==================== 私有构建方法 ====================

    private User seedUser(String username, String pwd, String realName, String role,
                          String phone, String email, String categories, String area) {
        User u = new User();
        u.setUsername(username);
        u.setPassword(passwordEncoder.encode(pwd));
        u.setRealName(realName);
        u.setRole(role);
        u.setPhone(phone);
        u.setEmail(email);
        u.setResponsibleCategories(categories);
        u.setResponsibleArea(area);
        u.setEnabled(true);
        userMapper.insert(u);
        return u;
    }

    private Device seedDevice(String code, String name, String category, String location,
                              String purchaseInfo, Integer cycle, String ownerDept) {
        return seedDevice(code, name, category, location, purchaseInfo, cycle, ownerDept, "NORMAL");
    }

    private Device seedDevice(String code, String name, String category, String location,
                              String purchaseInfo, Integer cycle, String ownerDept, String status) {
        Device d = new Device();
        d.setDeviceCode(code);
        d.setDeviceName(name);
        d.setCategory(category);
        d.setLocation(location);
        d.setPurchaseInfo(purchaseInfo);
        d.setMaintenanceCycleMonths(cycle);
        d.setOwnerDept(ownerDept);
        d.setStatus(status);
        deviceMapper.insert(d);
        return d;
    }

    private RepairOrder seedOrder(User reporter, Device device, String manualCode, String faultDesc, String contact,
                                  LocalDateTime createTime, String status, User engineer, LocalDateTime finishTime,
                                  String acceptStatus, String rejectReason, String cancelReason, boolean overdue) {
        RepairOrder o = new RepairOrder();
        o.setReporterId(reporter.getId());
        o.setReporterName(reporter.getRealName());
        if (device != null) {
            o.setDeviceId(device.getId());
            o.setDeviceCode(device.getDeviceCode());
            o.setDeviceName(device.getDeviceName());
            o.setCategory(device.getCategory());
            o.setLocation(device.getLocation());
        } else {
            o.setDeviceCode(manualCode);
            o.setDeviceName("设备待核实");
            o.setCategory("");
            o.setLocation("实验楼A-101");
        }
        o.setFaultDesc(faultDesc);
        o.setContact(contact);
        o.setStatus(status);
        if (engineer != null) {
            o.setEngineerId(engineer.getId());
            o.setEngineerName(engineer.getRealName());
        }
        o.setAcceptStatus(acceptStatus);
        o.setRejectReason(rejectReason);
        o.setCancelReason(cancelReason);
        o.setOverdue(overdue);
        o.setResubmitCount(0);
        o.setCreateTime(createTime);
        o.setUpdateTime(finishTime != null ? finishTime : createTime);
        o.setFinishTime(finishTime);
        orderMapper.insert(o);
        o.setOrderNo(String.format("RO%08d", o.getId()));
        orderMapper.updateById(o);
        return o;
    }

    private void seedLog(RepairOrder o, User operator, String action, String detail,
                         String fromStatus, String toStatus, LocalDateTime time) {
        OperationLog l = new OperationLog();
        l.setOrderId(o.getId());
        l.setOperatorId(operator == null ? null : operator.getId());
        l.setOperatorName(operator == null ? "系统" : operator.getRealName());
        l.setAction(action);
        l.setDetail(detail);
        l.setFromStatus(fromStatus);
        l.setToStatus(toStatus);
        l.setCreateTime(time);
        logMapper.insert(l);
    }

    private void seedRecord(RepairOrder o, User eng, int round, String rootCause, String solution,
                            String parts, String cost, LocalDateTime time) {
        RepairRecord r = new RepairRecord();
        r.setOrderId(o.getId());
        r.setEngineerId(eng.getId());
        r.setEngineerName(eng.getRealName());
        r.setRepairRound(round);
        r.setRootCause(rootCause);
        r.setSolution(solution);
        r.setParts(parts);
        r.setCost(cost == null ? null : new BigDecimal(cost));
        r.setRepairTime(time);
        r.setCreateTime(time);
        recordMapper.insert(r);
    }

    private void seedNotification(User target, String title, String content, String type, RepairOrder o) {
        Notification n = new Notification();
        n.setTargetUserId(target.getId());
        n.setTitle(title);
        n.setContent(content);
        n.setType(type);
        n.setOrderId(o.getId());
        n.setOrderNo(o.getOrderNo());
        n.setReadFlag(false);
        n.setCreateTime(LocalDateTime.now().minusHours(1));
        notificationMapper.insert(n);
    }
}
