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

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import com.java12306.framework.starter.common.toolkit.ThreadUtil;

import java.lang.reflect.Proxy;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 拒绝策略代理工具类
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RejectedProxyUtil {

    /**
     * 创建拒绝策略代理类
     * <p>
     * 通过 JDK 动态代理对原始拒绝策略进行增强，在拒绝策略被触发时自动完成：
     * <ol>
     *   <li>拒绝次数自动统计（rejectedNum 自增）</li>
     *   <li>记录错误日志（模拟报警，生产环境可接入监控系统）</li>
     *   <li>委托原始拒绝策略执行真正的拒绝逻辑</li>
     * </ol>
     *
     * @param rejectedExecutionHandler 真正的线程池拒绝策略执行器（如 AbortPolicy、CallerRunsPolicy 等）
     * @param rejectedNum              拒绝策略执行统计器，每次拒绝发生时自动 +1
     * @return 代理拒绝策略，可直接通过 {@link ThreadPoolExecutor#setRejectedExecutionHandler} 设置到线程池
     * @see RejectedProxyInvocationHandler 代理逻辑处理器
     */
    public static RejectedExecutionHandler createProxy(RejectedExecutionHandler rejectedExecutionHandler, AtomicLong rejectedNum) {
        // 动态代理模式: 增强线程池拒绝策略，比如：拒绝任务报警或加入延迟队列重复放入等逻辑
        return (RejectedExecutionHandler) Proxy
                .newProxyInstance(
                        rejectedExecutionHandler.getClass().getClassLoader(), // 使用原始拒绝策略的类加载器
                        new Class[]{RejectedExecutionHandler.class},          // 代理实现的接口
                        new RejectedProxyInvocationHandler(rejectedExecutionHandler, rejectedNum)); // 代理逻辑处理器
    }

    /**
     * 测试线程池拒绝策略动态代理程序
     */
    public static void main(String[] args) {
        // 创建线程池：核心线程1，最大线程3，队列容量1，故意制造资源紧张场景
        ThreadPoolExecutor threadPoolExecutor =
                new ThreadPoolExecutor(1, 3, 1024, TimeUnit.SECONDS, new LinkedBlockingQueue<>(1));
        // 使用 JDK 默认的 AbortPolicy（拒绝时抛异常）
        ThreadPoolExecutor.AbortPolicy abortPolicy = new ThreadPoolExecutor.AbortPolicy();
        // 拒绝次数计数器
        AtomicLong rejectedNum = new AtomicLong();
        // 通过代理包装原始拒绝策略，增加计数和报警能力
        RejectedExecutionHandler proxyRejectedExecutionHandler = RejectedProxyUtil.createProxy(abortPolicy, rejectedNum);
        // 将代理拒绝策略设置到线程池
        threadPoolExecutor.setRejectedExecutionHandler(proxyRejectedExecutionHandler);
        // 提交 5 个长时间任务，预期第 5 个任务会被拒绝
        for (int i = 0; i < 5; i++) {
            try {
                threadPoolExecutor.execute(() -> ThreadUtil.sleep(100000L));
            } catch (Exception ignored) {
                // 捕获拒绝异常，打印堆栈便于观察
                ignored.printStackTrace();
            }
        }
        // 输出拒绝次数，预期结果为 1
        System.out.println("================ 线程池拒绝策略执行次数: " + rejectedNum.get());
    }
}