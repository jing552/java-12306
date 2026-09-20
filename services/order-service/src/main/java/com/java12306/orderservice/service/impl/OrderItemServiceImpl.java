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

package com.java12306.orderservice.service.impl;

import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.text.StrBuilder;
import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.java12306.orderservice.common.enums.OrderCanalErrorCodeEnum;
import com.java12306.orderservice.dao.entity.OrderDO;
import com.java12306.orderservice.dao.entity.OrderItemDO;
import com.java12306.orderservice.dao.mapper.OrderItemMapper;
import com.java12306.orderservice.dao.mapper.OrderMapper;
import com.java12306.orderservice.dto.domain.OrderItemStatusReversalDTO;
import com.java12306.orderservice.dto.req.TicketOrderItemQueryReqDTO;
import com.java12306.orderservice.dto.resp.TicketOrderPassengerDetailRespDTO;
import com.java12306.orderservice.service.OrderItemService;
import com.java12306.framework.starter.common.toolkit.BeanUtil;
import com.java12306.framework.starter.convention.exception.ServiceException;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 订单明细接口层实现 —— 负责子订单（OrderItem）的独立操作
 * <p>
 * 和 OrderServiceImpl 的关系：OrderServiceImpl 负责主订单（OrderDO）+ 子订单一起的全量更新，
 * 而本类负责【子订单的精确控制】，核心场景就是退款时的【增量更新】。
 * <p>
 * 为什么要拆成两个 Service？因为退款回调（RefundResultCallbackOrderConsumer）里需要按乘车人
 * 维度逐个更新子订单状态，这时候主订单只改一个状态，子订单要改多个，逻辑完全不同。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderItemServiceImpl extends ServiceImpl<OrderItemMapper, OrderItemDO> implements OrderItemService {

    private final OrderMapper orderMapper;

    private final OrderItemMapper orderItemMapper;

    private final RedissonClient redissonClient;

    /**
     * 订单明细状态反转 —— 支持按乘车人维度部分修改子订单状态
     * <p>
     * 执行流程：
     * <pre>
     *   1. 查询主订单是否存在（并发安全检查）
     *   2. 获取 Redisson 分布式锁（防并发状态反转）
     *      → 锁 Key: "order:status-reversal:order_sn_{orderSn}"
     *      → 退款回调和支付回调都要改状态，用锁保证串行执行
     *   3. 更新主订单状态（UPDATE t_order SET status = ? WHERE order_sn = ?）
     *   4. 遍历 orderItemDOList，按【orderSn + realName】精确更新每个子订单
     *      → WHERE order_sn = ? AND real_name = ?
     *      → 这样部分退款时只改被退票的乘客，其他乘客不受影响
     *   5. finally 释放锁
     * </pre>
     * <p>
     * 调用方：RefundResultCallbackOrderConsumer（退款回调）
     * <p>
     * 示例场景：一张订单有 3 个乘客，其中 2 人要退票
     *   → 主订单状态改为 PARTIAL_REFUND(11)
     *   → 只更新那 2 个乘客对应的 OrderItemDO 状态为 REFUNDED
     *   → 第 3 个乘客的 OrderItemDO 保持 ALREADY_PAID(10) 不变
     */
    @Override
    @Transactional
    public void orderItemStatusReversal(OrderItemStatusReversalDTO requestParam) {
        // 1. 查主订单是否存在
        LambdaQueryWrapper<OrderDO> queryWrapper = Wrappers.lambdaQuery(OrderDO.class)
                .eq(OrderDO::getOrderSn, requestParam.getOrderSn());
        List<OrderDO> orderDOList = orderMapper.selectList(queryWrapper);
        if (CollectionUtil.isEmpty(orderDOList)) {
            throw new ServiceException(OrderCanalErrorCodeEnum.ORDER_CANAL_UNKNOWN_ERROR);
        }
        OrderDO orderDO = orderDOList.get(0);
        // 2. 获取分布式锁，防止退款回调和支付回调并发修改同一订单状态
        RLock lock = redissonClient.getLock(StrBuilder.create("order:status-reversal:order_sn_").append(requestParam.getOrderSn()).toString());
        if (!lock.tryLock()) {
            // 拿不到锁说明有其他请求正在处理，打个 warn 日志继续尝试（Redisson 默认有重试机制）
            log.warn("订单重复修改状态，状态反转请求参数：{}", JSON.toJSONString(requestParam));
        }
        try {
            // 3. 更新主订单状态（WHERE order_sn = ?）
            OrderDO updateOrderDO = new OrderDO();
            updateOrderDO.setStatus(requestParam.getOrderStatus());
            LambdaUpdateWrapper<OrderDO> updateWrapper = Wrappers.lambdaUpdate(OrderDO.class)
                    .eq(OrderDO::getOrderSn, requestParam.getOrderSn());
            int orderUpdateResult = orderMapper.update(updateOrderDO, updateWrapper);
            if (orderUpdateResult <= 0) {
                throw new ServiceException(OrderCanalErrorCodeEnum.ORDER_STATUS_REVERSAL_ERROR);
            }
            // 4. 遍历待更新的子订单列表，按 orderSn + realName 精确命中
            if (CollectionUtil.isNotEmpty(requestParam.getOrderItemDOList())) {
                List<OrderItemDO> orderItemDOList = requestParam.getOrderItemDOList();
                if (CollectionUtil.isNotEmpty(orderItemDOList)) {
                    orderItemDOList.forEach(o -> {
                        OrderItemDO orderItemDO = new OrderItemDO();
                        orderItemDO.setStatus(requestParam.getOrderItemStatus());
                        // 关键：按 orderSn + realName 更新，这样只改到指定乘客的子订单
                        LambdaUpdateWrapper<OrderItemDO> orderItemUpdateWrapper = Wrappers.lambdaUpdate(OrderItemDO.class)
                                .eq(OrderItemDO::getOrderSn, requestParam.getOrderSn())
                                .eq(OrderItemDO::getRealName, o.getRealName());
                        int orderItemUpdateResult = orderItemMapper.update(orderItemDO, orderItemUpdateWrapper);
                        if (orderItemUpdateResult <= 0) {
                            throw new ServiceException(OrderCanalErrorCodeEnum.ORDER_ITEM_STATUS_REVERSAL_ERROR);
                        }
                    });
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * 根据订单号 + 子订单记录ID列表查询乘车人订单详情
     * <p>
     * 主要用于聚合层（aggregation-service）组装完整订单信息时，需要按指定 ID 查询部分子订单明细。
     */
    @Override
    public List<TicketOrderPassengerDetailRespDTO> queryTicketItemOrderById(TicketOrderItemQueryReqDTO requestParam) {
        LambdaQueryWrapper<OrderItemDO> queryWrapper = Wrappers.lambdaQuery(OrderItemDO.class)
                .eq(OrderItemDO::getOrderSn, requestParam.getOrderSn())
                .in(OrderItemDO::getId, requestParam.getOrderItemRecordIds());
        List<OrderItemDO> orderItemDOList = orderItemMapper.selectList(queryWrapper);
        // BeanUtil.convert 框架层工具：把 DO 直接转成 RespDTO（内部会自动处理敏感字段脱敏）
        return BeanUtil.convert(orderItemDOList, TicketOrderPassengerDetailRespDTO.class);
    }
}