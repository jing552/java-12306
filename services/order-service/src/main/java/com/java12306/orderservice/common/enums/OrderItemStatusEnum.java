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

package com.java12306.orderservice.common.enums;

import cn.crane4j.annotation.ContainerEnum;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 订单明细状态枚举
 * <p>
 * 核心注解 @ContainerEnum 来自 Crane4j 框架，作用是把这个枚举注册为 Crane4j 的【枚举容器】。
 * <p>
 * Crane4j 会把枚举的所有实例按 key-value 形式存起来：
 *   namespace = "OrderItemStatusEnum"  → 容器唯一标识
 *   key       = "status"                → 枚举的 key 字段（int 值：0, 10, 20, 30...）
 *   value     = "statusName"            → 枚举的 value 字段（中文名称：待支付、已支付...）
 * <p>
 * 这样当 RespDTO 上标注了 @AssembleEnum(type = OrderItemStatusEnum.class, ref = "statusName")，
 * Crane4j 就会自动根据 DTO 中的 status 值（比如 10），查到枚举实例，
 * 然后把 statusName 字段（"已支付"）自动填充到 ref 指定的字段上。
 * <p>
 * 效果：分页查询订单返回时，前端拿到的不再是 status=10 这种数字，
 *      而是自动带上了 statusName="已支付" 的中文描述，前端不需要自己维护枚举映射表。
 */
@ContainerEnum(namespace = "OrderItemStatusEnum", key = "status", value = "statusName")
@RequiredArgsConstructor
public enum OrderItemStatusEnum {

    /**
     * 待支付
     */
    PENDING_PAYMENT(0, "待支付"),

    /**
     * 已支付
     */
    ALREADY_PAID(10, "已支付"),

    /**
     * 已进站
     */
    ALREADY_PULL_IN(20, "已进站"),

    /**
     * 已取消
     */
    CLOSED(30, "已取消"),

    /**
     * 已退票
     */
    REFUNDED(40, "已退票"),

    /**
     * 已改签
     */
    RESCHEDULED(50, "已改签");

    @Getter
    private final Integer status;

    @Getter
    private final String statusName;
}