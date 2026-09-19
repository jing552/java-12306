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
import com.java12306.orderservice.dao.entity.OrderItemDO;
import com.java12306.orderservice.dto.domain.OrderItemStatusReversalDTO;
import com.java12306.orderservice.dto.resp.TicketOrderPassengerDetailRespDTO;
import com.java12306.orderservice.mq.domain.MessageWrapper;
import com.java12306.orderservice.mq.event.RefundResultCallbackOrderEvent;
import com.java12306.orderservice.service.OrderItemService;
import com.java12306.framework.starter.common.toolkit.BeanUtil;
import com.java12306.framework.starter.idempotent.annotation.Idempotent;
import com.java12306.framework.starter.idempotent.enums.IdempotentSceneEnum;
import com.java12306.framework.starter.idempotent.enums.IdempotentTypeEnum;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 退款结果回调订单消费者
 * <p>
 * 消息链路：pay-service 退款成功 → 发消息到 PAY_GLOBAL_TOPIC（Tag=REFUND_RESULT_CALLBACK_TAG）
 *          → 本服务监听并消费 → 更新订单/子订单状态
 * <p>
 * 与支付回调的区别：支付回调是全量更新（整个订单所有子单状态从待支付→已支付），
 *                  退款回调是 **增量更新**，需要区分两种情况：
 * <pre>
 * ① 部分退款（PARTIAL_REFUND, status=11）
 *    → 只更新被退票的那些子订单，它们的状态从 ALREADY_PAID → REFUNDED
 *    → 主订单状态改为 PARTIAL_REFUND（部分退款）
 *
 * ② 全额退款（FULL_REFUND, status=12）
 *    → 所有子订单都从 ALREADY_PAID → REFUNDED
 *    → 主订单状态改为 FULL_REFUND（全部退款）
 * </pre>
 * <p>
 * 幂等保障同 PayResultCallbackOrderConsumer：@Idempotent + SpEL + Redis
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(
        topic = OrderRocketMQConstant.PAY_GLOBAL_TOPIC_KEY,                               // 和支付回调共用一个 Topic
        selectorExpression = OrderRocketMQConstant.REFUND_RESULT_CALLBACK_TAG_KEY,       // 通过 Tag 区分是退款回调
        consumerGroup = OrderRocketMQConstant.REFUND_RESULT_CALLBACK_ORDER_CG_KEY
)
public class RefundResultCallbackOrderConsumer implements RocketMQListener<MessageWrapper<RefundResultCallbackOrderEvent>> {

    private final OrderItemService orderItemService;

    /**
     * 退款消息回调 —— 核心逻辑是【部分/全额退款分支处理】
     */
    @Idempotent(
            uniqueKeyPrefix = "java12306-order:refund_result_callback:",
            key = "#message.getKeys()+'_'+#message.hashCode()",
            type = IdempotentTypeEnum.SPEL,
            scene = IdempotentSceneEnum.MQ,
            keyTimeout = 7200L
    )
    @Transactional(rollbackFor = Exception.class)
    @Override
    public void onMessage(MessageWrapper<RefundResultCallbackOrderEvent> message) {
        RefundResultCallbackOrderEvent refundResultCallbackOrderEvent = message.getMessage();
        // 从退款回调事件中拿到退款类型（部分还是全额）和订单号
        Integer status = refundResultCallbackOrderEvent.getRefundTypeEnum().getCode();
        String orderSn = refundResultCallbackOrderEvent.getOrderSn();

        // 把退款回调中携带的退票明细列表转换为 OrderItemDO 列表，后面按 realName 逐个更新
        List<OrderItemDO> orderItemDOList = new ArrayList<>();
        List<TicketOrderPassengerDetailRespDTO> partialRefundTicketDetailList = refundResultCallbackOrderEvent.getPartialRefundTicketDetailList();
        partialRefundTicketDetailList.forEach(partial -> {
            OrderItemDO orderItemDO = new OrderItemDO();
            BeanUtil.convert(partial, orderItemDO);
            orderItemDOList.add(orderItemDO);
        });

        if (status.equals(OrderStatusEnum.PARTIAL_REFUND.getStatus())) {
            // ===== 部分退款：只更新被退票的那些子订单 =====
            OrderItemStatusReversalDTO partialRefundOrderItemStatusReversalDTO = OrderItemStatusReversalDTO.builder()
                    .orderSn(orderSn)
                    .orderStatus(OrderStatusEnum.PARTIAL_REFUND.getStatus())               // 主订单状态→部分退款
                    .orderItemStatus(OrderItemStatusEnum.REFUNDED.getStatus())              // 被退票的子订单→已退票
                    .orderItemDOList(orderItemDOList)                                       // 指定哪些子订单要更新
                    .build();
            orderItemService.orderItemStatusReversal(partialRefundOrderItemStatusReversalDTO);
        } else if (status.equals(OrderStatusEnum.FULL_REFUND.getStatus())) {
            // ===== 全额退款：更新所有子订单 =====
            OrderItemStatusReversalDTO fullRefundOrderItemStatusReversalDTO = OrderItemStatusReversalDTO.builder()
                    .orderSn(orderSn)
                    .orderStatus(OrderStatusEnum.FULL_REFUND.getStatus())                   // 主订单状态→全部退款
                    .orderItemStatus(OrderItemStatusEnum.REFUNDED.getStatus())
                    .orderItemDOList(orderItemDOList)                                       // 全额退款时这里通常包含全部子单
                    .build();
            orderItemService.orderItemStatusReversal(fullRefundOrderItemStatusReversalDTO);
        }
        // 注意：部分退款不影响未退票的子订单状态，它们保持 ALREADY_PAID(10)
        //       orderItemStatusReversal 内部会按 orderSn + realName 精确更新，不会误改其他子单
    }
}