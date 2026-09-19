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

package com.java12306.orderservice.common.constant;

/**
 * RocketMQ 订单服务常量类
 * <p>
 * Topic/Tag 命名规范：统一前缀 java12306_ + 发起方服务名 + 业务含义 + 后缀变量 ${unique-name:}
 * 这样同一代码支持多环境/多实例隔离（dev/test/prod 可配不同 unique-name）。
 * <p>
 * 当前订单服务涉及 3 条消息链路：
 * <pre>
 * 链路1: 下单 → 延时消息 → 10分钟后自动关闭未支付订单（ORDER_DELAY_CLOSE_TOPIC）
 * 链路2: pay-service → 支付成功回调 → 更新订单状态（PAY_GLOBAL_TOPIC + PAY_RESULT_CALLBACK_TAG）
 * 链路3: pay-service → 退款成功回调 → 更新订单状态（PAY_GLOBAL_TOPIC + REFUND_RESULT_CALLBACK_TAG）
 * </pre>
 */
public final class OrderRocketMQConstant {

    // ===== 链路1: 订单自发送自消费（关闭未支付订单）=====

    /**
     * 订单服务相关业务 Topic Key
     * <p>路由到订单服务内部使用的延时关闭订单 Topic
     */
    public static final String ORDER_DELAY_CLOSE_TOPIC_KEY = "java12306_order-service_delay-close-order_topic${unique-name:}";

    /**
     * 购票服务创建订单后延时关闭业务 Tag Key
     */
    public static final String ORDER_DELAY_CLOSE_TAG_KEY = "java12306_order-service_delay-close-order_tag${unique-name:}";

    // ===== 链路2&3: pay-service 回调 order-service（跨服务）=====
    // 注意：支付和退款回调共用同一个 Topic，通过 Tag 区分业务

    /**
     * 支付服务相关业务 Topic Key
     * <p>所有和支付结果相关的回调消息都发到这个 Topic
     */
    public static final String PAY_GLOBAL_TOPIC_KEY = "java12306_pay-service_topic${unique-name:}";

    /**
     * 支付结果回调状态 Tag Key（Topic: PAY_GLOBAL_TOPIC）
     */
    public static final String PAY_RESULT_CALLBACK_TAG_KEY = "java12306_pay-service_pay-result-callback_tag${unique-name:}";

    /**
     * 支付结果回调订单消费者组 Key
     */
    public static final String PAY_RESULT_CALLBACK_ORDER_CG_KEY = "java12306_pay-service_pay-result-callback-order_cg${unique-name:}";

    /**
     * 退款结果回调订单 Tag Key（Topic: PAY_GLOBAL_TOPIC）
     */
    public static final String REFUND_RESULT_CALLBACK_TAG_KEY = "java12306_pay-service_refund-result-callback_tag${unique-name:}";

    /**
     * 退款结果回调订单消费者组 Key
     */
    public static final String REFUND_RESULT_CALLBACK_ORDER_CG_KEY = "java12306_pay-service_refund-result-callback-order_cg${unique-name:}";
}