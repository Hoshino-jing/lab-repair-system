package edu.gzit.campusbooklab.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.gzit.campusbooklab.config.RabbitConfig;
import edu.gzit.campusbooklab.dto.NotifyMessage;
import edu.gzit.campusbooklab.entity.Notification;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.NotificationMapper;
import edu.gzit.campusbooklab.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 通知服务：
 * 1. 事件优先发送到 RabbitMQ（异步、削峰、解耦）；
 * 2. RabbitMQ 不可用时自动降级为本地直接落库，保证演示可用；
 * 3. 消费端（本服务或 MQ 监听器）把消息写入通知记录表，前端轮询展示。
 */
@Slf4j
@Service
public class NotifyService {

    @Autowired
    private NotificationMapper notificationMapper;

    @Autowired
    private UserMapper userMapper;

    @Autowired(required = false)
    private org.springframework.amqp.core.AmqpTemplate amqpTemplate;

    @Value("${repair.mq-enabled:true}")
    private boolean mqEnabled;

    /** 发布通知事件（业务层统一入口） */
    public void publish(String event, Long orderId, String orderNo, String title, String content, List<Long> targetIds) {
        NotifyMessage msg = new NotifyMessage();
        msg.setEvent(event);
        msg.setOrderId(orderId);
        msg.setOrderNo(orderNo);
        msg.setTitle(title);
        msg.setContent(content);
        msg.setTargetIds(targetIds);

        if (mqEnabled && amqpTemplate != null) {
            try {
                amqpTemplate.convertAndSend(RabbitConfig.EXCHANGE, "order." + event, msg);
                log.info("[MQ] 事件已发送：{}，工单 {}", event, orderNo);
                return;
            } catch (AmqpException e) {
                log.warn("[MQ] RabbitMQ 不可用，降级为本地落库：{}", e.getMessage());
            }
        }
        handleLocal(msg);
    }

    /** 消息落库（MQ 消费端与本地降级共用） */
    public void handleLocal(NotifyMessage msg) {
        if (msg == null || msg.getTargetIds() == null) {
            return;
        }
        int count = 0;
        for (Long uid : new HashSet<>(msg.getTargetIds())) {
            if (uid == null) {
                continue;
            }
            Notification n = new Notification();
            n.setTargetUserId(uid);
            n.setTitle(msg.getTitle());
            n.setContent(msg.getContent());
            n.setType(msg.getEvent());
            n.setOrderId(msg.getOrderId());
            n.setOrderNo(msg.getOrderNo());
            n.setReadFlag(false);
            notificationMapper.insert(n);
            count++;
        }
        log.info("[通知] {} → {} 人落库，工单 {}", msg.getEvent(), count, msg.getOrderNo());
    }

    /** 全部启用工程师 + 管理员（新工单提醒/超时提醒等） */
    public List<Long> engineerAndAdminIds() {
        List<Long> eng = userMapper.selectList(Wrappers.<User>lambdaQuery()
                        .eq(User::getRole, "ENGINEER").eq(User::getEnabled, true))
                .stream().map(User::getId).collect(Collectors.toList());
        List<Long> adm = userMapper.selectList(Wrappers.<User>lambdaQuery()
                        .eq(User::getRole, "ADMIN"))
                .stream().map(User::getId).collect(Collectors.toList());
        eng.addAll(adm);
        return eng;
    }

    /** 全部管理员 ID */
    public List<Long> adminIds() {
        return userMapper.selectList(Wrappers.<User>lambdaQuery()
                        .eq(User::getRole, "ADMIN"))
                .stream().map(User::getId).collect(Collectors.toList());
    }
}
