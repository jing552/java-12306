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

package com.java12306.ticketservice.service.handler.ticket.base;

import com.java12306.framework.starter.cache.DistributedCache;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 高铁商务座验证座位
 */
public class TrainBusinessCheckSeat implements TrainBitMapCheckSeat {

    /**
     * 高铁商务座是否存在检查方法
     * 使用 Redis BitMap 逐列检查指定列中是否有足够数量的座位已被占用
     * BitMap 布局：2排×3列，bit位 = 列索引 + 排索引 × 3
     * 例如第2排C列 → bit = 1 + 1×3 = 4
     *
     * @param key              Redis BitMap 的缓存Key（对应某个车厢）
     * @param convert          座位统计Map，{列索引 → 需要检查的座位数}，如 {0:1, 2:1} 表示A列需1个、F列需1个
     * @param distributedCache 分布式缓存接口
     * @return 所有指定列都满足所需座位数则返回 true，任意一列不满足则 false
     */
    @Override
    public boolean checkSeat(final String key, HashMap<Integer, Integer> convert, DistributedCache distributedCache) {
        boolean flag = false;
        ValueOperations<String, String> opsForValue = ((StringRedisTemplate) distributedCache.getInstance()).opsForValue();
        AtomicInteger matchCount = new AtomicInteger(0);
        // 遍历3列：i=0(A列)、i=1(C列)、i=2(F列)
        for (int i = 0; i < 3; i++) {
            int cnt = 0;
            // 只检查 convert 中指定的列，无关列跳过
            if (convert.containsKey(i)) {
                // 遍历2排：j=0(第1排)、j=1(第2排)
                for (int j = 0; j < 2; j++) {
                    // bit位 = 列索引 + 排索引 × 3，读取该座位是否被占用
                    Boolean bit = opsForValue.getBit(key, i + j * 3);
                    if (null != bit && bit) {
                        cnt = cnt + 1;
                    }
                    // 当前列已统计到足够占用数，标记该列满足
                    if (cnt == convert.get(i)) {
                        matchCount.getAndIncrement();
                        break;
                    }
                }
                // 当前列检查完毕但未达标，短路返回（没必要继续检查其他列）
                if (cnt != convert.get(i)) {
                    break;
                }
            }
            // 所有关心的列都已满足，设置成功标记
            if (matchCount.get() == convert.size()) {
                flag = true;
                break;
            }
        }
        return flag;
    }

    /**
     * 高铁商务座选择座位是否可用检查
     * 商务座只有2排，逻辑上有特殊处理：
     * - 单选1个座位时：只要指定座位或同列另一排有空闲，就认为可用（调用方会尝试备选）
     * - 多选座位时：每个指定的座位都必须精确匹配为空闲
     *
     * @param chooseSeatList 用户选择的座位号列表，如 ["01A"] 或 ["01A", "01C"]
     * @param actualSeats    座位状态二维数组，0=空闲 1=占用，actualSeats[排][列]
     * @param SEAT_Y_INT     座位列号→数组列索引映射，如 {'A':0, 'C':1, 'F':2}
     * @return true=存在可用座位，false=无法满足
     */
    @Override
    public boolean checkChooseSeat(List<String> chooseSeatList, int[][] actualSeats, Map<Character, Integer> SEAT_Y_INT) {
        boolean isExists = true;
        for (int i = 0; i < chooseSeatList.size(); i++) {
            if (chooseSeatList.size() == 1) {
                // 单选1个座位：宽松模式，只要同列还有空位就算可用
                // 例如选01A，如果01A被占但02A空闲，也算可用（调用方会用02A替补）
                String chooseSeat = chooseSeatList.get(i);
                int seatX = Integer.parseInt(chooseSeat.substring(1));   // 行号（排）
                int seatY = SEAT_Y_INT.get(chooseSeat.charAt(0));        // 列号
                if (actualSeats[seatX][seatY] != 0 && actualSeats[1][seatY] != 0) {
                    break;  // 指定座位和同列备选都满，无法满足
                }
            } else {
                // 多选座位：严格模式，每个指定座位都必须精确为空闲
                String chooseSeat = chooseSeatList.get(i);
                int seatX = Integer.parseInt(chooseSeat.substring(1));
                int seatY = SEAT_Y_INT.get(chooseSeat.charAt(0));
                if (actualSeats[seatX][seatY] != 0) {
                    isExists = false;  // 任意一个被占即失败
                    break;
                }
            }
        }
        return isExists;
    }
}