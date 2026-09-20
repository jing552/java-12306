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

import cn.hutool.core.text.StrBuilder;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSONObject;
import com.alipay.api.AlipayApiException;
import com.alipay.api.AlipayClient;
import com.alipay.api.AlipayConfig;
import com.alipay.api.DefaultAlipayClient;
import com.alipay.api.domain.AlipayTradeRefundModel;
import com.alipay.api.request.AlipayTradeRefundRequest;
import com.alipay.api.response.AlipayTradeRefundResponse;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import com.java12306.payservice.common.enums.PayChannelEnum;
import com.java12306.payservice.common.enums.PayTradeTypeEnum;
import com.java12306.payservice.common.enums.TradeStatusEnum;
import com.java12306.payservice.config.AliPayProperties;
import com.java12306.payservice.dto.base.AliRefundRequest;
import com.java12306.payservice.dto.base.RefundRequest;
import com.java12306.payservice.dto.base.RefundResponse;
import com.java12306.payservice.handler.base.AbstractRefundHandler;
import com.java12306.framework.starter.common.toolkit.BeanUtil;
import com.java12306.framework.starter.convention.exception.ServiceException;
import com.java12306.framework.starter.designpattern.strategy.AbstractExecuteStrategy;
import com.java12306.framework.starter.distributedid.toolkit.SnowflakeIdUtil;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/**
 * 阿里支付退款组件 - 支付宝退款
 * 
 * ---- 业务流程 ----
 * 1. 构造支付宝退款请求参数（原交易号、退款金额、退款请求号）
 * 2. 退款金额从分转换为元（数据库存分为单位，支付宝接收元）
 * 3. 调用支付宝 execute() 执行退款
 * 4. 校验退款响应：响应码="10000"（成功）且 fundChange="Y"（资金变动）才算退款成功
 * 
 * ---- 策略标识 ----
 * mark() = "ALI_PAY_NATIVE_{TRADE_CLOSED状态码}"
 * 重试机制：@Retryable 失败最多重试3次
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AliRefundNativeHandler extends AbstractRefundHandler implements AbstractExecuteStrategy<RefundRequest, RefundResponse> {

    private final AliPayProperties aliPayProperties;

    private final static String SUCCESS_CODE = "10000";

    private final static String FUND_CHANGE = "Y";

    /**
     * 执行支付宝退款
     * 
     * ---- 参数说明 ----
     * @param payRequest 退款请求，AliRefundRequest包含：
     *   - orderSn:      原商户订单号（退款时不需要重新生成，直接用原来的）
     *   - tradeNo:      支付宝交易号（28位，支付回调时存入的）
     *   - payAmount:    退款金额(分)，如29850表示298.50元
     * 
     * ---- 执行步骤 ----
     * ① [构造SDK配置] 同支付，从AliPayProperties读取配置构建AlipayConfig
     * ② [组装退款模型] AlipayTradeRefundModel：
     *   - outTradeNo = orderSn（原商户订单号，用于定位原交易）
     *   - tradeNo = 支付宝交易号（支付宝生成，定位更精确）
     *   - refundAmount = 退款金额(元)（注意：这里是元，需要从分÷100转换）
     *   - outRequestNo = 雪花算法生成（退款请求号，保证退款幂等）
     * ③ [创建客户端] new DefaultAlipayClient(配置)
     * ④ [发起退款] alipayClient.execute() → 同步调用支付宝退款API
     * ⑤ [校验结果] 两个条件同时满足：
     *   - response.getCode() == "10000"（接口调用成功）
     *   - response.getFundChange() == "Y"（资金实际发生了变动）
     * ⑥ [返回结果] 退款成功后状态=TRADE_CLOSED(10)，tradeNo为退款流水号
     * 
     * ---- 金额转换 ----
     * 数据库存分为单位(payAmount=29850)，支付宝接收元(refundAmount="298.50")
     * 转换：29850 ÷ 100 = 298.50
     * 
     * ---- 重试策略 ----
     * @Retryable: 抛出ServiceException时重试，最多3次，间隔1s、1.5s、2.25s
     * 
     * @return RefundResponse(tradeClosed状态码, 退款交易号)
     * @throws ServiceException 退款失败时抛出
     */
    @Retryable(value = {ServiceException.class}, maxAttempts = 3, backoff = @Backoff(delay = 1000, multiplier = 1.5))
    @SneakyThrows(value = AlipayApiException.class)
    @Override
    public RefundResponse refund(RefundRequest payRequest) {
        // ① [提取支付宝退款子请求]
        AliRefundRequest aliRefundRequest = payRequest.getAliRefundRequest();
        // ② [构造支付宝配置] protocol=https, gatewayHost=openapi-sandbox.dl.alipaydev.com, signType=RSA2
        AlipayConfig alipayConfig = BeanUtil.convert(aliPayProperties, AlipayConfig.class);
        AlipayClient alipayClient = new DefaultAlipayClient(alipayConfig);
        // ③ [组装退款模型]
        AlipayTradeRefundModel model = new AlipayTradeRefundModel();
        model.setOutTradeNo(aliRefundRequest.getOrderSn());              // 原商户订单号
        model.setTradeNo(aliRefundRequest.getTradeNo());                 // 支付宝交易号
        // ④ [金额转换] 分→元：
        // payAmount=29850(分) ÷ 100 = 298.50(元)
        BigDecimal payAmount = aliRefundRequest.getPayAmount();
        BigDecimal refundAmount = payAmount.divide(new BigDecimal(100));
        model.setRefundAmount(refundAmount.toString());
        // ⑤ [退款请求号] 使用雪花算法生成唯一ID，保证退款幂等
        // 支付宝通过此号判断是否是重复退款请求
        model.setOutRequestNo(SnowflakeIdUtil.nextIdStr());
        AlipayTradeRefundRequest request = new AlipayTradeRefundRequest();
        request.setBizModel(model);
        try {
            // ⑥ [发起退款调用] execute()同步调用支付宝退款接口
            AlipayTradeRefundResponse response = alipayClient.execute(request);
            String responseJson = JSONObject.toJSONString(response);
            log.info("发起支付宝退款，订单号：{}，交易凭证号：{}，退款金额：{} \n调用退款响应：\n\n{}\n",
                    aliRefundRequest.getOrderSn(),
                    aliRefundRequest.getTradeNo(),
                    aliRefundRequest.getPayAmount(),
                    responseJson);
            // ⑦ [双重校验] 必须同时满足：
            // - code="10000": 支付宝接口调用成功
            // - fundChange="Y": 资金实际发生变动（防止重复退款）
            if (!StrUtil.equals(SUCCESS_CODE, response.getCode()) || !StrUtil.equals(FUND_CHANGE, response.getFundChange())) {
                throw new ServiceException("退款失败");
            }
            // ⑧ [返回] status=TRADE_CLOSED(10)表示原交易已关闭，tradeNo为退款流水号
            return new RefundResponse(TradeStatusEnum.TRADE_CLOSED.tradeCode(), response.getTradeNo());
        } catch (AlipayApiException e) {
            throw new ServiceException("调用支付宝退款异常");
        }
    }

    @Override
    public String mark() {
        return StrBuilder.create()
                .append(PayChannelEnum.ALI_PAY.name())
                .append("_")
                .append(PayTradeTypeEnum.NATIVE.name())
                .append("_")
                .append(TradeStatusEnum.TRADE_CLOSED.tradeCode())
                .toString();
    }

    @Override
    public RefundResponse executeResp(RefundRequest requestParam) {
        return refund(requestParam);
    }
}