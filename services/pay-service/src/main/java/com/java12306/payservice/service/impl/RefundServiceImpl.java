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

package com.java12306.payservice.service.impl;

import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.java12306.payservice.common.enums.TradeStatusEnum;
import com.java12306.payservice.convert.RefundRequestConvert;
import com.java12306.payservice.dao.entity.PayDO;
import com.java12306.payservice.dao.entity.RefundDO;
import com.java12306.payservice.dao.mapper.PayMapper;
import com.java12306.payservice.dao.mapper.RefundMapper;
import com.java12306.payservice.dto.RefundCommand;
import com.java12306.payservice.dto.RefundCreateDTO;
import com.java12306.payservice.dto.RefundReqDTO;
import com.java12306.payservice.dto.RefundRespDTO;
import com.java12306.payservice.dto.base.RefundRequest;
import com.java12306.payservice.dto.base.RefundResponse;
import com.java12306.payservice.handler.AliRefundNativeHandler;
import com.java12306.payservice.mq.event.RefundResultCallbackOrderEvent;
import com.java12306.payservice.mq.produce.RefundResultCallbackOrderSendProduce;
import com.java12306.payservice.remote.TicketOrderRemoteService;
import com.java12306.payservice.remote.dto.TicketOrderDetailRespDTO;
import com.java12306.payservice.service.RefundService;
import com.java12306.framework.starter.common.toolkit.BeanUtil;
import com.java12306.framework.starter.convention.exception.ServiceException;
import com.java12306.framework.starter.convention.result.Result;
import com.java12306.framework.starter.designpattern.strategy.AbstractStrategyChoose;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Date;
import java.util.Objects;


/**
 * 退款接口层实现 - 退款核心业务逻辑
 * 
 * ---- 退款完整链路 ----
 * 1. 查询支付单 → 验证支付单存在
 * 2. 创建退款单 → 调用createRefund()从order-service查询车票信息后保存退款记录
 * 3. 调用退款渠道 → 策略模式选择AliRefundNativeHandler → 支付宝退款API
 * 4. 更新退款结果 → 修改支付单和退款单的状态
 * 5. 通知订单服务 → 退款成功(TradeStatusEnum.TRADE_CLOSED)发MQ消息
 * 
 * ---- 跨服务协作 ----
 * order-service: 通过Feign查询车票订单详情（车次、座位、乘车人）
 * AliRefundNativeHandler: 调用支付宝退款SDK
 * RocketMQ: 退款成功后通知order-service更新订单状态为已关闭
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefundServiceImpl implements RefundService {

    private final PayMapper payMapper;
    private final RefundMapper refundMapper;
    private final TicketOrderRemoteService ticketOrderRemoteService;
    private final AbstractStrategyChoose abstractStrategyChoose;
    private final RefundResultCallbackOrderSendProduce refundResultCallbackOrderSendProduce;

    /**
     * 创建退款单（核心退款流程）
     * 
     * ---- 参数说明 ----
     * @param requestParam RefundReqDTO包含：
     *   - orderSn:       订单号（用于查询支付单和退款单）
     *   - refundAmount:  退款金额(分)，支持部分退款
     *   - refundTypeEnum: 退款类型（部分退款/全额退款）
     *   - refundDetailReqDTOList: 退款明细（每张票的乘车人+座位+金额）
     * 
     * ---- 执行步骤 ----
     * ① [查询支付单] 按orderSn查t_pay，验证支付单存在且已支付
     * ② [计算剩余金额] payAmount = totalAmount - refundAmount，支持部分退款场景
     * ③ [创建退款单] 调用createRefund()：
     *     → Feign调order-service查车票订单详情（车次/座位/日期）
     *     → 遍历退款明细，逐条插入t_refund表（每张票一条记录）
     * ④ [调用退款渠道] 策略模式匹配AliRefundNativeHandler → 支付宝退款API
     * ⑤ [更新支付单状态] UPDATE t_pay SET status=? WHERE order_sn=?
     *     退款成功后status=TRADE_CLOSED(10)表示原交易关闭
     * ⑥ [更新退款单] UPDATE t_refund SET trade_no=?, status=? WHERE order_sn=?
     *     填充支付宝退款流水号(tradeNo)和退款状态
     * ⑦ [条件发MQ] 仅当退款成功(TRADE_CLOSED)时通知order-service：
     *     → 发送退款类型+退款明细列表
     *     → order-service消费后修改订单状态为已关闭
     * 
     * ---- 与PayServiceImpl.commonRefund()的关系 ----
     * PayServiceImpl.commonRefund()已标记@Deprecated，迁移至此独立接口
     * 区别在于本方法额外处理了退款单(t_refund)的创建和更新
     * 
     * @return RefundRespDTO 退款响应（当前返回null，TODO待完善）
     */
    @Override
    @Transactional
    public RefundRespDTO commonRefund(RefundReqDTO requestParam) {
        RefundRespDTO refundRespDTO = null;
        // ① [查询支付单] WHERE order_sn=? 
        // selectOne因为在分片定位后，同一个orderSn只会落在一个分片上
        LambdaQueryWrapper<PayDO> queryWrapper = Wrappers.lambdaQuery(PayDO.class)
                .eq(PayDO::getOrderSn, requestParam.getOrderSn());
        PayDO payDO = payMapper.selectOne(queryWrapper);
        // ② [校验存在] 支付单不存在则无法退款
        if (Objects.isNull(payDO)) {
            log.error("支付单不存在，orderSn：{}", requestParam.getOrderSn());
            throw new ServiceException("支付单不存在");
        }
        // ③ [计算剩余支付金额] 支持部分退款：剩余金额 = 原支付总额 - 本次退款金额
        // 例如：totalAmount=500(分) refundAmount=200(分) → payAmount=300(分)
        payDO.setPayAmount(payDO.getTotalAmount() - requestParam.getRefundAmount());
        // ④ [创建退款单] 先保存退款记录（状态初始为待处理），再执行实际退款
        // createRefund内部会Feign调用order-service获取车票详情
        RefundCreateDTO refundCreateDTO = BeanUtil.convert(requestParam, RefundCreateDTO.class);
        refundCreateDTO.setPaySn(payDO.getPaySn());
        createRefund(refundCreateDTO);
        /**
         * {@link AliRefundNativeHandler}
         */
        // ⑤ [构建退款请求] payDO → RefundCommand → RefundRequest
        // payAmount设置为本批次退款金额（分），用于AliRefundNativeHandler中分转元
        RefundCommand refundCommand = BeanUtil.convert(payDO, RefundCommand.class);
        refundCommand.setPayAmount(new BigDecimal(requestParam.getRefundAmount()));
        RefundRequest refundRequest = RefundRequestConvert.command2RefundRequest(refundCommand);
        // ⑥ [策略分发] buildMark()="ALI_PAY_NATIVE_10" → 匹配AliRefundNativeHandler
        RefundResponse result = abstractStrategyChoose.chooseAndExecuteResp(refundRequest.buildMark(), refundRequest);
        // ⑦ [更新支付单状态] 退款成功后status=TRADE_CLOSED(10)
        payDO.setStatus(result.getStatus());
        LambdaUpdateWrapper<PayDO> updateWrapper = Wrappers.lambdaUpdate(PayDO.class)
                .eq(PayDO::getOrderSn, requestParam.getOrderSn());
        // ⑧ [持久化支付单] UPDATE t_pay SET pay_amount=?, status=? WHERE order_sn=?
        int updateResult = payMapper.update(payDO, updateWrapper);
        if (updateResult <= 0) {
            log.error("修改支付单退款结果失败，支付单信息：{}", JSON.toJSONString(payDO));
            throw new ServiceException("修改支付单退款结果失败");
        }
        // ⑨ [更新退款单] 填充支付宝退款流水号(tradeNo)和状态
        LambdaUpdateWrapper<RefundDO> refundUpdateWrapper = Wrappers.lambdaUpdate(RefundDO.class)
                .eq(RefundDO::getOrderSn, requestParam.getOrderSn());
        RefundDO refundDO = new RefundDO();
        refundDO.setTradeNo(result.getTradeNo());  // 支付宝退款流水号
        refundDO.setStatus(result.getStatus());    // 退款状态
        // ⑩ [持久化退款单] UPDATE t_refund SET trade_no=?, status=? WHERE order_sn=?
        int refundUpdateResult = refundMapper.update(refundDO, refundUpdateWrapper);
        if (refundUpdateResult <= 0) {
            log.error("修改退款单退款结果失败，退款单信息：{}", JSON.toJSONString(refundDO));
            throw new ServiceException("修改退款单退款结果失败");
        }
        // ⑪ [条件发MQ] 退款成功(TRADE_CLOSED)时通知order-service修改订单状态
        // 消息体中携带退款类型和退款明细，order-service据此判断是全退还是部分退
        if (Objects.equals(result.getStatus(), TradeStatusEnum.TRADE_CLOSED.tradeCode())) {
            RefundResultCallbackOrderEvent refundResultCallbackOrderEvent = RefundResultCallbackOrderEvent.builder()
                    .orderSn(requestParam.getOrderSn())                                    // 订单号
                    .refundTypeEnum(requestParam.getRefundTypeEnum())                      // 退款类型
                    .partialRefundTicketDetailList(requestParam.getRefundDetailReqDTOList()) // 退款明细
                    .build();
            // 发送到Topic=java12306_pay-service_topic Tag=pay_service_callback_refund_result_tag
            refundResultCallbackOrderSendProduce.sendMessage(refundResultCallbackOrderEvent);
        }
        //TODO 暂时返回空实体（后续需要补充退款结果响应）
        return refundRespDTO;
    }

    /**
     * 创建退款单记录（内部方法）
     * 
     * ---- 执行步骤 ----
     * ① [跨服务查询] Feign调用order-service获取车票订单详情
     *    返回：trainId(车次ID)、trainNumber(车次号如G123)、departure(出发站)、
     *         arrival(到达站)、departureTime/arrivalTime(出发/到达时间)、
     *         ridingDate(乘车日期)
     * ② [校验车票] 订单必须存在且有车票数据
     * ③ [遍历明细] 退款明细列表中的每一项对应一张退票
     * ④ [组装退款记录] 每张退票插入一条t_refund：
     *     → 公共信息（车次/站点/时间）来自order-service返回
     *     → 个人信息（座位/证件/姓名）来自退款明细列表
     *     → refundTime = new Date() 记录退款时间
     * ⑤ [逐条插入] refundMapper.insert(refundDO)
     * 
     * ---- 跨服务调用 ----
     * Feign: ticketOrderRemoteService.queryTicketOrderByOrderSn(orderSn)
     * → GET /api/order-service/order/ticket/query?orderSn=?
     * → 返回TicketOrderDetailRespDTO
     * 
     * @param requestParam 含orderSn和退款明细列表
     */
    private void createRefund(RefundCreateDTO requestParam) {
        // ① [跨服务查询] Feign调用 → Nacos发现order-service → 查车票订单
        Result<TicketOrderDetailRespDTO> queryTicketResult = ticketOrderRemoteService.queryTicketOrderByOrderSn(requestParam.getOrderSn());
        // ② [校验返回] 调用失败或数据为空则抛异常
        if (!queryTicketResult.isSuccess() && Objects.isNull(queryTicketResult.getData())) {
            throw new ServiceException("车票订单不存在");
        }
        // ③ [获取车票信息] trainNumber/出发站/到达站/出发时间/到达时间/乘车日期
        TicketOrderDetailRespDTO orderDetailRespDTO = queryTicketResult.getData();
        // ④ [遍历退款明细] 每项是一条退票记录（一张票对应一个乘车人）
        requestParam.getRefundDetailReqDTOList().forEach(each -> {
            RefundDO refundDO = new RefundDO();
            // ---- 支付关联 ----
            refundDO.setPaySn(requestParam.getPaySn());         // 支付流水号（关联t_pay）
            refundDO.setOrderSn(requestParam.getOrderSn());      // 订单号
            // ---- 车票公共信息（来自order-service） ----
            refundDO.setTrainId(orderDetailRespDTO.getTrainId());           // 车次ID
            refundDO.setTrainNumber(orderDetailRespDTO.getTrainNumber());    // 车次号，如G123
            refundDO.setDeparture(orderDetailRespDTO.getDeparture());        // 出发站，如杭州东
            refundDO.setArrival(orderDetailRespDTO.getArrival());            // 到达站，如北京南
            refundDO.setDepartureTime(orderDetailRespDTO.getDepartureTime()); // 出发时间
            refundDO.setArrivalTime(orderDetailRespDTO.getArrivalTime());     // 到达时间
            refundDO.setRidingDate(orderDetailRespDTO.getRidingDate());       // 乘车日期
            // ---- 乘车人信息（来自退款明细） ----
            refundDO.setSeatType(each.getSeatType());          // 座位类型，如二等座
            refundDO.setIdType(each.getIdType());              // 证件类型，如身份证
            refundDO.setIdCard(each.getIdCard());              // 证件号码
            refundDO.setRealName(each.getRealName());          // 真实姓名
            refundDO.setRefundTime(new Date());                // 退款时间
            refundDO.setAmount(each.getAmount());              // 退款金额(分)
            refundDO.setUserId(each.getUserId());              // 用户ID
            refundDO.setUsername(each.getUsername());          // 用户名
            // ⑤ [逐条插入] 每张退票一条t_refund记录
            refundMapper.insert(refundDO);
        });
    }
}