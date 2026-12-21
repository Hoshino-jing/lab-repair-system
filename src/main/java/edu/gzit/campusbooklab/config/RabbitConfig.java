package edu.gzit.campusbooklab.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 配置：Topic 交换机 + 通知队列
 * 事件路由键：order.created / order.claimed / order.repair.done / order.rejected /
 *            order.resubmitted / order.cancelled / order.accepted / order.acceptfail /
 *            order.dispatched / order.overdue
 */
@Configuration
@ConditionalOnProperty(name = "repair.mq-enabled", havingValue = "true", matchIfMissing = true)
public class RabbitConfig {

    public static final String EXCHANGE = "repair.event.topic";
    public static final String QUEUE = "repair.notify.queue";
    public static final String ROUTING_KEY = "order.#";

    @Bean
    public TopicExchange repairEventExchange() {
        return new TopicExchange(EXCHANGE, true, false);
    }

    @Bean
    public Queue repairNotifyQueue() {
        return QueueBuilder.durable(QUEUE).build();
    }

    @Bean
    public Binding repairNotifyBinding() {
        return BindingBuilder.bind(repairNotifyQueue()).to(repairEventExchange()).with(ROUTING_KEY);
    }

    /** JSON 消息转换器，队列消息可读性好 */
    @Bean
    public MessageConverter jacksonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
