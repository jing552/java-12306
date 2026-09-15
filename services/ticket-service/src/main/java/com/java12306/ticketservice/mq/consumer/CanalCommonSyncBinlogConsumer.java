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

package com.java12306.ticketservice.mq.consumer;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import com.java12306.ticketservice.common.constant.TicketRocketMQConstant;
import com.java12306.ticketservice.common.enums.CanalExecuteStrategyMarkEnum;
import com.java12306.ticketservice.mq.event.CanalBinlogEvent;
import com.java12306.framework.starter.designpattern.strategy.AbstractStrategyChoose;
import com.java12306.framework.starter.idempotent.annotation.Idempotent;
import com.java12306.framework.starter.idempotent.enums.IdempotentSceneEnum;
import com.java12306.framework.starter.idempotent.enums.IdempotentTypeEnum;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 列车车票余量缓存更新消费端（Canal binlog 同步模式）
 * <p>
 * 工作流程：
 * <ol>
 *   <li>Canal 监听 MySQL t_seat 等表的 UPDATE 操作</li>
 *   <li>将 binlog 变更事件发送到 RocketMQ</li>
 *   <li>此消费者根据表名路由到对应的策略处理器，同步更新 Redis 缓存</li>
 * </ol>
 * 注意：此消费者仅在 {@code ticket.availability.cache-update.type=binlog} 时生效
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(
        topic = TicketRocketMQConstant.CANAL_COMMON_SYNC_TOPIC_KEY,
        consumerGroup = TicketRocketMQConstant.CANAL_COMMON_SYNC_CG_KEY
)
public class CanalCommonSyncBinlogConsumer implements RocketMQListener<CanalBinlogEvent> {

    /**
     * 策略选择器：根据表名自动路由到对应的 binlog 事件处理器
     */
    private final AbstractStrategyChoose abstractStrategyChoose;

    /**
     * 缓存更新类型：binlog（Canal 同步）或空（手动扣减）
     */
    @Value("${ticket.availability.cache-update.type:}")
    private String ticketAvailabilityCacheUpdateType;

    /**
     * 处理 Canal binlog 变更事件
     * <p>
     * 过滤条件（以下任一不满足则直接跳过）：
     * <ul>
     *   <li>非 DDL 语句（只处理 DML）</li>
     *   <li>old 数据非空（必须有变更前数据，用于定位缓存）</li>
     *   <li>操作类型为 UPDATE（新增和删除与此无关）</li>
     *   <li>配置开启 binlog 同步模式</li>
     * </ul>
     * 幂等保护：通过 SpEL 表达式生成唯一 key（消息ID + hashCode），
     * 2小时内重复消费直接跳过，防止 RocketMQ 重试导致重复更新
     *
     * @param message Canal binlog 变更事件
     */
    @Idempotent(
            uniqueKeyPrefix = "java12306-ticket:binlog_sync:",
            key = "#message.getId()+'_'+#message.hashCode()",
            type = IdempotentTypeEnum.SPEL,
            scene = IdempotentSceneEnum.MQ,
            keyTimeout = 7200L
    )
    @Override
    public void onMessage(CanalBinlogEvent message) {
        // 过滤：DDL语句、无old数据、非UPDATE操作、非binlog模式 → 全部跳过
        if (message.getIsDdl()
                || CollUtil.isEmpty(message.getOld())
                || !Objects.equals("UPDATE", message.getType())
                || !StrUtil.equals(ticketAvailabilityCacheUpdateType, "binlog")) {
            return;
        }
        // 策略分发：根据变更的表名路由到对应的 Handle*Handler 处理
        // 例如 t_seat 表 → TicketAvailabilityCacheUpdateHandler
        abstractStrategyChoose.chooseAndExecute(
                message.getTable(),
                message,
                CanalExecuteStrategyMarkEnum.isPatternMatch(message.getTable())
        );
    }
}