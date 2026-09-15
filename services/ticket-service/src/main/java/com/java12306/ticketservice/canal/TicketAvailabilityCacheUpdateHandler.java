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

package com.java12306.ticketservice.canal;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import lombok.RequiredArgsConstructor;
import com.java12306.ticketservice.common.enums.CanalExecuteStrategyMarkEnum;
import com.java12306.ticketservice.common.enums.SeatStatusEnum;
import com.java12306.ticketservice.mq.event.CanalBinlogEvent;
import com.java12306.framework.starter.cache.DistributedCache;
import com.java12306.framework.starter.designpattern.strategy.AbstractExecuteStrategy;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.java12306.ticketservice.common.constant.RedisKeyConstant.TRAIN_STATION_REMAINING_TICKET;

/**
 * 列车余票缓存更新组件
 */
@Component
@RequiredArgsConstructor
public class TicketAvailabilityCacheUpdateHandler implements AbstractExecuteStrategy<CanalBinlogEvent, Void> {

    private final DistributedCache distributedCache;

    /**
     * 处理 t_seat 表的 binlog UPDATE 事件，同步更新 Redis 余票缓存
     * <p>
     * 核心逻辑：
     * <ol>
     *   <li>过滤：只处理 seat_status 有变更的行（old 有值 且 new 为 AVAILABLE/LOCKED）</li>
     *   <li>计算增量：old=AVAILABLE(0) → 座位被锁定，余票-1；old=LOCKED(1) → 座位释放，余票+1</li>
     *   <li>聚合：同一缓存 key + 座位类型的多次变更合并为一次 HINCRBY</li>
     *   <li>写入：批量 HINCRBY 更新 Redis Hash</li>
     * </ol>
     *
     * @param message Canal 推送的 binlog 变更事件，包含 old（变更前）和 data（变更后）
     */
    @Override
    public void execute(CanalBinlogEvent message) {
        List<Map<String, Object>> messageDataList = new ArrayList<>();
        List<Map<String, Object>> actualOldDataList = new ArrayList<>();
        // 1. 过滤：只保留 seat_status 确实发生变更的行（old有值 且 new为AVAILABLE或LOCKED）
        for (int i = 0; i < message.getOld().size(); i++) {
            Map<String, Object> oldDataMap = message.getOld().get(i);
            // 必须有旧的seat_status（说明该字段被UPDATE了）
            if (oldDataMap.get("seat_status") != null && StrUtil.isNotBlank(oldDataMap.get("seat_status").toString())) {
                Map<String, Object> currentDataMap = message.getData().get(i);
                // 新的seat_status必须是AVAILABLE(0)或LOCKED(1)（排除已售出等状态）
                if (StrUtil.equalsAny(currentDataMap.get("seat_status").toString(), String.valueOf(SeatStatusEnum.AVAILABLE.getCode()), String.valueOf(SeatStatusEnum.LOCKED.getCode()))) {
                    actualOldDataList.add(oldDataMap);
                    messageDataList.add(currentDataMap);
                }
            }
        }
        if (CollUtil.isEmpty(messageDataList) || CollUtil.isEmpty(actualOldDataList)) {
            return;
        }
        // 2. 聚合变更：按缓存key + 座位类型分组，合并同一区间的多次变更
        //    key: TRAIN_STATION_REMAINING_TICKET + trainId_startStation_endStation
        //    value: {seatType → net_increment}
        Map<String, Map<Integer, Integer>> cacheChangeKeyMap = new HashMap<>();
        for (int i = 0; i < messageDataList.size(); i++) {
            Map<String, Object> each = messageDataList.get(i);
            Map<String, Object> actualOldData = actualOldDataList.get(i);
            String seatStatus = actualOldData.get("seat_status").toString();
            // 旧状态为AVAILABLE(0) → 可用座位被锁定/售出 → 余票-1
            // 旧状态为LOCKED(1)   → 锁定座位被释放       → 余票+1
            int increment = Objects.equals(seatStatus, "0") ? -1 : 1;
            String trainId = each.get("train_id").toString();
            String hashCacheKey = TRAIN_STATION_REMAINING_TICKET + trainId + "_" + each.get("start_station") + "_" + each.get("end_station");
            Map<Integer, Integer> seatTypeMap = cacheChangeKeyMap.get(hashCacheKey);
            if (CollUtil.isEmpty(seatTypeMap)) {
                seatTypeMap = new HashMap<>();
            }
            Integer seatType = Integer.parseInt(each.get("seat_type").toString());
            Integer num = seatTypeMap.get(seatType);
            // 累加同一key下同类型的变更量
            seatTypeMap.put(seatType, num == null ? increment : num + increment);
            cacheChangeKeyMap.put(hashCacheKey, seatTypeMap);
        }
        // 3. 批量写入：一次HINCRBY完成所有缓存key的更新
        StringRedisTemplate instance = (StringRedisTemplate) distributedCache.getInstance();
        cacheChangeKeyMap.forEach((cacheKey, cacheVal) -> cacheVal.forEach((seatType, num) -> instance.opsForHash().increment(cacheKey, String.valueOf(seatType), num)));
    }

    @Override
    public String mark() {
        return CanalExecuteStrategyMarkEnum.T_SEAT.getActualTable();
    }
}