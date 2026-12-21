-- ============ MySQL 完整模式建库建表脚本 ============
-- 执行：mysql -uroot -p < schema-mysql.sql
-- 或在客户端工具中直接运行本文件

CREATE DATABASE IF NOT EXISTS repair_system DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE repair_system;

-- 用户表：报修人员 / 维修工程师 / 管理员
CREATE TABLE IF NOT EXISTS sys_user (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    username                VARCHAR(50)  NOT NULL COMMENT '登录账号',
    password                VARCHAR(100) COMMENT 'BCrypt 加密密码',
    real_name               VARCHAR(50)  COMMENT '真实姓名',
    role                    VARCHAR(20)  NOT NULL COMMENT 'ADMIN/ENGINEER/REPORTER',
    phone                   VARCHAR(30),
    email                   VARCHAR(100),
    responsible_categories  VARCHAR(200) COMMENT '工程师负责设备分类，逗号分隔',
    responsible_area        VARCHAR(100) COMMENT '工程师负责区域',
    enabled                 TINYINT(1) DEFAULT 1 COMMENT '是否启用',
    create_time             DATETIME COMMENT '创建时间',
    update_time             DATETIME COMMENT '更新时间',
    UNIQUE KEY uk_user_username (username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户表';

-- 设备台账表
CREATE TABLE IF NOT EXISTS device (
    id                       BIGINT AUTO_INCREMENT PRIMARY KEY,
    device_code              VARCHAR(50)  NOT NULL COMMENT '设备编号',
    device_name              VARCHAR(100) COMMENT '设备名称',
    category                 VARCHAR(50)  COMMENT '设备分类',
    location                 VARCHAR(100) COMMENT '实验室位置',
    purchase_info            VARCHAR(200) COMMENT '购置信息',
    maintenance_cycle_months INT COMMENT '维保周期（月）',
    last_maintenance_date    DATE COMMENT '最近一次维保日期',
    owner_dept               VARCHAR(100) COMMENT '归属单位',
    status                   VARCHAR(20) DEFAULT 'NORMAL' COMMENT 'NORMAL正常/SCRAPPED报废',
    create_time              DATETIME,
    update_time              DATETIME,
    UNIQUE KEY uk_device_code (device_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '设备台账表';

-- 工单主表
CREATE TABLE IF NOT EXISTS repair_order (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_no           VARCHAR(20) COMMENT '工单编号 RO00000001',
    reporter_id        BIGINT COMMENT '报修人ID',
    reporter_name      VARCHAR(50) COMMENT '报修人姓名快照',
    device_id          BIGINT COMMENT '台账设备ID，未入台账为NULL',
    device_code        VARCHAR(50) COMMENT '设备编号快照',
    device_name        VARCHAR(100) COMMENT '设备名称快照',
    category           VARCHAR(50) COMMENT '设备分类快照',
    location           VARCHAR(100) COMMENT '实验室位置',
    fault_desc         VARCHAR(1000) COMMENT '故障现象',
    fault_photos       VARCHAR(1000) COMMENT '故障照片URL，逗号分隔',
    contact            VARCHAR(50) COMMENT '联系方式',
    status             VARCHAR(30) COMMENT '待分派/已接单/待验收/已驳回/已完成/已取消',
    engineer_id        BIGINT COMMENT '分派工程师ID',
    engineer_name      VARCHAR(50) COMMENT '工程师姓名',
    accept_status      VARCHAR(20) COMMENT 'NONE/PASSED/FAILED 验收状态',
    reject_reason      VARCHAR(500) COMMENT '驳回原因',
    accept_fail_reason VARCHAR(500) COMMENT '验收不通过异议理由',
    cancel_reason      VARCHAR(500) COMMENT '取消原因',
    overdue            TINYINT(1) DEFAULT 0 COMMENT '超时预警标记',
    resubmit_count     INT DEFAULT 0 COMMENT '驳回后重新提交次数',
    priority           VARCHAR(10) DEFAULT 'P2' COMMENT '故障等级 P0紧急/P1高/P2中/P3低',
    ai_reason          VARCHAR(1000) COMMENT 'AI判断依据',
    ai_suggestion      VARCHAR(1000) COMMENT 'AI维修建议',
    rating             INT COMMENT '服务评分1-5星',
    rating_comment     VARCHAR(500) COMMENT '服务评价评语',
    rate_time          DATETIME COMMENT '评价时间',
    transfer_count     INT DEFAULT 0 COMMENT '工单转派次数',
    urge_count         INT DEFAULT 0 COMMENT '催办次数',
    last_urge_time     DATETIME COMMENT '最近催办时间（限频）',
    create_time        DATETIME COMMENT '提交时间',
    update_time        DATETIME,
    finish_time        DATETIME COMMENT '完成归档时间',
    KEY idx_order_status (status),
    KEY idx_order_device (device_id),
    KEY idx_order_engineer (engineer_id),
    KEY idx_order_reporter (reporter_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '报修工单主表';

-- 维修记录表（每轮维修一条，支持二次维修）
CREATE TABLE IF NOT EXISTS repair_record (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id      BIGINT COMMENT '工单ID',
    engineer_id   BIGINT COMMENT '维修工程师ID',
    engineer_name VARCHAR(50),
    repair_round  INT COMMENT '第几次维修',
    root_cause    VARCHAR(500) COMMENT '故障根因',
    solution      VARCHAR(500) COMMENT '维修方案',
    parts         VARCHAR(200) COMMENT '更换配件',
    cost          DECIMAL(10, 2) COMMENT '维修费用（可选）',
    photos        VARCHAR(1000) COMMENT '检修图片URL，逗号分隔',
    repair_time   DATETIME COMMENT '维修时间',
    create_time   DATETIME,
    KEY idx_record_order (order_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '维修记录表';

-- 操作日志表：每一步状态变更
CREATE TABLE IF NOT EXISTS operation_log (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id      BIGINT COMMENT '工单ID',
    operator_id   BIGINT COMMENT '操作人ID，系统操作为NULL',
    operator_name VARCHAR(50) COMMENT '操作人姓名',
    action        VARCHAR(30) COMMENT 'CREATE/CLAIM/DISPATCH/REPAIR_SUBMIT/REJECT/RESUBMIT/CANCEL/ACCEPT/ACCEPT_FAIL/FORCE_CANCEL/OVERDUE',
    detail        VARCHAR(1000) COMMENT '变更内容',
    from_status   VARCHAR(30) COMMENT '变更前状态',
    to_status     VARCHAR(30) COMMENT '变更后状态',
    create_time   DATETIME COMMENT '变更时间',
    KEY idx_log_order (order_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '操作日志表';

-- 通知记录表：消息推送记录
CREATE TABLE IF NOT EXISTS notification (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    target_user_id BIGINT COMMENT '推送对象ID',
    title          VARCHAR(100) COMMENT '标题',
    content        VARCHAR(500) COMMENT '内容',
    type           VARCHAR(50) COMMENT '事件类型 order.created 等',
    order_id       BIGINT,
    order_no       VARCHAR(20),
    read_flag      TINYINT(1) DEFAULT 0 COMMENT '是否已读',
    create_time    DATETIME COMMENT '推送时间',
    KEY idx_notify_target (target_user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '通知记录表';

-- 设备保养记录表：每次维保一条，可追溯
CREATE TABLE IF NOT EXISTS device_maintenance (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    device_id     BIGINT COMMENT '设备ID',
    device_code   VARCHAR(50) COMMENT '设备编号快照',
    device_name   VARCHAR(100) COMMENT '设备名称快照',
    maintain_date DATE COMMENT '维保日期',
    operator_name VARCHAR(50) COMMENT '维保人',
    content       VARCHAR(500) COMMENT '维保内容',
    create_time   DATETIME,
    KEY idx_maint_device (device_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '设备保养记录表';

-- 任务调度中心：可管理的定时任务配置
CREATE TABLE IF NOT EXISTS scheduled_job (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    job_key          VARCHAR(50) NOT NULL COMMENT '任务唯一标识',
    job_name         VARCHAR(100) COMMENT '任务名称',
    description      VARCHAR(300) COMMENT '任务说明',
    cron             VARCHAR(80) COMMENT 'Cron 表达式（6 位：秒 分 时 日 月 周）',
    enabled          TINYINT(1) DEFAULT 1 COMMENT '是否启用',
    last_run_time    DATETIME COMMENT '上次执行时间',
    last_status      VARCHAR(20) COMMENT '上次执行状态 SUCCESS/FAIL/SKIP',
    last_message     VARCHAR(500) COMMENT '上次执行结果说明',
    last_duration_ms BIGINT COMMENT '上次执行耗时（毫秒）',
    run_count        INT DEFAULT 0 COMMENT '累计执行次数',
    create_time      DATETIME,
    update_time      DATETIME,
    UNIQUE KEY uk_sched_job_key (job_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '定时任务配置表';

-- 定时任务执行记录
CREATE TABLE IF NOT EXISTS scheduled_job_log (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    job_id       BIGINT COMMENT '任务ID',
    job_key      VARCHAR(50) COMMENT '任务标识快照',
    job_name     VARCHAR(100) COMMENT '任务名称快照',
    trigger_type VARCHAR(20) COMMENT '触发方式 SCHEDULE/MANUAL',
    status       VARCHAR(20) COMMENT '执行状态 SUCCESS/FAIL/SKIP',
    message      VARCHAR(500) COMMENT '执行结果说明',
    start_time   DATETIME COMMENT '开始时间',
    duration_ms  BIGINT COMMENT '耗时（毫秒）',
    create_time  DATETIME,
    KEY idx_sched_log_job (job_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '定时任务执行记录表';
