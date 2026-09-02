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

package com.java12306.framework.starter.common.threadpool.proxy;

import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 线程池拒绝策略代理执行器
 */
@Slf4j
@AllArgsConstructor
public class RejectedProxyInvocationHandler implements InvocationHandler {

    /**
     * 被代理的真实拒绝策略对象
     */
    private final Object target;

    /**
     * 拒绝次数计数器
     */
    private final AtomicLong rejectCount;

    /**
     * 代理拦截拒绝策略，在执行前进行计数统计和日志报警
     *
     * @param proxy  代理对象
     * @param method 被调用的方法（即拒绝策略的 rejectedExecution 方法）
     * @param args   方法参数
     * @return 方法返回值
     * @throws Throwable 原始拒绝策略抛出的异常
     */
    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        // 拒绝次数加一
        rejectCount.incrementAndGet();
        try {
            // 模拟报警，生产环境可替换为真实监控告警
            log.error("线程池执行拒绝策略, 此处模拟报警...");
            // 委托真实拒绝策略执行
            return method.invoke(target, args);
        } catch (InvocationTargetException ex) {
            // 反射调用异常，剥离外壳抛出真实原因
            throw ex.getCause();
        }
    }
}