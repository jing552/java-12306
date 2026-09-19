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

package com.java12306.framework.starter.idempotent.core;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import com.java12306.framework.starter.idempotent.annotation.Idempotent;

import java.lang.reflect.Method;

/**
 * 幂等注解 AOP 拦截器
 * <p>
 * 这是整个幂等框架的【入口总调度】。所有被 @Idempotent 标注的方法都会被这个切面拦截，
 * 然后根据注解的 scene + type 参数，路由到具体的幂等执行处理器（IdempotentExecuteHandler）。
 * <p>
 * 执行生命周期（模板方法）：
 * <pre>
 *   1. execute()          —— 前置校验（检查 Redis 中是否已有该 Key）
 *      ├── Key 不存在 → 通过校验，执行原方法 proceed()
 *      └── Key 已存在 → 抛出 RepeatConsumptionException（重复消费异常）
 *   2. proceed()          —— 执行业务方法（开发者写的真正业务逻辑）
 *   3. postProcessing()   —— 后置处理（成功消费：把 Key 状态从 CONSUMING 改为 CONSUMED）
 *   4. exceptionProcessing() —— 异常处理（消费失败：删掉 Redis Key，让 RocketMQ 重试时能再次执行）
 * </pre>
 * <p>
 * RepeatConsumptionException 的 error 字段区分两种情况：
 *   error=true  → Key 状态是 CONSUMING（另一个消费者还在处理中，不确定最终结果）→ 抛异常让 RocketMQ 重试
 *   error=false → Key 状态是 CONSUMED（已成功处理过，幂等命中）→ 直接返回 null，不重试
 */
@Aspect
public final class IdempotentAspect {

    /**
     * 增强方法标记 {@link Idempotent} 注解逻辑
     */
    @Around("@annotation(com.java12306.framework.starter.idempotent.annotation.Idempotent)")
    public Object idempotentHandler(ProceedingJoinPoint joinPoint) throws Throwable {
        // 1. 从当前方法上拿到 @Idempotent 注解配置
        Idempotent idempotent = getIdempotent(joinPoint);
        // 2. 根据 scene + type 从工厂里拿到对应的执行处理器（策略模式）
        IdempotentExecuteHandler instance = IdempotentExecuteHandlerFactory.getInstance(idempotent.scene(), idempotent.type());
        Object resultObj;
        try {
            // 3. 前置校验：Redis 里有没有这个幂等 Key？
            instance.execute(joinPoint, idempotent);
            // 4. 执行真正的业务方法
            resultObj = joinPoint.proceed();
            // 5. 后置处理：把 Key 状态标记为"已消费"
            instance.postProcessing();
        } catch (RepeatConsumptionException ex) {
            // ===== 幂等命中：重复消费 =====
            // RepeatConsumptionException 是幂等框架自己抛的，不是业务异常
            if (!ex.getError()) {
                // error=false → Key 状态是 CONSUMED（已成功消费过）→ 直接返回 null 即可
                return null;
            }
            // error=true → Key 状态是 CONSUMING（别人还在处理，结果不确定）→ 抛异常让 RocketMQ 重试
            throw ex;
        } catch (Throwable ex) {
            // ===== 业务执行异常 =====
            // 删掉 Redis Key，让 RocketMQ 重试时能再次通过幂等校验并执行
            instance.exceptionProcessing();
            throw ex;
        } finally {
            // 清理 ThreadLocal 中的上下文（IdempotentContext）
            IdempotentContext.clean();
        }
        return resultObj;
    }

    public static Idempotent getIdempotent(ProceedingJoinPoint joinPoint) throws NoSuchMethodException {
        MethodSignature methodSignature = (MethodSignature) joinPoint.getSignature();
        Method targetMethod = joinPoint.getTarget().getClass().getDeclaredMethod(methodSignature.getName(), methodSignature.getMethod().getParameterTypes());
        return targetMethod.getAnnotation(Idempotent.class);
    }
}