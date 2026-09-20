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

package com.java12306.payservice.service.payid;

import lombok.RequiredArgsConstructor;
import com.java12306.framework.starter.cache.DistributedCache;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 支付ID全局唯一生成器管理 - 生成支付流水号(pay_sn)
 * 
 * ---- 生成规则 ----
 * pay_sn = 雪花算法ID(18位) + order_sn后6位
 * 示例: "738797421847296287" + "287488" = "738797421847296287287488"
 * 
 * ---- 设计原因 ----
 * 支付单分库分表需要order_sn后6位作为分片键
 * 将order_sn后缀嵌入pay_sn中，确保同一订单的支付单落同一分片
 */
@Component
@RequiredArgsConstructor
public final class PayIdGeneratorManager implements InitializingBean {

    private final RedissonClient redissonClient;
    private final DistributedCache distributedCache;
    private static DistributedIdGenerator DISTRIBUTED_ID_GENERATOR;

    /**
     * 生成支付全局唯一流水号
     *
     * @param orderSn 订单号
     * @return 支付流水号
     */
    public static String generateId(String orderSn) {
        return DISTRIBUTED_ID_GENERATOR.generateId() + orderSn.substring(orderSn.length() - 6);
    }

    /**
     * Bean初始化后执行：分配机器节点ID并初始化雪花算法生成器
     * 
     * ---- 为什么需要AfterPropertiesSet ----
     * 雪花算法需要唯一的workerId（机器节点标识），在分布式环境下，
     * 每个pay-service实例启动时需要获取一个唯一的编号（0~31）
     * 
     * ---- 执行步骤 ----
     * ① [获取分布式锁] Redisson分布式锁 "distributed_pay_id_generator_lock_key"
     *    防止多个pay-service实例同时竞争workerId
     * ② [原子自增] Redis INCR "distributed_pay_id_generator_config"
     *    第一次启动=1，第二次=2，...，第32次=33
     * ③ [回绕处理] 如果超过32（NODE_MAX），重置为0重新开始
     *    （最多支持32个pay-service实例同时运行）
     * ④ [初始化生成器] new DistributedIdGenerator(workerId)
     *    雪花算法 = timestamp(42bit) + workerId(5bit=0~31) + sequence(7bit)
     * ⑤ [释放分布式锁]
     * 
     * ---- 设计说明 ----
     * 这是一个简化版的workerId分配方案，适合中小规模部署。
     * TB级别的实际系统会有独立的ID生成服务，不是应用内生成。
     */
    @Override
    public void afterPropertiesSet() throws Exception {
        String LOCK_KEY = "distributed_pay_id_generator_lock_key";
        // ① [获取分布式锁] 保证多实例同时启动时只有一个能操作workerId
        RLock lock = redissonClient.getLock(LOCK_KEY);
        lock.lock();
        try {
            StringRedisTemplate instance = (StringRedisTemplate) distributedCache.getInstance();
            String DISTRIBUTED_ID_GENERATOR_KEY = "distributed_pay_id_generator_config";
            // ② [原子自增] Redis INCR命令，线程安全地获取递增序号
            // 第一个实例启动→incremented=1，第二个→2，...
            long incremented = Optional.ofNullable(instance.opsForValue().increment(DISTRIBUTED_ID_GENERATOR_KEY)).orElse(0L);
            // ③ [回绕处理] workerId范围：0~31（5bit能表示的最大值）
            // 超过32个实例时，从0开始重新分配（旧的实例可能已下线）
            int NODE_MAX = 32;
            if (incremented > NODE_MAX) {
                incremented = 0;
                instance.opsForValue().set(DISTRIBUTED_ID_GENERATOR_KEY, "0");
            }
            // ④ [初始化生成器] 传入workerId，静态变量供 generateId() 静态方法使用
            // 雪花算法组件：timestamp(42bit) + workerId(5bit) + sequence(7bit) = 54bit
            DISTRIBUTED_ID_GENERATOR = new DistributedIdGenerator(incremented);
        } finally {
            // ⑤ [释放锁] 确保锁一定释放
            lock.unlock();
        }
    }
}