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

package com.java12306.orderservice.mq.consumer;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import com.java12306.orderservice.common.constant.OrderRocketMQConstant;
import com.java12306.orderservice.common.enums.OrderItemStatusEnum;
import com.java12306.orderservice.common.enums.OrderStatusEnum;
import com.java12306.orderservice.dto.domain.OrderStatusReversalDTO;
import com.java12306.orderservice.mq.domain.MessageWrapper;
import com.java12306.orderservice.mq.event.PayResultCallbackOrderEvent;
import com.java12306.orderservice.service.OrderService;
import com.java12306.framework.starter.idempotent.annotation.Idempotent;
import com.java12306.framework.starter.idempotent.enums.IdempotentSceneEnum;
import com.java12306.framework.starter.idempotent.enums.IdempotentTypeEnum;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 支付结果回调订单消费者
 * <p>
 * 消息链路：pay-service 支付成功 → 发消息到 PAY_GLOBAL_TOPIC（Tag=PAY_RESULT_CALLBACK_TAG）
 *          → 本服务监听并消费 → 更新订单状态
 * <p>
 * 消费流程：
 * <pre>
 *  1. 解析 PayResultCallbackOrderEvent（含 orderSn、支付成功状态等）
 *  2. 构建 OrderStatusReversalDTO（主订单 → ALREADY_PAID，子订单 → ALREADY_PAID）
 *  3. 调用 orderService.statusReversal() 做状态反转 + 归还车票库存
 *  4. 调用 orderService.payCallbackOrder() 做支付回调的收尾逻辑
 * </pre>
 * <p>
 * 幂等保障：
 *  使用 @Idempotent 注解 + SpEL 表达式生成唯一幂等 Key（Keys + hashCode），
 *  Redis TTL 7200秒（2小时），确保同一条 MQ 消息不会被重复消费。
 *  注意：此处幂等类型是 MQ 场景，通过 Redis SETNX 判断消息是否已处理过。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(
        topic = OrderRocketMQConstant.PAY_GLOBAL_TOPIC_KEY,                                 // 监听支付服务的全局 Topic
        selectorExpression = OrderRocketMQConstant.PAY_RESULT_CALLBACK_TAG_KEY,             // 只消费"支付结果回调"这个 Tag 的消息
        consumerGroup = OrderRocketMQConstant.PAY_RESULT_CALLBACK_ORDER_CG_KEY               // 消费组名称
)
public class PayResultCallbackOrderConsumer implements RocketMQListener<MessageWrapper<PayResultCallbackOrderEvent>> {

    private final OrderService orderService;

    /**
     * MQ 消息回调方法
     * <p>
     * 使用 @Transactional 保证订单状态反转是事务性的（statusReversal + payCallbackOrder 要么一起成功要么回滚）
     */
    @Idempotent(
            uniqueKeyPrefix = "java12306-order:pay_result_callback:",               // 幂等 Key 前缀
            key = "#message.getKeys()+'_'+#message.hashCode()",                     // SpEL: Keys + hashCode 拼出唯一 Key
            type = IdempotentTypeEnum.SPEL,                                          // 用 SpEL 表达式解析 key
            scene = IdempotentSceneEnum.MQ,                                          // MQ 消费场景（Redis SETNX 实现）
            keyTimeout = 7200L                                                       // Redis 缓存 TTL：7200 秒 = 2 小时
    )
    @Transactional(rollbackFor = Exception.class)
    @Override
    public void onMessage(MessageWrapper<PayResultCallbackOrderEvent> message) {
        PayResultCallbackOrderEvent payResultCallbackOrderEvent = message.getMessage();
        // 构建状态反转 DTO：主订单状态 0→10（已支付），子订单状态 0→10
        OrderStatusReversalDTO orderStatusReversalDTO = OrderStatusReversalDTO.builder()
                .orderSn(payResultCallbackOrderEvent.getOrderSn())
                .orderStatus(OrderStatusEnum.ALREADY_PAID.getStatus())
                .orderItemStatus(OrderItemStatusEnum.ALREADY_PAID.getStatus())
                .build();
        // 执行订单状态反转（同时归还延迟关闭消息预留的库存）
        orderService.statusReversal(orderStatusReversalDTO);
        // 执行支付回调收尾逻辑
        orderService.payCallbackOrder(payResultCallbackOrderEvent);
    }
}