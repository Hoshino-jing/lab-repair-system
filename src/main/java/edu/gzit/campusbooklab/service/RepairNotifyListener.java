package edu.gzit.campusbooklab.service;

import edu.gzit.campusbooklab.config.RabbitConfig;
import edu.gzit.campusbooklab.dto.NotifyMessage;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** RabbitMQ 消费者：新工单提醒 / 维修完成待验收 / 驳回、取消、超时等事件通知 */
@Component
@ConditionalOnProperty(name = "repair.mq-enabled", havingValue = "true", matchIfMissing = true)
public class RepairNotifyListener {

    private final NotifyService notifyService;

    public RepairNotifyListener(NotifyService notifyService) {
        this.notifyService = notifyService;
    }

    @RabbitListener(queues = RabbitConfig.QUEUE)
    public void onMessage(NotifyMessage msg) {
        notifyService.handleLocal(msg);
    }
}
