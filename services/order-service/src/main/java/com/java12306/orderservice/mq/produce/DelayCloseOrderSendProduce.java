/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.java12306.orderservice.mq.produce;

import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.common.message.MessageConst;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import com.java12306.orderservice.common.constant.OrderRocketMQConstant;
import com.java12306.orderservice.mq.domain.MessageWrapper;
import com.java12306.orderservice.mq.event.DelayCloseOrderEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 延迟关闭订单生产者
 * <p>
 * 业务背景：用户下单后有 10 分钟的支付窗口。如果 10 分钟内未支付，系统需要自动关闭订单并归还火车票。
 * <p>
 * 这里使用 RocketMQ 延时消息实现：下单时发送一条"delayLevel=14"的消息到订单服务自己的 Topic，
 * RocketMQ 内部会在延时时间到后才真正投递到消费者。消费者收到消息后执行关闭订单逻辑。
 * <p>
 * RocketMQ 延时级别对照（共 18 级）：
 * <pre>
 * level 1  → 1s     level 6  → 2m    level 11 → 6m    level 16 → 1h
 * level 2  → 5s     level 7  → 3m    level 12 → 7m    level 17 → 2h
 * level 3  → 10s    level 8  → 4m    level 13 → 8m    level 18 → 对应定时任务（不常用）
 * level 4  → 30s    level 9  → 5m    level 14 → 10m
 * level 5  → 1m     level 10 → 6m    level 15 → 20m
 * </pre>
 * 本项目取 level 14 = 10 分钟，作为未支付订单的自动关闭时间。
 * <p>
 * 特别说明：如果用户在 10 分钟内支付成功了，pay-service 的支付回调消息会先于延时消息到达，
 * 将订单状态从 PENDING_PAYMENT 改为 ALREADY_PAID。等延时消息到了，消费者发现订单已非待支付，
 * 就会直接跳过关闭逻辑（这就是为什么 RocketMQ 延时消息比定时任务更适合这种场景）。
 */
@Slf4j
@Component
public class DelayCloseOrderSendProduce extends AbstractCommonSendProduceTemplate<DelayCloseOrderEvent> {

    private final ConfigurableEnvironment environment;

    /**
     * 构造函数：手动注入 RocketMQTemplate，因为父类 AbstractCommonSendProduceTemplate 是 abstract 类
     * Spring 不会为 abstract 类自动注入依赖，需要子类显式传入
     */
    public DelayCloseOrderSendProduce(@Autowired RocketMQTemplate rocketMQTemplate, @Autowired ConfigurableEnvironment environment) {
        super(rocketMQTemplate);
        this.environment = environment;
    }

    /**
     * 步骤1：构建发送参数 —— 指定延时级别为 14（10 分钟）
     */
    @Override
    protected BaseSendExtendDTO buildBaseSendExtendParam(DelayCloseOrderEvent messageSendEvent) {
        return BaseSendExtendDTO.builder()
                .eventName("延迟关闭订单")
                .keys(messageSendEvent.getOrderSn())                     // Keys 用订单号，方便消费者定位
                // 通过 Spring Environment 解析 ${unique-name:} 占位符，支持多环境隔离
                .topic(environment.resolvePlaceholders(OrderRocketMQConstant.ORDER_DELAY_CLOSE_TOPIC_KEY))
                .tag(environment.resolvePlaceholders(OrderRocketMQConstant.ORDER_DELAY_CLOSE_TAG_KEY))
                .sentTimeout(2000L)
                // RocketMQ 延时消息级别 1s 5s 10s 30s 1m 2m 3m 4m 5m 6m 7m 8m 9m 10m 20m 30m 1h 2h
                .delayLevel(14)                                           // 14 → 10 分钟
                .build();
    }

    /**
     * 步骤2：构建消息体 —— 用 MessageWrapper 包装（带事件 Keys）
     */
    @Override
    protected Message<?> buildMessage(DelayCloseOrderEvent messageSendEvent, BaseSendExtendDTO requestParam) {
        String keys = StrUtil.isEmpty(requestParam.getKeys()) ? UUID.randomUUID().toString() : requestParam.getKeys();
        return MessageBuilder
                .withPayload(new MessageWrapper(requestParam.getKeys(), messageSendEvent))
                .setHeader(MessageConst.PROPERTY_KEYS, keys)  // 设置 MQ Keys，便于控制台按订单号查消息
                .setHeader(MessageConst.PROPERTY_TAGS, requestParam.getTag())
                .build();
    }
}