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

package com.java12306.orderservice.service.orderid;

import lombok.RequiredArgsConstructor;
import com.java12306.framework.starter.cache.DistributedCache;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 订单 ID 全局唯一生成器管理
 * <p>
 * 在 Spring Bean 初始化阶段（{@link #afterPropertiesSet()}），通过 Redis 自增 + 分布式锁
 * 为每个应用实例分配一个唯一的节点编号（nodeID），然后基于 Snowflake 雪花算法生成订单 ID。
 * <p>
 * 最终订单 ID 由两部分拼接而成：
 * <pre>
 * | 雪花算法生成的全局唯一 ID | 用户 ID 后 6 位（分库分表基因） |
 * </pre>
 * 其中"用户 ID 后 6 位"作为分库分表的路由因子，使得同一用户的订单落在同一库表中。
 */
@Component
@RequiredArgsConstructor
public final class OrderIdGeneratorManager implements InitializingBean {

    /** Redisson 客户端，用于获取分布式锁 */
    private final RedissonClient redissonClient;

    /** 分布式缓存抽象，底层封装了 StringRedisTemplate */
    private final DistributedCache distributedCache;

    /** 雪花算法 ID 生成器实例，static 修饰以便在静态方法 generateId 中直接调用 */
    private static DistributedIdGenerator DISTRIBUTED_ID_GENERATOR;

    /**
     * 生成订单全局唯一 ID
     * <p>
     * 在雪花 ID 后拼接用户 ID 对 1000000 取模的结果，作为分库分表的"基因"。
     * 这样同一用户的订单 ID 后缀相同，可直接用于路由到同一分库分表。
     *
     * @param userId 用户 ID
     * @return 订单 ID = 雪花ID + 用户ID后6位
     */
    public static String generateId(long userId) {
        // userId % 1000000 取用户 ID 的低 6 位（0 ~ 999999），作为分库分表基因
        // 例如 userId=123456789 → 456789，拼接在雪花 ID 之后
        return DISTRIBUTED_ID_GENERATOR.generateId() + String.valueOf(userId % 1000000);
    }

    /**
     * Spring Bean 属性注入完成后执行，为当前应用实例分配一个全局唯一的节点编号。
     * <p>
     * 执行流程：
     * <ol>
     *     <li>抢 Redis 分布式锁，防止多个实例同时分配 nodeID 造成冲突</li>
     *     <li>对 Redis 中的计数器 key 执行 increment 自增</li>
     *     <li>自增值超过最大节点数（32）时重置为 0，实现节点编号的循环复用</li>
     *     <li>用分配到的 nodeID 创建雪花算法生成器实例</li>
     * </ol>
     */
    @Override
    public void afterPropertiesSet() throws Exception {
        // Redis 分布式锁的 key，保证同一时刻只有一个实例能分配 nodeID
        String LOCK_KEY = "distributed_id_generator_lock_key";
        RLock lock = redissonClient.getLock(LOCK_KEY);
        lock.lock();
        try {
            // 从统一缓存抽象中获取底层 StringRedisTemplate 实例
            StringRedisTemplate instance = (StringRedisTemplate) distributedCache.getInstance();

            // Redis 中存储节点分配计数器的 key
            String DISTRIBUTED_ID_GENERATOR_KEY = "distributed_id_generator_config";

            // 对计数器执行 increment，原子自增并返回自增后的值
            // 如果 key 不存在，increment 会初始化为 1；Optional 处理极端情况下的 null
            long incremented = Optional.ofNullable(instance.opsForValue().increment(DISTRIBUTED_ID_GENERATOR_KEY)).orElse(0L);

            // 节点编号上限 32，对应雪花算法中 NODE_BITS=5（2^5=32），即最多支持 32 个节点
            // 超过后将计数器重置为 0，实现 nodeID 的循环复用
            // 注意：这里只是提供一种分库分表基因法的实现思路，所以将标识位定义 32。其次，如果对比 TB 网站订单号，应该不是在应用内生成，而是有一个全局服务调用获取
            int NODE_MAX = 32;
            if (incremented > NODE_MAX) {
                incremented = 0;
                instance.opsForValue().set(DISTRIBUTED_ID_GENERATOR_KEY, "0");
            }

            // 用分配到的 nodeID（0~31）初始化雪花算法生成器
            DISTRIBUTED_ID_GENERATOR = new DistributedIdGenerator(incremented);
        } finally {
            // 无论成功或异常都释放锁，必须放在 finally 中避免死锁
            lock.unlock();
        }
    }
}