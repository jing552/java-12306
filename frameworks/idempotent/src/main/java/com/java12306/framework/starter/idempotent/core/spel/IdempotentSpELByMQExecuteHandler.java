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

package com.java12306.framework.starter.idempotent.core.spel;

import com.java12306.framework.starter.idempotent.core.*;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import com.java12306.framework.starter.cache.DistributedCache;
import com.java12306.framework.starter.idempotent.annotation.Idempotent;
import com.java12306.framework.starter.idempotent.enums.IdempotentMQConsumeStatusEnum;
import com.java12306.framework.starter.idempotent.toolkit.LogUtil;
import com.java12306.framework.starter.idempotent.toolkit.SpELUtil;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * 基于 SpEL + Redis 的 MQ 幂等校验实现
 * <p>
 * 这是 order-service 两个 MQ Consumer（PayResultCallback、RefundResultCallback）实际使用的幂等方案。
 * <p>
 * 核心设计：用 Redis 记录每个消息的消费状态，状态流转如下：
 * <pre>
 *   消费者收到消息 ──→ Lua 脚本 SETNX 写入 Redis（不存在才写入）
 *                        │
 *            Key 不存在 ─┴── Key 已存在
 *                        │           │
 *                        ▼           ▼
 *                  写入 CONSUMING   取出旧值
 *                  状态（600s）      │
 *                        │          ├── 旧值=CONSUMED → error=false → 直接返回，不重试
 *                        │          └── 旧值=CONSUMING → error=true  → 抛异常，让 RocketMQ 重试
 *                        ▼
 *                  执行业务方法
 *                        │
 *               ┌────────┴────────┐
 *               ▼                 ▼
 *           执行成功            执行异常
 *               │                 │
 *               ▼                 ▼
 *     postProcessing()      exceptionProcessing()
 *     Key 状态改为           删掉 Key（让下次重试能通过校验）
 *     CONSUMED（TTL）
 * </pre>
 * <p>
 * 为什么要用 Lua 脚本？因为 setIfAbsentAndGet 需要【原子地判断不存在才写入】，
 * 防止并发消费者同时读到 Key 不存在，然后都写入（竞态条件）。
 * <p>
 * 涉及的 Redis Key 状态值：
 * <pre>
 *   CONSUMING（PROCESSING）= "PROCESSING"   —— 正在消费（临时占位，600s 超时）
 *   CONSUMED（CONSUMED）  = "CONSUMED"     —— 消费完毕（最终状态，TTL 由 keyTimeout 控制）
 * </pre>
 */
@RequiredArgsConstructor
public final class IdempotentSpELByMQExecuteHandler extends AbstractIdempotentExecuteHandler implements IdempotentSpELService {

    /** CONSUMING 状态的 Redis Key 过期时间：600 秒（10分钟），防止消费者挂了 Key 永久残留 */
    private final static int TIMEOUT = 600;

    /** 存到 IdempotentContext（ThreadLocal）中的 key，用来在 postProcessing/exceptionProcessing 时取回 wrapper */
    private final static String WRAPPER = "wrapper:spEL:MQ";

    /** Lua 脚本路径：实现 SETNX + GET 的原子复合操作（先尝试写入，再返回旧值） */
    private final static String LUA_SCRIPT_SET_IF_ABSENT_AND_GET_PATH = "lua/set_if_absent_and_get.lua";

    private final DistributedCache distributedCache;

    /**
     * 从 @Idempotent 注解的 SpEL 表达式里解析出真正的幂等 Key 值
     * 例如 SpEL "#message.getKeys()+'_'+#message.hashCode()" → 最终得到 "orderSn_123456789"
     */
    @SneakyThrows
    @Override
    protected IdempotentParamWrapper buildWrapper(ProceedingJoinPoint joinPoint) {
        Idempotent idempotent = IdempotentAspect.getIdempotent(joinPoint);
        String key = (String) SpELUtil.parseKey(idempotent.key(), ((MethodSignature) joinPoint.getSignature()).getMethod(), joinPoint.getArgs());
        return IdempotentParamWrapper.builder().lockKey(key).joinPoint(joinPoint).build();
    }

    /**
     * 幂等前置校验 —— 核心逻辑
     * <p>
     * 把 "uniqueKeyPrefix + SpEL解析值" 拼成最终 Redis Key，然后：
     *   用 Lua 脚本执行 SETNX：如果 Key 不存在，写入 CONSUMING 状态并返回 null；
     *                        如果 Key 已存在，返回旧值（CONSUMED 或 CONSUMING）
     */
    @Override
    public void handler(IdempotentParamWrapper wrapper) {
        String uniqueKey = wrapper.getIdempotent().uniqueKeyPrefix() + wrapper.getLockKey();
        // Lua 脚本：SETNX(uniqueKey, "PROCESSING", 600s)，返回旧值（null 表示 Key 之前不存在）
        String absentAndGet = this.setIfAbsentAndGet(uniqueKey, IdempotentMQConsumeStatusEnum.CONSUMING.getCode(), TIMEOUT, TimeUnit.SECONDS);

        if (Objects.nonNull(absentAndGet)) {
            // Key 已存在 → 说明是重复消息
            boolean error = IdempotentMQConsumeStatusEnum.isError(absentAndGet);
            LogUtil.getLog(wrapper.getJoinPoint()).warn("[{}] MQ repeated consumption, {}.", uniqueKey, error ? "Wait for the client to delay consumption" : "Status is completed");
            // 旧值是 CONSUMING → error=true（别人还在处理，抛异常让 RocketMQ 重试）
            // 旧值是 CONSUMED  → error=false（已成功处理，直接返回不重试）
            throw new RepeatConsumptionException(error);
        }
        // Key 不存在 → 首次消费，通过校验。把 wrapper 存到 ThreadLocal，供后置/异常处理使用
        IdempotentContext.put(WRAPPER, wrapper);
    }

    /**
     * 原子执行 SETNX + GET 的 Lua 脚本
     * <p>
     * 脚本逻辑（伪代码）：
     * <pre>
     *   if redis.call('SETNX', KEYS[1], ARGV[1], 'PX', ARGV[3]) == 1 then
     *       return nil          -- Key 之前不存在，写入成功，返回 nil
     *   else
     *       return redis.call('GET', KEYS[1])  -- Key 已存在，返回当前值（CONSUMED 或 CONSUMING）
     *   end
     * </pre>
     */
    public String setIfAbsentAndGet(String key, String value, long timeout, TimeUnit timeUnit) {
        DefaultRedisScript<String> redisScript = new DefaultRedisScript<>();
        ClassPathResource resource = new ClassPathResource(LUA_SCRIPT_SET_IF_ABSENT_AND_GET_PATH);
        redisScript.setScriptSource(new ResourceScriptSource(resource));
        redisScript.setResultType(String.class);

        long millis = timeUnit.toMillis(timeout);
        return ((StringRedisTemplate) distributedCache.getInstance()).execute(redisScript, List.of(key), value, String.valueOf(millis));
    }

    /**
     * 异常处理：业务方法抛异常时，删掉 Redis 中的幂等 Key
     * <p>
     * 为什么要删？因为 CONSUMING 状态有 600 秒 TTL，但 RocketMQ 可能几秒后就重试了。
     * 如果不删掉，重试时 Key 已存在，会被当成重复消费而跳过，导致消息永远消费不了。
     * 所以正确做法：业务异常 → 删 Key → RocketMQ 重试 → 能再次通过 SETNX 校验
     */
    @Override
    public void exceptionProcessing() {
        IdempotentParamWrapper wrapper = (IdempotentParamWrapper) IdempotentContext.getKey(WRAPPER);
        if (wrapper != null) {
            Idempotent idempotent = wrapper.getIdempotent();
            String uniqueKey = idempotent.uniqueKeyPrefix() + wrapper.getLockKey();
            try {
                distributedCache.delete(uniqueKey);
            } catch (Throwable ex) {
                LogUtil.getLog(wrapper.getJoinPoint()).error("[{}] Failed to del MQ anti-heavy token.", uniqueKey);
            }
        }
    }

    /**
     * 后置处理：业务方法成功执行后，把 Redis Key 的值从 CONSUMING 改为 CONSUMED
     * <p>
     * 同时刷新过期时间为注解指定的 keyTimeout（order-service 设了 7200 秒），
     * 保证在这个窗口内如果 RocketMQ 因某种原因再次投递同一条消息，会直接命中幂等返回 null。
     */
    @Override
    public void postProcessing() {
        IdempotentParamWrapper wrapper = (IdempotentParamWrapper) IdempotentContext.getKey(WRAPPER);
        if (wrapper != null) {
            Idempotent idempotent = wrapper.getIdempotent();
            String uniqueKey = idempotent.uniqueKeyPrefix() + wrapper.getLockKey();
            try {
                distributedCache.put(uniqueKey, IdempotentMQConsumeStatusEnum.CONSUMED.getCode(), idempotent.keyTimeout(), TimeUnit.SECONDS);
            } catch (Throwable ex) {
                LogUtil.getLog(wrapper.getJoinPoint()).error("[{}] Failed to set MQ anti-heavy token.", uniqueKey);
            }
        }
    }
}