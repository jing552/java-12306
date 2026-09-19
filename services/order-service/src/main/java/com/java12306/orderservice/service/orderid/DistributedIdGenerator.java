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

/**
 * 全局唯一订单号生成器
 * <p>
 * 基于雪花算法（Snowflake）变体实现，共 53 位：
 * <pre>
 * | 41 位时间戳（毫秒，偏移后） | 5 位节点 ID | 7 位序列号 |
 * </pre>
 * 支持最多 32 个节点，每毫秒每节点最多生成 128 个 ID
 */
public class DistributedIdGenerator {

    /** 基准时间戳：2021-01-01 00:00:00（毫秒），用于缩减时间戳位数 */
    private static final long EPOCH = 1609459200000L;

    /** 节点 ID 占用位数：5 位，支持最多 32 个节点 */
    private static final int NODE_BITS = 5;

    /** 序列号占用位数：7 位，每毫秒每节点最多生成 128 个 ID */
    private static final int SEQUENCE_BITS = 7;

    /** 当前节点编号 */
    private final long nodeID;

    /** 上一次生成 ID 的时间戳（偏移后），初始值 -1 表示从未生成过 */
    private long lastTimestamp = -1L;

    /** 当前毫秒内的序列号 */
    private long sequence = 0L;

    /**
     * 构造分布式 ID 生成器
     *
     * @param nodeID 节点编号，范围 0 ~ 31
     */
    public DistributedIdGenerator(long nodeID) {
        this.nodeID = nodeID;
    }

    /**
     * 生成全局唯一 ID
     *
     * @return 全局唯一 ID
     * @throws RuntimeException 发生时钟回拨时抛出
     */
    public synchronized long generateId() {
        // 获取当前毫秒级时间戳，减去基准时间 EPOCH 以缩减位数，从 2021-01-01 起算
        long timestamp = System.currentTimeMillis() - EPOCH;

        // 时钟回拨检测：若当前时间戳小于上次生成 ID 的时间戳，说明系统时钟发生了回拨
        // 此时直接抛出异常，避免生成重复 ID
        if (timestamp < lastTimestamp) {
            throw new RuntimeException("Clock moved backwards. Refusing to generate ID.");
        }

        if (timestamp == lastTimestamp) {
            // 同一毫秒内，序列号自增，通过位与运算保证序列号不超过 SEQUENCE_BITS 位的最大值（防止溢出）
            // 例如 SEQUENCE_BITS=7，则 ((1<<7)-1)=127，序列号范围 0~127
            sequence = (sequence + 1) & ((1 << SEQUENCE_BITS) - 1);

            // 如果自增后序列号变为 0，说明该毫秒内的序列号已全部用完（共生成了 128 个）
            // 需要阻塞等待到下一毫秒，才能继续生成 ID
            if (sequence == 0) {
                timestamp = tilNextMillis(lastTimestamp);
            }
        } else {
            // 进入了新的毫秒，序列号重置为 0
            sequence = 0L;
        }

        // 更新"上一次生成 ID 的时间戳"为当前时间戳
        lastTimestamp = timestamp;

        // 按位拼接三个部分，组合成最终的 53 位雪花 ID：
        //   timestamp << 12  → 时间戳左移 12 位，占据高 41 位
        //   nodeID << 7      → 节点 ID 左移 7 位，占据中间 5 位
        //   sequence         → 序列号不变，占据最低 7 位
        // 通过按位或运算 | 将三者合并为一个 long 值
        return (timestamp << (NODE_BITS + SEQUENCE_BITS)) | (nodeID << SEQUENCE_BITS) | sequence;
    }

    /**
     * 等待到下一毫秒，解决同一毫秒内序列号耗尽的问题
     *
     * @param lastTimestamp 上一次生成 ID 的时间戳
     * @return 下一毫秒的时间戳
     */
    private long tilNextMillis(long lastTimestamp) {
        long timestamp = System.currentTimeMillis() - EPOCH;
        while (timestamp <= lastTimestamp) {
            timestamp = System.currentTimeMillis() - EPOCH;
        }
        return timestamp;
    }
}