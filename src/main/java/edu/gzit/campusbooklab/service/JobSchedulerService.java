package edu.gzit.campusbooklab.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.gzit.campusbooklab.common.BizException;
import edu.gzit.campusbooklab.dto.JobCronReq;
import edu.gzit.campusbooklab.dto.JobToggleReq;
import edu.gzit.campusbooklab.entity.ScheduledJob;
import edu.gzit.campusbooklab.entity.ScheduledJobLog;
import edu.gzit.campusbooklab.mapper.ScheduledJobLogMapper;
import edu.gzit.campusbooklab.mapper.ScheduledJobMapper;
import edu.gzit.campusbooklab.task.TimeoutChecker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

/**
 * 任务调度中心：
 * 1. 启动时确保 scheduled_job 预留任务存在，并把启用的任务按 Cron 动态注册到线程池；
 * 2. 支持管理端启用/停用、修改 Cron（立即生效）、手动执行、查看执行记录；
 * 3. 使用 Redis 分布式锁防止同一任务并发执行，Redis 不可用时降级为直接执行；
 * 4. 每次执行结果回写任务表并写入 scheduled_job_log 执行记录。
 */
@Slf4j
@Service
public class JobSchedulerService implements ApplicationRunner {

    public static final String JOB_TIMEOUT_CHECK = "TIMEOUT_CHECK";
    public static final String JOB_MAINTENANCE_REMIND = "MAINTENANCE_REMIND";
    public static final String JOB_DAILY_REPORT = "DAILY_REPORT";
    public static final String JOB_WEEKLY_REPORT = "WEEKLY_REPORT";

    private static final String LOCK_PREFIX = "repair:job:lock:";
    private static final int MAX_LOGS_PER_JOB = 100;
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Autowired
    private ScheduledJobMapper jobMapper;
    @Autowired
    private ScheduledJobLogMapper logMapper;
    @Autowired
    private StringRedisTemplate stringRedisTemplate;
    @Autowired
    private TimeoutChecker timeoutChecker;
    @Autowired
    private EnhanceService enhanceService;
    @Autowired
    private StatsService statsService;
    @Autowired
    private NotifyService notifyService;

    @Value("${repair.scheduler.enabled:true}")
    private boolean schedulerEnabled;

    @Value("${repair.scheduler.pool-size:4}")
    private int poolSize;

    private ThreadPoolTaskScheduler taskScheduler;

    /** 已注册的任务：jobKey -> 定时 Future */
    private final Map<String, ScheduledFuture<?>> futures = new ConcurrentHashMap<>();

    // ==================== 生命周期 ====================

    @Override
    public void run(ApplicationArguments args) {
        taskScheduler = new ThreadPoolTaskScheduler();
        taskScheduler.setPoolSize(Math.max(1, poolSize));
        taskScheduler.setThreadNamePrefix("sched-job-");
        taskScheduler.setWaitForTasksToCompleteOnShutdown(true);
        taskScheduler.setAwaitTerminationSeconds(20);
        taskScheduler.initialize();

        ensureDefaultJobs();
        if (schedulerEnabled) {
            reloadAll();
        } else {
            log.info("[调度] repair.scheduler.enabled=false，定时任务不会自动触发（仍可在管理端手动执行）");
        }
        log.info("[调度] 任务调度中心已启动，已注册 {} 个定时任务", futures.size());
    }

    @PreDestroy
    public void shutdown() {
        futures.values().forEach(f -> f.cancel(false));
        futures.clear();
        if (taskScheduler != null) {
            taskScheduler.shutdown();
        }
    }

    /** 预留任务（首次启动写入 scheduled_job，后续保留管理员修改过的配置） */
    private void ensureDefaultJobs() {
        LocalDateTime now = LocalDateTime.now();
        createIfAbsent(JOB_TIMEOUT_CHECK, "工单超时扫描",
                "每分钟扫描待分派、已接单工单，超过时限自动标记超时并提醒负责人与管理员", "0 * * * * ?", now);
        createIfAbsent(JOB_MAINTENANCE_REMIND, "设备保养到期提醒",
                "每日 08:00 检查设备维保周期，对已逾期、7 天内到期的设备向管理员推送保养提醒", "0 0 8 * * ?", now);
        createIfAbsent(JOB_DAILY_REPORT, "每日工单简报",
                "每日 18:00 汇总当日工单受理、办结、超时与评价情况，向管理员推送简报", "0 0 18 * * ?", now);
        createIfAbsent(JOB_WEEKLY_REPORT, "每周工单周报",
                "每周一 09:00 汇总近 7 日工单趋势与未办结情况，向管理员推送周报", "0 0 9 ? * MON", now);
    }

    private void createIfAbsent(String key, String name, String desc, String cron, LocalDateTime now) {
        Integer exists = jobMapper.selectCount(Wrappers.<ScheduledJob>lambdaQuery().eq(ScheduledJob::getJobKey, key));
        if (exists != null && exists > 0) {
            return;
        }
        ScheduledJob job = new ScheduledJob();
        job.setJobKey(key);
        job.setJobName(name);
        job.setDescription(desc);
        job.setCron(cron);
        job.setEnabled(true);
        job.setRunCount(0);
        job.setCreateTime(now);
        job.setUpdateTime(now);
        jobMapper.insert(job);
    }

    /** 取消全部已注册任务，再按数据库配置重新注册 */
    private void reloadAll() {
        futures.values().forEach(f -> f.cancel(false));
        futures.clear();
        List<ScheduledJob> jobs = jobMapper.selectList(Wrappers.<ScheduledJob>lambdaQuery().orderByAsc(ScheduledJob::getId));
        for (ScheduledJob job : jobs) {
            if (Boolean.TRUE.equals(job.getEnabled())) {
                schedule(job);
            }
        }
    }

    private void schedule(ScheduledJob job) {
        if (!schedulerEnabled || taskScheduler == null) {
            return;
        }
        cancelFuture(job.getJobKey());
        try {
            ScheduledFuture<?> future = taskScheduler.schedule(
                    () -> executeJob(job.getId(), "SCHEDULE"), new CronTrigger(job.getCron()));
            if (future != null) {
                futures.put(job.getJobKey(), future);
            }
        } catch (Exception e) {
            log.warn("[调度] 任务 {} 注册失败（Cron={}）：{}", job.getJobKey(), job.getCron(), e.getMessage());
        }
    }

    private void cancelFuture(String jobKey) {
        ScheduledFuture<?> old = futures.remove(jobKey);
        if (old != null) {
            old.cancel(false);
        }
    }

    // ==================== 管理端操作 ====================

    /** 任务列表：附带按当前 Cron 计算的下次执行时间 */
    public List<ScheduledJob> listJobs() {
        List<ScheduledJob> jobs = jobMapper.selectList(Wrappers.<ScheduledJob>lambdaQuery().orderByAsc(ScheduledJob::getId));
        for (ScheduledJob job : jobs) {
            job.setNextRunTime(calcNextRunTime(job));
        }
        return jobs;
    }

    /** 修改 Cron：校验表达式 → 落库 → 立即重新注册 */
    public ScheduledJob updateCron(Long id, JobCronReq req) {
        ScheduledJob job = requireJob(id);
        String cron = normalizeCron(req.getCron());
        try {
            CronExpression.parse(cron);
        } catch (Exception e) {
            throw new BizException("Cron 表达式不合法，请使用 6 位格式（秒 分 时 日 月 周），例如 0 0 8 * * ?（5 位写法会自动补齐秒位）");
        }
        job.setCron(cron);
        job.setUpdateTime(LocalDateTime.now());
        jobMapper.updateById(job);
        if (Boolean.TRUE.equals(job.getEnabled())) {
            schedule(job);
        }
        job.setNextRunTime(calcNextRunTime(job));
        log.info("[调度] 任务 {} 的 Cron 已修改为 {}", job.getJobKey(), cron);
        return job;
    }

    /** 启用 / 停用任务 */
    public ScheduledJob toggle(Long id, JobToggleReq req) {
        ScheduledJob job = requireJob(id);
        boolean enable = Boolean.TRUE.equals(req.getEnabled());
        job.setEnabled(enable);
        job.setUpdateTime(LocalDateTime.now());
        jobMapper.updateById(job);
        if (enable) {
            schedule(job);
        } else {
            cancelFuture(job.getJobKey());
        }
        job.setNextRunTime(calcNextRunTime(job));
        log.info("[调度] 任务 {} 已{}", job.getJobKey(), enable ? "启用" : "停用");
        return job;
    }

    /** 手动立即执行（同步返回执行结果） */
    public Map<String, Object> runNow(Long id) {
        requireJob(id);
        return executeJob(id, "MANUAL");
    }

    /** 某任务的执行记录（最近 50 条） */
    public List<ScheduledJobLog> logs(Long id) {
        requireJob(id);
        return logMapper.selectList(Wrappers.<ScheduledJobLog>lambdaQuery()
                .eq(ScheduledJobLog::getJobId, id)
                .orderByDesc(ScheduledJobLog::getId)
                .last("LIMIT 50"));
    }

    private ScheduledJob requireJob(Long id) {
        ScheduledJob job = jobMapper.selectById(id);
        if (job == null) {
            throw new BizException("定时任务不存在");
        }
        return job;
    }

    // ==================== 执行核心 ====================

    /** 执行任务：加锁 → 分发执行 → 回写结果 → 记录执行日志 */
    public Map<String, Object> executeJob(Long jobId, String triggerType) {
        ScheduledJob job = jobMapper.selectById(jobId);
        if (job == null) {
            throw new BizException("定时任务不存在");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("jobId", job.getId());
        result.put("jobKey", job.getJobKey());
        result.put("jobName", job.getJobName());
        result.put("triggerType", triggerType);

        String lockKey = LOCK_PREFIX + job.getJobKey();
        boolean locked = false;
        try {
            Boolean ok = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, "1", Duration.ofMinutes(10));
            if (!Boolean.TRUE.equals(ok)) {
                result.put("status", "SKIP");
                result.put("message", "任务正在执行中，本次触发已跳过");
                result.put("durationMs", 0);
                return result;
            }
            locked = true;
        } catch (Exception e) {
            log.warn("[调度] Redis 锁不可用，直接执行任务 {}：{}", job.getJobKey(), e.getMessage());
        }

        LocalDateTime start = LocalDateTime.now();
        long t0 = System.currentTimeMillis();
        String status;
        String message;
        try {
            message = dispatch(job.getJobKey());
            status = "SUCCESS";
        } catch (Exception e) {
            log.error("[调度] 任务执行失败：{}（{}）", job.getJobName(), job.getJobKey(), e);
            status = "FAIL";
            String em = e.getMessage();
            message = "执行失败：" + (em != null && !em.isEmpty() ? em : e.getClass().getSimpleName());
        }
        long duration = System.currentTimeMillis() - t0;
        message = truncate(message, 480);
        LocalDateTime now = LocalDateTime.now();

        try {
            job.setLastRunTime(start);
            job.setLastStatus(status);
            job.setLastMessage(message);
            job.setLastDurationMs(duration);
            job.setRunCount((job.getRunCount() == null ? 0 : job.getRunCount()) + 1);
            job.setUpdateTime(now);
            jobMapper.updateById(job);
        } catch (Exception e) {
            log.warn("[调度] 回写任务状态失败：{}", e.getMessage());
        }

        try {
            ScheduledJobLog l = new ScheduledJobLog();
            l.setJobId(job.getId());
            l.setJobKey(job.getJobKey());
            l.setJobName(job.getJobName());
            l.setTriggerType(triggerType);
            l.setStatus(status);
            l.setMessage(message);
            l.setStartTime(start);
            l.setDurationMs(duration);
            l.setCreateTime(now);
            logMapper.insert(l);
            trimLogs(job.getId());
        } catch (Exception e) {
            log.warn("[调度] 写入执行记录失败：{}", e.getMessage());
        }

        if (locked) {
            try {
                stringRedisTemplate.delete(lockKey);
            } catch (Exception ignore) {
                // 删除失败则等待锁过期，不影响本次结果
            }
        }

        result.put("status", status);
        result.put("message", message);
        result.put("durationMs", duration);
        result.put("runTime", start.format(FMT));
        return result;
    }

    private void trimLogs(Long jobId) {
        Integer count = logMapper.selectCount(Wrappers.<ScheduledJobLog>lambdaQuery().eq(ScheduledJobLog::getJobId, jobId));
        if (count == null || count <= MAX_LOGS_PER_JOB) {
            return;
        }
        long excess = count - MAX_LOGS_PER_JOB;
        List<ScheduledJobLog> old = logMapper.selectList(Wrappers.<ScheduledJobLog>lambdaQuery()
                .eq(ScheduledJobLog::getJobId, jobId)
                .orderByAsc(ScheduledJobLog::getId)
                .last("LIMIT " + excess));
        for (ScheduledJobLog x : old) {
            logMapper.deleteById(x.getId());
        }
    }

    /** 按任务标识分发到具体业务逻辑 */
    private String dispatch(String jobKey) {
        switch (jobKey) {
            case JOB_TIMEOUT_CHECK:
                return runTimeoutCheck();
            case JOB_MAINTENANCE_REMIND:
                return runMaintenanceRemind();
            case JOB_DAILY_REPORT:
                return runDailyReport();
            case JOB_WEEKLY_REPORT:
                return runWeeklyReport();
            default:
                throw new BizException("未注册的任务类型：" + jobKey);
        }
    }

    // ==================== 具体任务实现 ====================

    /** 工单超时扫描：标记超时 + 超时自动提醒负责人 */
    private String runTimeoutCheck() {
        int marked = timeoutChecker.check();
        return "巡检完成，新标记超时工单 " + marked + " 张，已对仍超时未办结工单自动提醒负责人";
    }

    /** 设备保养到期提醒：对逾期 / 7 天内到期的设备推送管理员通知 */
    private String runMaintenanceRemind() {
        Map<String, Object> sum = enhanceService.maintenanceSummary();
        long overdue = ((Number) sum.get("overdue")).longValue();
        long dueSoon = ((Number) sum.get("dueSoon")).longValue();
        long total = ((Number) sum.get("total")).longValue();
        if (overdue == 0 && dueSoon == 0) {
            return "共检查 " + total + " 台纳保设备，维保状态均正常，无需提醒";
        }
        List<Map<String, Object>> due = new ArrayList<>();
        for (Map<String, Object> m : enhanceService.maintenanceDue()) {
            if (!"NORMAL".equals(m.get("level"))) {
                due.add(m);
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("设备保养提醒：共 ").append(total).append(" 台纳保设备，已逾期 ").append(overdue)
                .append(" 台、7 天内到期 ").append(dueSoon).append(" 台。");
        sb.append("重点设备：");
        int limit = Math.min(5, due.size());
        for (int i = 0; i < limit; i++) {
            Map<String, Object> m = due.get(i);
            long days = ((Number) m.get("daysRemaining")).longValue();
            if (i > 0) {
                sb.append("、");
            }
            sb.append(m.get("deviceCode")).append(" ").append(m.get("deviceName"))
                    .append("（").append(days < 0 ? "已逾期 " + (-days) + " 天" : "还有 " + days + " 天到期").append("）");
        }
        if (due.size() > limit) {
            sb.append(" 等 ").append(due.size()).append(" 台");
        }
        sb.append("，请及时安排维保并登记。");
        String content = truncate(sb.toString(), 480);
        List<Long> admins = notifyService.adminIds();
        if (!admins.isEmpty()) {
            notifyService.publish("maintenance.remind", null, null, "设备保养到期提醒", content, admins);
            return "已检查 " + total + " 台设备：逾期 " + overdue + " 台、7 天内到期 " + dueSoon + " 台，已推送保养提醒给 "
                    + admins.size() + " 位管理员";
        }
        return "已检查 " + total + " 台设备：逾期 " + overdue + " 台、7 天内到期 " + dueSoon + " 台（未找到管理员账号，未推送通知）";
    }

    /** 每日工单简报：汇总当前工单数据推送管理员 */
    private String runDailyReport() {
        Map<String, Object> s = statsService.summary();
        String content = "截至 " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
                + "，系统累计工单 " + s.get("total") + " 单：今日新增 " + s.get("todayNew")
                + " 单，待分派 " + s.get("pending") + " 单，已接单 " + s.get("claimed")
                + " 单，待验收 " + s.get("waiting") + " 单，已完成 " + s.get("completed")
                + " 单，超时 " + s.get("overdue") + " 单；平均完成时长 " + s.get("avgCompleteHours")
                + " 小时，验收通过率 " + s.get("acceptPassRate") + "%，平均服务评分 " + s.get("avgRating")
                + " 分（共 " + s.get("ratedCount") + " 条评价）。";
        String title = "每日工单简报（" + LocalDate.now() + "）";
        List<Long> admins = notifyService.adminIds();
        if (admins.isEmpty()) {
            return "已生成每日工单简报（未找到管理员账号，未推送通知）";
        }
        notifyService.publish("report.daily", null, null, title, truncate(content, 480), admins);
        return "已生成每日工单简报并推送给 " + admins.size() + " 位管理员";
    }

    /** 每周工单周报：近 7 日趋势 + 当前未办结概况 */
    private String runWeeklyReport() {
        List<Map<String, Object>> trend = statsService.trend();
        long total7 = 0;
        String peakDate = "-";
        long peakCount = -1;
        for (Map<String, Object> m : trend) {
            long c = ((Number) m.get("count")).longValue();
            total7 += c;
            if (c > peakCount) {
                peakCount = c;
                peakDate = String.valueOf(m.get("date"));
            }
        }
        Map<String, Object> s = statsService.summary();
        long open = ((Number) s.get("pending")).longValue()
                + ((Number) s.get("claimed")).longValue()
                + ((Number) s.get("waiting")).longValue();
        double avgPerDay = Math.round(total7 / 7.0 * 10) / 10.0;
        String content = "近 7 日新增工单 " + total7 + " 单，日均 " + avgPerDay + " 单，峰值 " + peakDate
                + "（" + peakCount + " 单）。当前累计工单 " + s.get("total") + " 单，未办结 " + open
                + " 单（待分派 " + s.get("pending") + "、已接单 " + s.get("claimed") + "、待验收 " + s.get("waiting")
                + "），超时 " + s.get("overdue") + " 单，已完成 " + s.get("completed") + " 单，平均服务评分 "
                + s.get("avgRating") + " 分，验收通过率 " + s.get("acceptPassRate") + "%。";
        String title = "每周工单周报（近 7 日）";
        List<Long> admins = notifyService.adminIds();
        if (admins.isEmpty()) {
            return "已生成每周工单周报（未找到管理员账号，未推送通知）";
        }
        notifyService.publish("report.weekly", null, null, title, truncate(content, 480), admins);
        return "已生成每周工单周报并推送给 " + admins.size() + " 位管理员";
    }

    // ==================== 工具方法 ====================

    /** 支持 5 位（分 时 日 月 周）简写，自动补秒位为 0；统一存 6 位 */
    private String normalizeCron(String raw) {
        String cron = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        if (cron.isEmpty()) {
            throw new BizException("Cron 表达式不能为空");
        }
        String[] parts = cron.split(" ");
        if (parts.length == 5) {
            cron = "0 " + cron;
        } else if (parts.length != 6) {
            throw new BizException("Cron 表达式不合法，请使用 6 位格式（秒 分 时 日 月 周），例如 0 0 8 * * ?（5 位写法会自动补齐秒位）");
        }
        return cron;
    }

    private String calcNextRunTime(ScheduledJob job) {
        if (!schedulerEnabled) {
            return "调度未启用";
        }
        if (!Boolean.TRUE.equals(job.getEnabled())) {
            return "已停用";
        }
        try {
            LocalDateTime next = CronExpression.parse(job.getCron()).next(LocalDateTime.now());
            return next == null ? "-" : next.format(FMT);
        } catch (Exception e) {
            return "表达式不合法";
        }
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
