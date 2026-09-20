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
import cn.hutool.core.collection.CollUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.java12306.payservice.common.enums.TradeStatusEnum;
import com.java12306.payservice.convert.RefundRequestConvert;
import com.java12306.payservice.dao.entity.PayDO;
import com.java12306.payservice.dao.mapper.PayMapper;
import com.java12306.payservice.dto.*;
import com.java12306.payservice.dto.base.PayRequest;
import com.java12306.payservice.dto.base.PayResponse;
import com.java12306.payservice.dto.base.RefundRequest;
import com.java12306.payservice.dto.base.RefundResponse;
import com.java12306.payservice.handler.AliPayNativeHandler;
import com.java12306.payservice.handler.AliRefundNativeHandler;
import com.java12306.payservice.mq.event.PayResultCallbackOrderEvent;
import com.java12306.payservice.mq.produce.PayResultCallbackOrderSendProduce;
import com.java12306.payservice.service.PayService;
import com.java12306.payservice.service.payid.PayIdGeneratorManager;
import com.java12306.framework.starter.cache.DistributedCache;
import com.java12306.framework.starter.common.toolkit.BeanUtil;
import com.java12306.framework.starter.convention.exception.ServiceException;
import com.java12306.framework.starter.designpattern.strategy.AbstractStrategyChoose;
import com.java12306.framework.starter.idempotent.annotation.Idempotent;
import com.java12306.framework.starter.idempotent.enums.IdempotentTypeEnum;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static com.java12306.payservice.common.constant.RedisKeyConstant.ORDER_PAY_RESULT_INFO;

/**
 * 支付接口层实现 - 支付核心业务逻辑
 * 
 * ---- 三大核心流程 ----
 * 1. commonPay():   用户下单 → 创建支付单 → 调用支付宝获取支付页面 → 缓存支付结果
 * 2. callbackPay(): 支付宝异步通知 → 更新支付单状态 → 交易成功则发MQ通知order-service
 * 3. getPayInfoByOrderSn(): 前端轮询查询支付状态（每1秒查一次，等待用户付款）
 * 
 * ---- 关键设计 ----
 * - @Idempotent 幂等防重：基于Redis SETNX的SPEL表达式幂等，防止重复创建支付单
 * - 策略模式：通过AbstractStrategyChoose动态选择支付/退款渠道（目前支持支付宝）
 * - 分布式ID：PayIdGeneratorManager生成全局唯一支付流水号
 * - 分库分表：支付单按order_sn后6位hash路由到2库32表
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PayServiceImpl implements PayService {

    private final PayMapper payMapper;
    private final AbstractStrategyChoose abstractStrategyChoose;
    private final PayResultCallbackOrderSendProduce payResultCallbackOrderSendProduce;
    private final DistributedCache distributedCache;

    /**
     * 创建支付单（核心流程）
     * 
     * ---- 参数说明 ----
     * @param requestParam 支付请求，包含订单号、金额(元)、商品标题、支付渠道等
     * 
     * ---- 幂等保障 ----
     * @Idempotent 注解：基于SPEL表达式，Redis Key = "java12306-pay:lock_create_pay:" + outOrderSn
     * 当同一outOrderSn重复请求时，Redis SETNX返回false，直接拒绝，防止重复创建支付单
     * 
     * ---- 执行步骤 ----
     * ① [缓存穿透检查] 先从Redis查是否有缓存结果，有则直接返回（用户刷新页面不会重复创建）
     * ② [策略分发] 根据buildMark()="ALI_PAY_NATIVE"匹配到AliPayNativeHandler
     * ③ [调用支付宝] AliPayNativeHandler.pay() → 支付宝SDK pageExecute() → 返回支付HTML
     * ④ [生成流水号] PayIdGeneratorManager.generateId() → 雪花ID(18位) + orderSn后6位
     * ⑤ [构建实体] 金额元→分(乘以100)，状态设为WAIT_BUYER_PAY(待付款)
     * ⑥ [持久化] payMapper.insert() → ShardingSphere根据order_sn后6位hash路由到对应分片
     * ⑦ [缓存结果] Redis缓存支付HTML，10分钟过期（用户10分钟内可重复获取同一支付页面）
     * ⑧ [返回响应] 将PayResponse转PayRespDTO，前端拿到HTML自动跳转支付宝收银台
     * 
     * @return PayRespDTO 包含支付宝支付页面HTML（前端自动提交跳转）
     */
    @Idempotent(
            type = IdempotentTypeEnum.SPEL,
            uniqueKeyPrefix = "java12306-pay:lock_create_pay:",
            key = "#requestParam.getOutOrderSn()"
    )
    @Transactional(rollbackFor = Exception.class)
    @Override
    public PayRespDTO commonPay(PayRequest requestParam) {
        // ① [缓存穿透检查] 查Redis：key="java12306-pay-service:order_pay_result:{orderSn}"
        // 如果已存在（用户10分钟内重复请求），直接返回缓存的支付页面，不再重复调支付宝
        PayRespDTO cacheResult = distributedCache.get(ORDER_PAY_RESULT_INFO + requestParam.getOrderSn(), PayRespDTO.class);
        if (cacheResult != null) {
            return cacheResult;
        }
        /**
         * {@link AliPayNativeHandler}
         */
        // ② [策略分发] buildMark()="ALI_PAY_NATIVE" → AbstractStrategyChoose从Spring容器中找到
        // 所有实现了AbstractExecuteStrategy<PayRequest,PayResponse>且mark()="ALI_PAY_NATIVE"的Bean
        // 即 AliPayNativeHandler
        PayResponse result = abstractStrategyChoose.chooseAndExecuteResp(requestParam.buildMark(), requestParam);
        // ③ [构建支付实体] 将请求参数拷贝到PayDO
        PayDO insertPay = BeanUtil.convert(requestParam, PayDO.class);
        // ④ [生成支付流水号] pay_sn = 雪花算法ID + orderSn后6位
        // 为什么要拼接orderSn后缀？因为分库分表按order_sn路由，pay_sn嵌入相同后缀保证路由一致
        String paySn = PayIdGeneratorManager.generateId(requestParam.getOrderSn());
        insertPay.setPaySn(paySn);
        // ⑤ [设置初始状态] WAIT_BUYER_PAY=0，表示等待买家付款
        insertPay.setStatus(TradeStatusEnum.WAIT_BUYER_PAY.tradeCode());
        // ⑥ [金额转换] 元→分：乘以100后取整。数据库中统一存分为单位，避免浮点数精度问题
        insertPay.setTotalAmount(requestParam.getTotalAmount().multiply(new BigDecimal("100")).setScale(0, BigDecimal.ROUND_HALF_UP).intValue());
        // ⑦ [持久化] MyBatis-Plus插入 → ShardingSphere拦截SQL → 根据order_sn后6位hash路由
        int insert = payMapper.insert(insertPay);
        if (insert <= 0) {
            log.error("支付单创建失败，支付聚合根：{}", JSON.toJSONString(requestParam));
            throw new ServiceException("支付单创建失败");
        }
        // ⑧ [缓存支付结果] 存Redis，10分钟过期。用户刷新页面时走步骤①直接返回缓存
        distributedCache.put(ORDER_PAY_RESULT_INFO + requestParam.getOrderSn(), JSON.toJSONString(result), 10, TimeUnit.MINUTES);
        // ⑨ [返回] 转DTO返回给前端
        return BeanUtil.convert(result, PayRespDTO.class);
    }

    /**
     * 支付回调处理（支付宝异步通知到达时执行）
     * 
     * ---- 参数说明 ----
     * @param requestParam 回调参数，由AliPayCallbackHandler构造，包含：
     *   - orderSn:       订单号（原始out_trade_no）
     *   - status:        映射后的内部状态码（如TRADE_SUCCESS=20）
     *   - payAmount:     买家实际付款金额（分）
     *   - tradeNo:       支付宝交易号（28位）
     *   - gmtPayment:    用户付款时间
     * 
     * ---- 执行步骤 ----
     * ① [查询支付单] 按orderSn查t_pay表，ShardingSphere自动路由到正确分片
     * ② [填充支付结果] 将支付宝返回的交易号、状态、付款金额、付款时间写入支付单
     * ③ [更新数据库] LambdaUpdateWrapper按orderSn定位记录，执行UPDATE
     * ④ [条件发MQ] 仅当交易成功(TRADE_SUCCESS)时：发送消息到order-service
     *   - Topic: java12306_pay-service_topic
     *   - Tag: pay_service_callback_pay_result_tag
     *   - Consumer: order-service的PayResultCallbackOrderConsumer
     * 
     * ---- 注意 ----
     * 此方法不直接由Controller调用，而是由AliPayCallbackHandler.callback()间接调用
     * 支付宝回调需要返回HTTP 200，所以Controller方法不抛异常，异常在此处抛出并回滚事务
     */
    @Transactional(rollbackFor = Exception.class)
    @Override
    public void callbackPay(PayCallbackReqDTO requestParam) {
        // ① [查询支付单] 构造查询条件：WHERE order_sn = ?
        // selectList而非selectOne是因为ShardingSphere分表后不能保证唯一，取第一条
        LambdaQueryWrapper<PayDO> queryWrapper = Wrappers.lambdaQuery(PayDO.class)
                .eq(PayDO::getOrderSn, requestParam.getOrderSn());
        java.util.List<PayDO> payDOList = payMapper.selectList(queryWrapper);
        if (CollUtil.isEmpty(payDOList)) {
            log.error("支付单不存在，orderRequestId：{}", requestParam.getOrderRequestId());
            throw new ServiceException("支付单不存在");
        }
        PayDO payDO = payDOList.get(0);
        // ② [填充支付结果] 将支付宝回调信息写入实体
        payDO.setTradeNo(requestParam.getTradeNo());         // 支付宝交易号
        payDO.setStatus(requestParam.getStatus());           // 更新支付状态
        payDO.setPayAmount(requestParam.getPayAmount());      // 实际付款金额
        payDO.setGmtPayment(requestParam.getGmtPayment());    // 付款时间
        // ③ [更新数据库] UPDATE t_pay SET trade_no=?, status=?, pay_amount=?, gmt_payment=? WHERE order_sn=?
        LambdaUpdateWrapper<PayDO> updateWrapper = Wrappers.lambdaUpdate(PayDO.class)
                .eq(PayDO::getOrderSn, requestParam.getOrderSn());
        int result = payMapper.update(payDO, updateWrapper);
        if (result <= 0) {
            log.error("修改支付单支付结果失败，支付单信息：{}", JSON.toJSONString(payDO));
            throw new ServiceException("修改支付单支付结果失败");
        }
        // ④ [条件发MQ] 只有当交易状态是TRADE_SUCCESS(支付成功)时才通知order-service
        // 如果是其他状态（如TRADE_CLOSED交易关闭），不发送消息
        if (Objects.equals(requestParam.getStatus(), TradeStatusEnum.TRADE_SUCCESS.tradeCode())) {
            // BeanUtil.convert 将PayDO转为PayResultCallbackOrderEvent事件对象
            // 然后通过RocketMQ发送，order-service消费后修改订单状态为"已支付"
            payResultCallbackOrderSendProduce.sendMessage(BeanUtil.convert(payDO, PayResultCallbackOrderEvent.class));
        }
    }

    /**
     * 按订单号查询支付单（前端轮询用）
     * 用户跳转支付宝后，前端每隔1秒调用此接口查询支付是否完成
     * 
     * @param orderSn 订单号
     * @return 支付单信息（tradeNo、status、totalAmount等），不存在返回null
     */
    @Override
    public PayInfoRespDTO getPayInfoByOrderSn(String orderSn) {
        LambdaQueryWrapper<PayDO> queryWrapper = Wrappers.lambdaQuery(PayDO.class)
                .eq(PayDO::getOrderSn, orderSn);
        java.util.List<PayDO> payDOList = payMapper.selectList(queryWrapper);
        if (CollUtil.isEmpty(payDOList)) {
            return null;
        }
        return BeanUtil.convert(payDOList.get(0), PayInfoRespDTO.class);
    }

    /**
     * 按支付流水号查询支付单
     * 通过pay_sn反查支付记录，通常用于对账场景
     */
    @Override
    public PayInfoRespDTO getPayInfoByPaySn(String paySn) {
        LambdaQueryWrapper<PayDO> queryWrapper = Wrappers.lambdaQuery(PayDO.class)
                .eq(PayDO::getPaySn, paySn);
        java.util.List<PayDO> payDOList = payMapper.selectList(queryWrapper);
        if (CollUtil.isEmpty(payDOList)) {
            return null;
        }
        return BeanUtil.convert(payDOList.get(0), PayInfoRespDTO.class);
    }

    @Override
    public RefundRespDTO commonRefund(RefundReqDTO requestParam) {
        LambdaQueryWrapper<PayDO> queryWrapper = Wrappers.lambdaQuery(PayDO.class)
                .eq(PayDO::getOrderSn, requestParam.getOrderSn());
        java.util.List<PayDO> payDOList = payMapper.selectList(queryWrapper);
        if (CollUtil.isEmpty(payDOList)) {
            log.error("支付单不存在，orderSn：{}", requestParam.getOrderSn());
            throw new ServiceException("支付单不存在");
        }
        PayDO payDO = payDOList.get(0);
        /**
         * {@link AliRefundNativeHandler}
         */
        // 策略模式：通过策略模式封装退款渠道和退款场景，用户退款时动态选择对应的退款组件
        RefundCommand refundCommand = BeanUtil.convert(payDO, RefundCommand.class);
        RefundRequest refundRequest = RefundRequestConvert.command2RefundRequest(refundCommand);
        RefundResponse result = abstractStrategyChoose.chooseAndExecuteResp(refundRequest.buildMark(), refundRequest);
        payDO.setStatus(result.getStatus());
        LambdaUpdateWrapper<PayDO> updateWrapper = Wrappers.lambdaUpdate(PayDO.class)
                .eq(PayDO::getOrderSn, requestParam.getOrderSn());
        int updateResult = payMapper.update(payDO, updateWrapper);
        if (updateResult <= 0) {
            log.error("修改支付单退款结果失败，支付单信息：{}", JSON.toJSONString(payDO));
            throw new ServiceException("修改支付单退款结果失败");
        }
        return null;
    }
}