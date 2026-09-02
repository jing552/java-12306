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

package com.java12306.framework.starter.common.threadpool.build;

import com.java12306.framework.starter.designpattern.builder.Builder;

import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 线程工厂 {@link ThreadFactory} 构建器, 构建者模式
 * <p>
 * 支持链式调用配置线程的各项属性，最终通过 {@link #build()} 产出定制化的 ThreadFactory。
 * 典型用法：
 * <pre>{@code
 * ThreadFactory factory = ThreadFactoryBuilder.builder()
 *         .prefix("order-pool")
 *         .daemon(true)
 *         .priority(Thread.NORM_PRIORITY)
 *         .build();
 * }</pre>
 */
public final class ThreadFactoryBuilder implements Builder<ThreadFactory> {

    private static final long serialVersionUID = 1L;

    /**
     * 底层基础线程工厂，负责真正创建线程，默认使用 {@link Executors#defaultThreadFactory()}
     */
    private ThreadFactory backingThreadFactory;

    /**
     * 线程名称前缀，最终线程名格式为 prefix_序号
     */
    private String namePrefix;

    /**
     * 是否为守护线程
     */
    private Boolean daemon;

    /**
     * 线程优先级，范围 [1, 10]，默认继承父线程优先级
     */
    private Integer priority;

    /**
     * 未捕获异常处理器
     */
    private Thread.UncaughtExceptionHandler uncaughtExceptionHandler;

    /**
     * 设置底层基础线程工厂
     *
     * @param backingThreadFactory 基础线程工厂
     * @return this，支持链式调用
     */
    public ThreadFactoryBuilder threadFactory(ThreadFactory backingThreadFactory) {
        this.backingThreadFactory = backingThreadFactory;
        return this;
    }

    /**
     * 设置线程名称前缀
     *
     * @param namePrefix 名称前缀，最终线程名格式为 prefix_序号
     * @return this，支持链式调用
     */
    public ThreadFactoryBuilder prefix(String namePrefix) {
        this.namePrefix = namePrefix;
        return this;
    }

    /**
     * 设置是否为守护线程
     *
     * @param daemon true 表示守护线程，JVM 退出时自动结束
     * @return this，支持链式调用
     */
    public ThreadFactoryBuilder daemon(boolean daemon) {
        this.daemon = daemon;
        return this;
    }

    /**
     * 设置线程优先级
     *
     * @param priority 线程优先级，必须在 [1, 10] 范围内
     * @return this，支持链式调用
     * @throws IllegalArgumentException 如果优先级超出范围
     */
    public ThreadFactoryBuilder priority(int priority) {
        if (priority < Thread.MIN_PRIORITY) {
            throw new IllegalArgumentException(String.format("Thread priority ({}) must be >= {}", priority, Thread.MIN_PRIORITY));
        }
        if (priority > Thread.MAX_PRIORITY) {
            throw new IllegalArgumentException(String.format("Thread priority ({}) must be <= {}", priority, Thread.MAX_PRIORITY));
        }
        this.priority = priority;
        return this;
    }

    /**
     * 设置未捕获异常处理器
     *
     * @param uncaughtExceptionHandler 未捕获异常处理器
     */
    public void uncaughtExceptionHandler(Thread.UncaughtExceptionHandler uncaughtExceptionHandler) {
        this.uncaughtExceptionHandler = uncaughtExceptionHandler;
    }

    /**
     * 创建 ThreadFactoryBuilder 实例
     *
     * @return 新的构建器实例
     */
    public static ThreadFactoryBuilder builder() {
        return new ThreadFactoryBuilder();
    }

    /**
     * 构建定制化的 ThreadFactory
     *
     * @return 配置完成的 ThreadFactory 实例
     */
    @Override
    public ThreadFactory build() {
        return build(this);
    }

    /**
     * 核心构建逻辑：根据构建器配置生成 ThreadFactory
     * <p>
     * 每次调用 newThread 时会：
     * <ol>
     *   <li>委托基础线程工厂创建线程</li>
     *   <li>设置线程名称（prefix + 自增序号）</li>
     *   <li>设置守护模式</li>
     *   <li>设置优先级</li>
     *   <li>设置未捕获异常处理器</li>
     * </ol>
     *
     * @param builder 构建器配置
     * @return 定制化的 ThreadFactory
     */
    private static ThreadFactory build(ThreadFactoryBuilder builder) {
        // 获取基础线程工厂，未指定则使用 JDK 默认工厂
        final ThreadFactory backingThreadFactory = (null != builder.backingThreadFactory)
                ? builder.backingThreadFactory
                : Executors.defaultThreadFactory();
        final String namePrefix = builder.namePrefix;
        final Boolean daemon = builder.daemon;
        final Integer priority = builder.priority;
        final Thread.UncaughtExceptionHandler handler = builder.uncaughtExceptionHandler;
        // 若指定了名称前缀，则使用序号计数器生成唯一线程名
        final AtomicLong count = (null == namePrefix) ? null : new AtomicLong();
        return r -> {
            // 委托基础工厂创建线程，再按配置逐项定制
            final Thread thread = backingThreadFactory.newThread(r);
            if (null != namePrefix) {
                // 设置线程名：prefix_序号
                thread.setName(namePrefix + "_" + count.getAndIncrement());
            }
            if (null != daemon) {
                // 设置守护模式
                thread.setDaemon(daemon);
            }
            if (null != priority) {
                // 设置线程优先级
                thread.setPriority(priority);
            }
            if (null != handler) {
                // 设置未捕获异常处理器
                thread.setUncaughtExceptionHandler(handler);
            }
            return thread;
        };
    }
}