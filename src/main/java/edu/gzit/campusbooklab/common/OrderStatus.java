package edu.gzit.campusbooklab.common;

import java.util.Arrays;
import java.util.List;

/** 工单状态与验收状态常量（存库为字符串，便于查看） */
public final class OrderStatus {

    private OrderStatus() {}

    /** 待分派（待接单） */
    public static final String PENDING_DISPATCH = "PENDING_DISPATCH";
    /** 已接单（含二次维修回流） */
    public static final String CLAIMED = "CLAIMED";
    /** 待报修人验收 */
    public static final String WAITING_ACCEPT = "WAITING_ACCEPT";
    /** 已驳回（退回报修人，等待补充信息重新提交） */
    public static final String REJECTED = "REJECTED";
    /** 已完成（验收通过，自动归档） */
    public static final String COMPLETED = "COMPLETED";
    /** 已取消 */
    public static final String CANCELLED = "CANCELLED";

    /** 验收状态：未验收 / 通过 / 不通过 */
    public static final String ACCEPT_NONE = "NONE";
    public static final String ACCEPT_PASSED = "PASSED";
    public static final String ACCEPT_FAILED = "FAILED";

    /** 未办结状态集合（用于重复报修拦截） */
    public static final List<String> ACTIVE_STATUSES = Arrays.asList(
            PENDING_DISPATCH, CLAIMED, WAITING_ACCEPT, REJECTED);
}
