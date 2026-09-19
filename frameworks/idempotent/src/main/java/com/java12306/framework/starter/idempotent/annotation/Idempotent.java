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

package com.java12306.framework.starter.idempotent.annotation;

import com.java12306.framework.starter.idempotent.enums.IdempotentSceneEnum;
import com.java12306.framework.starter.idempotent.enums.IdempotentTypeEnum;

import java.lang.annotation.*;

/**
 * 幂等注解 —— 防止同一业务被重复执行
 * <p>
 * 使用方式：在 Controller 方法或 MQ 消费者方法上标注此注解，AOP 拦截器会自动在执行前做幂等校验。
 * <p>
 * 三个核心维度决定了具体用哪种幂等方案：
 * <pre>
 *   scene（场景） × type（实现方式）
 *
 *   scene = RESTAPI（HTTP 请求）
 *     → type = TOKEN    ：前端先调接口拿 token，请求时带上，后端校验 token 是否被消费过
 *     → type = PARAM    ：直接用请求参数做哈希当幂等 Key（简单粗暴）
 *     → type = SPEL     ：用 SpEL 表达式从入参中灵活抽取 Key
 *
 *   scene = MQ（消息队列消费）
 *     → 只支持 type = SPEL：用 SpEL 从 MQ 消息体中抽取唯一标识（如 message.getKeys()）
 * </pre>
 * <p>
 * order-service 里两个 MQ Consumer 都是 scene=MQ + type=SPEL：
 * key 表达式 "#message.getKeys()+'_'+#message.hashCode()" 拼出消息唯一标识作为 Redis Key
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Idempotent {

    /**
     * 幂等 Key，只有在 {@link Idempotent#type()} 为 {@link IdempotentTypeEnum#SPEL} 时生效
     * <p>
     * 支持 SpEL 表达式，例如：
     * <pre>
     *   "#message.getKeys()+'_'+#message.hashCode()"   // MQ 场景：用消息 Keys 做唯一标识
     *   "#request.param['orderSn']"                     // REST API 场景：用订单号
     * </pre>
     */
    String key() default "";

    /**
     * 触发幂等失败逻辑时，返回的错误提示信息
     */
    String message() default "您操作太快，请稍后再试";

    /**
     * 验证幂等类型（实现方式）
     * <pre>
     *   PARAM  → 直接用方法参数做哈希（最简单，适合 RESTAPI）
     *   TOKEN  → 基于 Token 令牌机制（适合前端有多次交互的场景）
     *   SPEL   → 用 SpEL 表达式抽取 Key（最灵活，MQ 场景必选）
     * </pre>
     */
    IdempotentTypeEnum type() default IdempotentTypeEnum.PARAM;

    /**
     * 验证幂等场景
     * <pre>
     *   RESTAPI → HTTP 请求场景（默认）
     *   MQ      → RocketMQ 消费场景（需要异常处理逻辑配合 RocketMQ 重试）
     * </pre>
     */
    IdempotentSceneEnum scene() default IdempotentSceneEnum.RESTAPI;

    /**
     * Redis Key 前缀，用于和其他业务的 Key 隔离
     * <p>
     * 例如："java12306-order:pay_result_callback:" + messageKey
     * 最终在 Redis 中的完整 Key = uniqueKeyPrefix + SpEL 解析后的 key 值
     */
    String uniqueKeyPrefix() default "";

    /**
     * Redis Key 过期时间（单位：秒），默认 3600 = 1 小时
     * <p>
     * MQ 场景必须设置得足够长（order-service 设了 7200 = 2 小时），
     * 因为 RocketMQ 的重试队列可能在较长时间后重新投递消息
     */
    long keyTimeout() default 3600L;
}