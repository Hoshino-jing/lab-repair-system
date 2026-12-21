-- ============ 演示模式 H2 建表脚本（MODE=MySQL，启动时自动执行） ============

-- 用户表：报修人员 / 维修工程师 / 管理员
CREATE TABLE IF NOT EXISTS sys_user (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    username                VARCHAR(50)  NOT NULL,
    password                VARCHAR(100),
    real_name               VARCHAR(50),
    role                    VARCHAR(20)  NOT NULL,
    phone                   VARCHAR(30),
    email                   VARCHAR(100),
    responsible_categories  VARCHAR(200),
    responsible_area        VARCHAR(100),
    enabled                 BOOLEAN DEFAULT TRUE,
    create_time             DATETIME,
    update_time             DATETIME,
    CONSTRAINT uk_user_username UNIQUE (username)
);

-- 设备台账表
CREATE TABLE IF NOT EXISTS device (
    id                       BIGINT AUTO_INCREMENT PRIMARY KEY,
    device_code              VARCHAR(50)  NOT NULL,
    device_name              VARCHAR(100),
    category                 VARCHAR(50),
    location                 VARCHAR(100),
    purchase_info            VARCHAR(200),
    maintenance_cycle_months INT,
    last_maintenance_date    DATE,
    owner_dept               VARCHAR(100),
    status                   VARCHAR(20) DEFAULT 'NORMAL',
    create_time              DATETIME,
    update_time              DATETIME,
    CONSTRAINT uk_device_code UNIQUE (device_code)
);

-- 工单主表
CREATE TABLE IF NOT EXISTS repair_order (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_no           VARCHAR(20),
    reporter_id        BIGINT,
    reporter_name      VARCHAR(50),
    device_id          BIGINT,
    device_code        VARCHAR(50),
    device_name        VARCHAR(100),
    category           VARCHAR(50),
    location           VARCHAR(100),
    fault_desc         VARCHAR(1000),
    fault_photos       VARCHAR(1000),
    contact            VARCHAR(50),
    status             VARCHAR(30),
    engineer_id        BIGINT,
    engineer_name      VARCHAR(50),
    accept_status      VARCHAR(20),
    reject_reason      VARCHAR(500),
    accept_fail_reason VARCHAR(500),
    cancel_reason      VARCHAR(500),
    overdue            BOOLEAN DEFAULT FALSE,
    resubmit_count     INT DEFAULT 0,
    priority           VARCHAR(10) DEFAULT 'P2',
    ai_reason          VARCHAR(1000),
    ai_suggestion      VARCHAR(1000),
    rating             INT,
    rating_comment     VARCHAR(500),
    rate_time          DATETIME,
    transfer_count     INT DEFAULT 0,
    urge_count         INT DEFAULT 0,
    last_urge_time     DATETIME,
    create_time        DATETIME,
    update_time        DATETIME,
    finish_time        DATETIME
);
CREATE INDEX IF NOT EXISTS idx_order_status ON repair_order (status);
CREATE INDEX IF NOT EXISTS idx_order_device ON repair_order (device_id);
CREATE INDEX IF NOT EXISTS idx_order_engineer ON repair_order (engineer_id);
CREATE INDEX IF NOT EXISTS idx_order_reporter ON repair_order (reporter_id);

-- 维修记录表（每轮维修一条）
CREATE TABLE IF NOT EXISTS repair_record (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id      BIGINT,
    engineer_id   BIGINT,
    engineer_name VARCHAR(50),
    repair_round  INT,
    root_cause    VARCHAR(500),
    solution      VARCHAR(500),
    parts         VARCHAR(200),
    cost          DECIMAL(10, 2),
    photos        VARCHAR(1000),
    repair_time   DATETIME,
    create_time   DATETIME
);
CREATE INDEX IF NOT EXISTS idx_record_order ON repair_record (order_id);

-- 操作日志表：每一步状态变更
CREATE TABLE IF NOT EXISTS operation_log (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id      BIGINT,
    operator_id   BIGINT,
    operator_name VARCHAR(50),
    action        VARCHAR(30),
    detail        VARCHAR(1000),
    from_status   VARCHAR(30),
    to_status     VARCHAR(30),
    create_time   DATETIME
);
CREATE INDEX IF NOT EXISTS idx_log_order ON operation_log (order_id);

-- 通知记录表：消息推送记录
CREATE TABLE IF NOT EXISTS notification (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    target_user_id BIGINT,
    title          VARCHAR(100),
    content        VARCHAR(500),
    type           VARCHAR(50),
    order_id       BIGINT,
    order_no       VARCHAR(20),
    read_flag      BOOLEAN DEFAULT FALSE,
    create_time    DATETIME
);
CREATE INDEX IF NOT EXISTS idx_notify_target ON notification (target_user_id);

-- ============ 新增功能兼容：已有库升级（IF NOT EXISTS 保证重复执行安全） ============
ALTER TABLE device ADD COLUMN IF NOT EXISTS last_maintenance_date DATE;
ALTER TABLE repair_order ADD COLUMN IF NOT EXISTS rating INT;
ALTER TABLE repair_order ADD COLUMN IF NOT EXISTS rating_comment VARCHAR(500);
ALTER TABLE repair_order ADD COLUMN IF NOT EXISTS rate_time DATETIME;
ALTER TABLE repair_order ADD COLUMN IF NOT EXISTS transfer_count INT DEFAULT 0;
ALTER TABLE repair_order ADD COLUMN IF NOT EXISTS urge_count INT DEFAULT 0;
ALTER TABLE repair_order ADD COLUMN IF NOT EXISTS last_urge_time DATETIME;

-- 设备保养记录表：每次维保一条，可追溯
CREATE TABLE IF NOT EXISTS device_maintenance (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    device_id     BIGINT,
    device_code   VARCHAR(50),
    device_name   VARCHAR(100),
    maintain_date DATE,
    operator_name VARCHAR(50),
    content       VARCHAR(500),
    create_time   DATETIME
);
CREATE INDEX IF NOT EXISTS idx_maint_device ON device_maintenance (device_id);

-- 服务评价统计视图所需索引
CREATE INDEX IF NOT EXISTS idx_order_rating ON repair_order (rating);

-- ============ 任务调度中心 ============
-- 可管理的定时任务配置：由调度中心动态注册 Cron，管理端可启停、改 Cron、立即执行
CREATE TABLE IF NOT EXISTS scheduled_job (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    job_key          VARCHAR(50) NOT NULL,
    job_name         VARCHAR(100),
    description      VARCHAR(300),
    cron             VARCHAR(80),
    enabled          BOOLEAN DEFAULT TRUE,
    last_run_time    DATETIME,
    last_status      VARCHAR(20),
    last_message     VARCHAR(500),
    last_duration_ms BIGINT,
    run_count        INT DEFAULT 0,
    create_time      DATETIME,
    update_time      DATETIME
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sched_job_key ON scheduled_job (job_key);

-- 定时任务执行记录：每次定时/手动触发留痕，方便排查
CREATE TABLE IF NOT EXISTS scheduled_job_log (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    job_id       BIGINT,
    job_key      VARCHAR(50),
    job_name     VARCHAR(100),
    trigger_type VARCHAR(20),
    status       VARCHAR(20),
    message      VARCHAR(500),
    start_time   DATETIME,
    duration_ms  BIGINT,
    create_time  DATETIME
);
CREATE INDEX IF NOT EXISTS idx_sched_log_job ON scheduled_job_log (job_id);
