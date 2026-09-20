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

package com.java12306.payservice.handler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.java12306.payservice.common.enums.PayChannelEnum;
import com.java12306.payservice.common.enums.TradeStatusEnum;
import com.java12306.payservice.dto.PayCallbackReqDTO;
import com.java12306.payservice.dto.base.AliPayCallbackRequest;
import com.java12306.payservice.dto.base.PayCallbackRequest;
import com.java12306.payservice.handler.base.AbstractPayCallbackHandler;
import com.java12306.payservice.service.PayService;
import com.java12306.framework.starter.designpattern.strategy.AbstractExecuteStrategy;
import org.springframework.stereotype.Service;

/**
 * 阿里支付回调组件 - 处理支付宝异步通知
 * 
 * ---- 业务流程 ----
 * 1. 收到支付宝POST回调（交易状态、买家付款金额、交易号、付款时间）
 * 2. 将支付宝原始状态码映射为系统内部状态码
 * 3. 调用 PayService.callbackPay() 更新支付单状态
 * 4. callbackPay内部判断：交易成功 → 发送MQ消息通知order-service修改订单状态
 * 
 * ---- 策略标识 ----
 * mark() = "ALI_PAY" → 通过策略模式匹配支付宝回调
 */
@Slf4j
@Service
@RequiredArgsConstructor
public final class AliPayCallbackHandler extends AbstractPayCallbackHandler implements AbstractExecuteStrategy<PayCallbackRequest, Void> {

    private final PayService payService;

    /**
     * 处理支付宝异步回调
     * 
     * ---- 触发时机 ----
     * 用户在支付宝收银台完成付款后，支付宝服务器向notifyUrl发送POST请求
     * 注意：这是服务器到服务器的回调，不是浏览器端的回调
     * 
     * ---- 参数说明 ----
     * @param payCallbackRequest 支付宝回调原始数据，AliPayCallbackRequest包含：
     *   - tradeStatus:    支付宝交易状态，如 "TRADE_SUCCESS"→系统映射为 TradeStatusEnum.tradeCode()
     *   - buyerPayAmount: 买家实际付款金额（元字符串→PayCallbackReqDTO中转为BigDecimal）
     *   - tradeNo:        支付宝交易号（28位唯一号，如 "2023091822001412341234567890"）
     *   - gmtPayment:     交易付款时间
     *   - orderRequestId: 原始商户订单号out_trade_no（即orderSn），用于关联支付单
     * 
     * ---- 执行步骤 ----
     * ① [提取支付宝数据] 从PayCallbackRequest中获取AliPayCallbackRequest子对象
     * ② [状态码映射] TradeStatusEnum.queryActualTradeStatusCode()将支付宝状态转内部码
     *   - "TRADE_SUCCESS" → 20（交易支付成功）
     *   - "TRADE_CLOSED"  → 10（未付款交易超时关闭）
     *   - "WAIT_BUYER_PAY"→ 0（交易创建等待买家付款）
     * ③ [构建DTO] PayCallbackReqDTO → 传递给PayService
     * ④ [委托处理] 调用payService.callbackPay()执行数据库更新和MQ发送
     */
    @Override
    public void callback(PayCallbackRequest payCallbackRequest) {
        // ① [提取支付宝子请求] 获取支付宝回调专属数据
        AliPayCallbackRequest aliPayCallBackRequest = payCallbackRequest.getAliPayCallBackRequest();
        // ② [构建回调DTO] 数据组装 + 状态码映射
        PayCallbackReqDTO payCallbackRequestParam = PayCallbackReqDTO.builder()
                // ③ [状态映射] 支付宝状态字符串 → 系统内部状态码
                // 如 "TRADE_SUCCESS" → TradeStatusEnum.TRADE_SUCCESS.tradeCode()=20
                .status(TradeStatusEnum.queryActualTradeStatusCode(aliPayCallBackRequest.getTradeStatus()))
                // ④ [付款金额] BigDecimal，支付宝返回元，后续在PayServiceImpl中直接使用
                .payAmount(aliPayCallBackRequest.getBuyerPayAmount())
                // ⑤ [交易号] 支付宝生成的28位唯一交易凭证号
                .tradeNo(aliPayCallBackRequest.getTradeNo())
                // ⑥ [付款时间] Date类型，用户实际完成支付的时间
                .gmtPayment(aliPayCallBackRequest.getGmtPayment())
                // ⑦ [订单号] out_trade_no，即下单时传入的orderSn，用于关联我方支付单
                .orderSn(aliPayCallBackRequest.getOrderRequestId())
                .build();
        // ⑧ [委托PayService] 数据库更新 + 条件发MQ（交易成功才发）
        payService.callbackPay(payCallbackRequestParam);
    }

    @Override
    public String mark() {
        return PayChannelEnum.ALI_PAY.name();
    }

    public void execute(PayCallbackRequest requestParam) {
        callback(requestParam);
    }
}