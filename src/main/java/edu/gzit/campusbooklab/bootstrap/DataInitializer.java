package edu.gzit.campusbooklab.bootstrap;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.gzit.campusbooklab.common.OrderStatus;
import edu.gzit.campusbooklab.common.Roles;
import edu.gzit.campusbooklab.entity.Device;
import edu.gzit.campusbooklab.entity.DeviceMaintenance;
import edu.gzit.campusbooklab.entity.Notification;
import edu.gzit.campusbooklab.entity.OperationLog;
import edu.gzit.campusbooklab.entity.RepairOrder;
import edu.gzit.campusbooklab.entity.RepairRecord;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.DeviceMaintenanceMapper;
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
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 首次启动自动初始化演示数据（账号、设备台账、保养记录、示例工单、评价、通知），已初始化则跳过。
 * 演示数据覆盖全部功能模块：服务评价、设备保养提醒、AI 故障等级、转派/催办、操作审计、大屏统计。
 */
@Slf4j
@Component
public class DataInitializer implements CommandLineRunner {

    @Autowired private UserMapper userMapper;
    @Autowired private DeviceMapper deviceMapper;
    @Autowired private DeviceMaintenanceMapper maintenanceMapper;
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
        LocalDate today = LocalDate.now();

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

        // ---------- 设备保养记录（最近维保日 + 历史记录，供保养提醒与 AI 维修建议检索） ----------
        // 设计覆盖：已逾期 2 台（气相色谱仪、数控车床）、7 天内到期 1 台（高速离心机）、其余正常
        seedMaintenance(d1, "张伟", today.minusMonths(4), "清洁光学平台、校验激光功率与光路准直，更换冷却水滤芯");
        seedMaintenance(d1, "张伟", today.minusMonths(16), "年度校准：光路准直与功率计标定");
        seedMaintenance(d2, "张伟", today.minusMonths(7), "更换进样垫与衬管，老化色谱柱，检查载气气路密封性");
        seedMaintenance(d2, "张伟", today.minusMonths(13), "年度维保：清洗检测器、更换气路过滤器");
        seedMaintenance(d3, "李强", today.minusMonths(13), "更换主轴润滑油、清理导轨切屑，检查限位开关与刀架");
        seedMaintenance(d3, "李强", today.minusMonths(25), "年度大保养：主轴精度检测与丝杠润滑");
        seedMaintenance(d4, "李强", today.minusMonths(10), "更换主轴冷却液、清理刀库并校准换刀机械手");
        seedMaintenance(d5, "李强", today.minusMonths(2), "通道自检与探头校准，清洁散热口");
        seedMaintenance(d6, "王芳", today.minusMonths(20), "清灰除尘、更换导热硅脂，检测电源与硬盘健康状态");
        seedMaintenance(d7, "王芳", today.minusMonths(8), "清理机柜滤网与风扇，检测 UPS 电池与机柜温湿度");
        seedMaintenance(d8, "张伟", today.minusMonths(6).plusDays(5), "转子配平检查、更换密封圈并清洁离心腔");
        seedMaintenance(d8, "张伟", today.minusMonths(12).plusDays(5), "年度维保：更换电机轴承并做动平衡校验");

        // ---------- 示例工单（覆盖各状态 + P0-P3 等级 + 评价 + 转派催办，看板/大屏图表均有真实数据） ----------
        // 已完成（验收通过，自动归档；已评价 5 星）
        LocalDateTime o1Finish = now.minusHours(120);
        LocalDateTime o1Rate = o1Finish.plusMinutes(35);
        RepairOrder o1 = seedOrder(student, d1, null, "激光输出功率不稳定，测量误差偏大", "15811112222",
                now.minusHours(140), OrderStatus.COMPLETED, eng1, o1Finish,
                OrderStatus.ACCEPT_PASSED, null, null, false);
        seedLog(o1, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(140));
        seedLog(o1, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(138));
        seedLog(o1, eng1, "REPAIR_SUBMIT", "第 1 次维修提交：根因 激光管老化", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(125));
        seedLog(o1, student, "ACCEPT", "验收通过，工单完成并归档", OrderStatus.WAITING_ACCEPT, OrderStatus.COMPLETED, o1Finish);
        seedLog(o1, student, "RATE", "服务评价：5 星 - 响应及时，更换激光管后测量数据恢复稳定", OrderStatus.COMPLETED, OrderStatus.COMPLETED, o1Rate);
        seedRecord(o1, eng1, 1, "激光管老化，功率衰减", "更换 He-Ne 激光管并重新校准光路", "He-Ne 激光管", "1200.00", now.minusHours(125));
        enrichOrder(o1, "P1",
                "核心测量功能异常：激光输出功率不稳定导致测量误差偏大，影响实验数据准确性",
                "检查激光管功率衰减与光路准直，必要时更换 He-Ne 激光管并重新校准光路",
                5, "响应及时，更换激光管后测量数据恢复稳定", o1Rate, o1Rate, 0, 0, null);

        // 已完成（已评价 4 星）
        LocalDateTime o2Finish = now.minusHours(48);
        LocalDateTime o2Rate = o2Finish.plusHours(2);
        RepairOrder o2 = seedOrder(teacher, d2, null, "进样针堵塞，基线漂移严重", "15833334444",
                now.minusHours(72), OrderStatus.COMPLETED, eng1, o2Finish,
                OrderStatus.ACCEPT_PASSED, null, null, false);
        seedLog(o2, teacher, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(72));
        seedLog(o2, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(70));
        seedLog(o2, eng1, "REPAIR_SUBMIT", "第 1 次维修提交：根因 进样针堵塞", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(52));
        seedLog(o2, teacher, "ACCEPT", "验收通过，工单完成并归档", OrderStatus.WAITING_ACCEPT, OrderStatus.COMPLETED, o2Finish);
        seedLog(o2, teacher, "RATE", "服务评价：4 星 - 进样针疏通后基线恢复正常，处理较及时", OrderStatus.COMPLETED, OrderStatus.COMPLETED, o2Rate);
        seedRecord(o2, eng1, 1, "进样口残留样品碳化导致堵塞", "疏通进样针、更换进样垫、老化色谱柱", "进样针、进样垫", "260.00", now.minusHours(52));
        enrichOrder(o2, "P1",
                "分析仪器核心功能失效：进样针堵塞、基线漂移严重，无法正常进行定量分析",
                "疏通或更换进样针与进样垫，老化色谱柱，检查载气纯度与流量稳定性",
                4, "进样针疏通后基线恢复正常，处理较及时", o2Rate, o2Rate, 0, 0, null);

        // 已完成（已评价 5 星）
        LocalDateTime o3Finish = now.minusHours(30);
        LocalDateTime o3Rate = o3Finish.plusMinutes(40);
        RepairOrder o3 = seedOrder(student, d5, null, "示波器 CH2 通道无信号输出", "15811112222",
                now.minusHours(50), OrderStatus.COMPLETED, eng2, o3Finish,
                OrderStatus.ACCEPT_PASSED, null, null, false);
        seedLog(o3, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(50));
        seedLog(o3, eng2, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(48));
        seedLog(o3, eng2, "REPAIR_SUBMIT", "第 1 次维修提交：根因 探头内部断线", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(34));
        seedLog(o3, student, "ACCEPT", "验收通过，工单完成并归档", OrderStatus.WAITING_ACCEPT, OrderStatus.COMPLETED, o3Finish);
        seedLog(o3, student, "RATE", "服务评价：5 星 - 工程师处理专业，通道已恢复正常", OrderStatus.COMPLETED, OrderStatus.COMPLETED, o3Rate);
        seedRecord(o3, eng2, 1, "随机探头内部断线", "更换同型号探头并完成通道校验", "示波器探头", "180.00", now.minusHours(34));
        enrichOrder(o3, "P1",
                "核心功能失效：示波器 CH2 通道无信号输出，影响实验教学使用",
                "检查通道衰减器、探头连接与内部线路，必要时更换探头并完成通道校验",
                5, "工程师处理专业，通道已恢复正常", o3Rate, o3Rate, 0, 0, null);

        // 已完成（含二次维修：验收不通过回流后重新检修；已评价 4 星）
        LocalDateTime o10Finish = now.minusHours(56);
        LocalDateTime o10Rate = o10Finish.plusHours(3);
        RepairOrder o10 = seedOrder(student, d8, null, "离心机高速档异响，转速不稳", "15811112222",
                now.minusHours(100), OrderStatus.COMPLETED, eng1, o10Finish,
                OrderStatus.ACCEPT_PASSED, null, null, false);
        o10.setAcceptFailReason("高速档仍有异响，请重新检修");
        seedLog(o10, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(100));
        seedLog(o10, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(98));
        seedLog(o10, eng1, "REPAIR_SUBMIT", "第 1 次维修提交：根因 转子不平衡", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(80));
        seedLog(o10, student, "ACCEPT_FAIL", "验收不通过：高速档仍有异响，请重新检修", OrderStatus.WAITING_ACCEPT, OrderStatus.CLAIMED, now.minusHours(78));
        seedLog(o10, eng1, "REPAIR_SUBMIT", "第 2 次维修提交：根因 电机轴承磨损", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(60));
        seedLog(o10, student, "ACCEPT", "二次维修验收通过，工单完成并归档", OrderStatus.WAITING_ACCEPT, OrderStatus.COMPLETED, o10Finish);
        seedLog(o10, student, "RATE", "服务评价：4 星 - 二次维修后异响消除，处理到位", OrderStatus.COMPLETED, OrderStatus.COMPLETED, o10Rate);
        seedRecord(o10, eng1, 1, "转子配平不佳", "重新配平转子并试运行", null, null, now.minusHours(80));
        seedRecord(o10, eng1, 2, "电机轴承磨损导致异响", "更换电机轴承并做动平衡校验", "电机轴承 ×2", "350.00", now.minusHours(60));
        enrichOrder(o10, "P1",
                "高速运转异响存在设备损坏风险：离心机高速档异响、转速不稳",
                "停机检查转子配平与电机轴承，更换轴承后做动平衡校验",
                4, "二次维修后异响消除，处理到位", o10Rate, o10Rate, 0, 0, null);

        // 已接单（P0 紧急、已超时、经历转派 1 次 + 催办 2 次，演示超时预警与催办）
        RepairOrder o4 = seedOrder(teacher, d3, null, "主轴启动报警，无法正常切削", "15833334444",
                now.minusHours(10), OrderStatus.CLAIMED, eng2, null,
                OrderStatus.ACCEPT_NONE, null, null, true);
        seedLog(o4, teacher, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(10));
        seedLog(o4, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(10).plusMinutes(30));
        seedLog(o4, admin, "TRANSFER", "转派工单：张伟 → 李强（原工程师临时调休）", OrderStatus.CLAIMED, OrderStatus.CLAIMED, now.minusHours(9));
        seedLog(o4, null, "OVERDUE", "已接单超过 120 分钟未完成维修，自动标记超时", OrderStatus.CLAIMED, OrderStatus.CLAIMED, now.minusHours(7));
        seedLog(o4, teacher, "URGE", "报修人催办：主轴报警停机，请尽快安排维修", OrderStatus.CLAIMED, OrderStatus.CLAIMED, now.minusHours(6));
        seedLog(o4, admin, "URGE", "管理员催办：工单已超时，请加急处理", OrderStatus.CLAIMED, OrderStatus.CLAIMED, now.minusMinutes(25));
        enrichOrder(o4, "P0",
                "设备完全无法启动：主轴启动报警、无法正常切削，直接中断实训教学",
                "立即断电停机并记录报警代码，检查主轴变频器、限位开关与润滑系统，必要时联系厂家检修",
                null, null, null, now.minusMinutes(25), 1, 2, now.minusMinutes(25));

        // 待分派（已超时、报修人催办 1 次）
        RepairOrder o5 = seedOrder(student, d6, null, "图形工作站开机反复重启，无法进入系统", "15811112222",
                now.minusMinutes(40), OrderStatus.PENDING_DISPATCH, null, null,
                OrderStatus.ACCEPT_NONE, null, null, true);
        seedLog(o5, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusMinutes(40));
        seedLog(o5, student, "URGE", "报修人催办：工作站无法开机，影响上机实验", OrderStatus.PENDING_DISPATCH, OrderStatus.PENDING_DISPATCH, now.minusMinutes(18));
        seedLog(o5, null, "OVERDUE", "待分派超过 30 分钟未接单，自动标记超时", OrderStatus.PENDING_DISPATCH, OrderStatus.PENDING_DISPATCH, now.minusMinutes(9));
        enrichOrder(o5, "P1",
                "设备无法开机：图形工作站反复重启，无法进入系统，影响上机实验",
                "排查电源供电、内存条接触与系统引导文件，备份硬盘数据后检测硬件",
                null, null, null, now.minusMinutes(9), 0, 1, now.minusMinutes(18));

        // 待分派（刚提交）
        RepairOrder o6 = seedOrder(teacher, d7, null, "机房服务器机柜风扇噪音大，温度偏高", "15833334444",
                now.minusMinutes(5), OrderStatus.PENDING_DISPATCH, null, null,
                OrderStatus.ACCEPT_NONE, null, null, false);
        seedLog(o6, teacher, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusMinutes(5));
        enrichOrder(o6, "P2",
                "部分功能异常：机柜风扇噪音大、温度偏高，设备尚可运行但存在过热风险",
                "清理机柜滤网，检查风扇转速与机房空调制冷效果，建议加装温湿度监控",
                null, null, null, now.minusMinutes(5), 0, 0, null);

        // 待验收（等待报修人确认）
        RepairOrder o7 = seedOrder(student, d1, null, "干涉仪气浮导轨移动时有卡顿", "15811112222",
                now.minusHours(26), OrderStatus.WAITING_ACCEPT, eng1, null,
                OrderStatus.ACCEPT_NONE, null, null, false);
        seedLog(o7, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(26));
        seedLog(o7, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(24));
        seedLog(o7, eng1, "REPAIR_SUBMIT", "第 1 次维修提交：根因 导轨异物污染", OrderStatus.CLAIMED, OrderStatus.WAITING_ACCEPT, now.minusHours(1));
        seedRecord(o7, eng1, 1, "气浮导轨有异物污染", "清洁导轨、更换气源滤芯并重新调试", "气源滤芯", "80.00", now.minusHours(1));
        enrichOrder(o7, "P2",
                "部分功能异常：气浮导轨移动卡顿，可能影响定位精度",
                "清洁气浮导轨并检查气源压力与滤芯，更换滤芯后重新调平",
                null, null, null, now.minusHours(1), 0, 0, null);

        // 已驳回（手动输入的设备编号不在台账，演示工程师驳回分支）
        RepairOrder o8 = seedOrder(teacher, null, "SB-X-999", "显微镜成像模糊（设备为借用，未入台账）", "15833334444",
                now.minusHours(8), OrderStatus.REJECTED, eng1, null,
                OrderStatus.ACCEPT_NONE, "设备不在台账：编号 SB-X-999 未录入设备台账，请核对编号或联系管理员补录台账后重新提交", null, false);
        seedLog(o8, teacher, "CREATE", "提交报修（设备待核实），等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(8));
        seedLog(o8, eng1, "CLAIM", "工程师抢单/接单", OrderStatus.PENDING_DISPATCH, OrderStatus.CLAIMED, now.minusHours(7));
        seedLog(o8, eng1, "REJECT", "驳回工单：设备不在台账，请补充设备信息", OrderStatus.CLAIMED, OrderStatus.REJECTED, now.minusHours(6));
        enrichOrder(o8, "P3",
                "轻微问题：显微镜成像模糊，无安全风险，且设备编号未入台账",
                "先核实设备编号并补录台账；检查物镜清洁度、光源亮度与调焦机构",
                null, null, null, now.minusHours(6), 0, 0, null);

        // 已取消（报修人主动取消）
        RepairOrder o9 = seedOrder(student, d4, null, "加工中心换刀机构偶发不动作", "15811112222",
                now.minusHours(72), OrderStatus.CANCELLED, null, null,
                OrderStatus.ACCEPT_NONE, null, "误报：经复查为操作不当，无需报修", false);
        seedLog(o9, student, "CREATE", "提交报修，等待分派", null, OrderStatus.PENDING_DISPATCH, now.minusHours(72));
        seedLog(o9, student, "CANCEL", "报修人取消工单：误报，经复查为操作不当", OrderStatus.PENDING_DISPATCH, OrderStatus.CANCELLED, now.minusHours(70));
        enrichOrder(o9, "P2",
                "偶发故障：换刀机构偶发不动作，设备尚可运行",
                "检查换刀电磁阀、气压与刀库定位开关，清理切屑并润滑",
                null, null, null, now.minusHours(70), 0, 0, null);

        // ---------- 通知记录（与工单状态、评价、保养预警一一对应） ----------
        seedNotification(student, "维修完成待验收", "工单 " + o7.getOrderNo() + " 维修完成（第 1 轮），请前往确认验收", "order.repair.done", o7, now.minusHours(1));
        seedNotification(eng2, "工单超时预警", "工单 " + o4.getOrderNo() + " 已接单超过 120 分钟仍未完成，请加急处理", "order.overdue", o4, now.minusHours(7));
        seedNotification(admin, "工单已取消", "报修人 陈同学 取消了工单 " + o9.getOrderNo(), "order.cancelled", o9, now.minusHours(70));
        seedNotification(admin, "新工单待分派", "工单 " + o6.getOrderNo() + " 服务器机柜（实验楼C-202）已提交，等待分派", "order.created", o6, now.minusMinutes(5));
        seedNotification(eng1, "收到服务评价", "工单 " + o1.getOrderNo() + " 获评 5 星：响应及时，更换激光管后测量数据恢复稳定", "order.rated", o1, o1Rate);
        seedNotification(admin, "设备保养预警", "气相色谱仪（SB-2024-002）、数控车床（SB-2024-003）已超期未保养，高速离心机（SB-2024-008）7 天内到期，请及时安排维保", "maintenance.remind", null, now.minusHours(2));

        log.info("========== 演示数据初始化完成：6 个账号 / 9 台设备（12 条保养记录）/ 10 张工单（4 条服务评价，P0-P3 等级齐全） ==========");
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

    /** 写入一条保养记录，并把设备「最近维保日期」同步为最新一次保养日期 */
    private void seedMaintenance(Device d, String operator, LocalDate date, String content) {
        DeviceMaintenance m = new DeviceMaintenance();
        m.setDeviceId(d.getId());
        m.setDeviceCode(d.getDeviceCode());
        m.setDeviceName(d.getDeviceName());
        m.setMaintainDate(date);
        m.setOperatorName(operator);
        m.setContent(content);
        maintenanceMapper.insert(m);
        if (d.getLastMaintenanceDate() == null || date.isAfter(d.getLastMaintenanceDate())) {
            d.setLastMaintenanceDate(date);
            deviceMapper.updateById(d);
        }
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
        o.setPriority("P2");
        o.setTransferCount(0);
        o.setUrgeCount(0);
        o.setCreateTime(createTime);
        o.setUpdateTime(finishTime != null ? finishTime : createTime);
        o.setFinishTime(finishTime);
        orderMapper.insert(o);
        o.setOrderNo(String.format("RO%08d", o.getId()));
        orderMapper.updateById(o);
        return o;
    }

    /**
     * 回写工单补充数据：AI 故障等级与依据、服务评价、转派/催办次数、最后更新时间。
     * 统一收口，保证工单表各字段与操作日志、通知、大屏统计口径一致。
     */
    private void enrichOrder(RepairOrder o, String priority, String aiReason, String aiSuggestion,
                             Integer rating, String ratingComment, LocalDateTime rateTime,
                             LocalDateTime updateTime, int transferCount, int urgeCount, LocalDateTime lastUrgeTime) {
        o.setPriority(priority);
        o.setAiReason(aiReason);
        o.setAiSuggestion(aiSuggestion);
        o.setRating(rating);
        o.setRatingComment(ratingComment);
        o.setRateTime(rateTime);
        o.setUpdateTime(updateTime != null ? updateTime : o.getUpdateTime());
        o.setTransferCount(transferCount);
        o.setUrgeCount(urgeCount);
        o.setLastUrgeTime(lastUrgeTime);
        orderMapper.updateById(o);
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

    private void seedNotification(User target, String title, String content, String type, RepairOrder o, LocalDateTime time) {
        Notification n = new Notification();
        n.setTargetUserId(target.getId());
        n.setTitle(title);
        n.setContent(content);
        n.setType(type);
        if (o != null) {
            n.setOrderId(o.getId());
            n.setOrderNo(o.getOrderNo());
        }
        // 超过 3 天的历史通知标记为已读，贴近真实使用状态
        n.setReadFlag(time.isBefore(LocalDateTime.now().minusDays(3)));
        n.setCreateTime(time);
        notificationMapper.insert(n);
    }
}
