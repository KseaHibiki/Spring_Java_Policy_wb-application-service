package com.gov.application.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 生产端配置：声明交换机 gov.topic，并使用 JSON 消息转换器。
 * 配置 publisher-confirm + returns 保证消息投递可靠性。
 */
@Configuration
public class RabbitMqConfig {

    public static final String EXCHANGE = "gov.topic";
    public static final String ROUTING_KEY_APPLICATION_SUBMITTED = "application.submitted";
    public static final String ROUTING_KEY_ITEM_CHANGE = "item.change";

    @Bean
    public TopicExchange govTopicExchange() {
        return new TopicExchange(EXCHANGE, true, false);
    }

    /**
     * item.change 消费队列：绑定到 gov.topic 交换机，routing-key = item.change。
     * 配置死信交换机，消费失败重试耗尽后转入 DLQ。
     */
    @Bean
    public Queue itemChangeQueue() {
        return QueueBuilder.durable("gov.item.change.queue")
                .withArgument("x-dead-letter-exchange", "gov.dlx")
                .withArgument("x-dead-letter-routing-key", "item.change.dead")
                .build();
    }

    @Bean
    public Binding itemChangeBinding() {
        return BindingBuilder.bind(itemChangeQueue())
                .to(govTopicExchange())
                .with(ROUTING_KEY_ITEM_CHANGE);
    }

    @Bean
    public Jackson2JsonMessageConverter messageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory,
                                         Jackson2JsonMessageConverter messageConverter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(messageConverter);
        // 生产者 confirm 回调
        template.setConfirmCallback((correlationData, ack, cause) -> {
            if (!ack) {
                org.slf4j.LoggerFactory.getLogger(RabbitMqConfig.class)
                        .error("MQ消息投递失败(ConfirmCallback): cause={}", cause);
            }
        });
        // 消息路由失败回调
        template.setReturnsCallback(returned -> {
            org.slf4j.LoggerFactory.getLogger(RabbitMqConfig.class)
                    .error("MQ消息路由失败(ReturnsCallback): exchange={}, routingKey={}, replyCode={}, replyText={}",
                            returned.getExchange(), returned.getRoutingKey(),
                            returned.getReplyCode(), returned.getReplyText());
        });
        return template;
    }
}
