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

package com.java12306.payservice.controller;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.date.DateUtil;
import com.java12306.framework.starter.designpattern.strategy.AbstractStrategyChoose;
import lombok.RequiredArgsConstructor;
import com.java12306.payservice.common.enums.PayChannelEnum;
import com.java12306.payservice.convert.PayCallbackRequestConvert;
import com.java12306.payservice.dto.PayCallbackCommand;
import com.java12306.payservice.dto.base.PayCallbackRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 支付结果回调 - 接收支付宝异步通知
 * 
 * ---- 回调链路 ----
 * 支付宝沙箱 → natapp隧道(r343ca99.natappfree.cc) → gateway-service → pay-service:9003
 * → PayCallbackController.callbackAlipay() → 策略模式匹配 → AliPayCallbackHandler
 * → PayService.callbackPay() → 更新支付单 + 发MQ消息
 * 
 * 注意：此接口不需要返回值，支付宝通过HTTP 200判断通知成功
 */
@RestController
@RequiredArgsConstructor
public class PayCallbackController {

    private final AbstractStrategyChoose abstractStrategyChoose;

    /**
     * 支付宝异步回调入口
     * 
     * ---- 触发时机 ----
     * 用户在支付宝完成付款后，支付宝服务器向notifyUrl(即此接口)发送POST请求
     * 回调链路：支付宝沙箱 → natapp隧道内网穿透 → gateway-service → pay-service:9003
     * 
     * ---- 参数说明 ----
     * 支付宝POST过来的表单参数（部分关键字段）：
     *   - out_trade_no:   商户订单号（即orderSn，用于定位我方支付单）
     *   - trade_no:       支付宝交易号（28位唯一凭证号）
     *   - trade_status:   交易状态，如 TRADE_SUCCESS / WAIT_BUYER_PAY / TRADE_CLOSED
     *   - buyer_pay_amount: 买家实际付款金额
     *   - gmt_payment:    交易付款时间（格式：yyyy-MM-dd HH:mm:ss）
     * 
     * ---- 执行步骤 ----
     * ① [Map转Bean] 将支付宝POST的Map参数转为PayCallbackCommand对象
     * ② [设置渠道] 固定指定为ALI_PAY(0)，因为此接口只接收支付宝回调
     * ③ [提取关键字段] out_trade_no → orderRequestId, gmt_payment → 解析为Date
     * ④ [转换请求] PayCallbackRequestConvert.command2PayCallbackRequest()
     *     → 根据channel=ALI_PAY 构建 AliPayCallbackRequest
     * ⑤ [策略分发] buildMark()="ALI_PAY" → 匹配到 AliPayCallbackHandler
     * ⑥ [执行回调] AliPayCallbackHandler.callback() → PayService.callbackPay()
     *     → 更新支付单 + 条件发MQ
     * 
     * ---- 安全注意 ----
     * 生产环境必须验证支付宝回调签名，防止伪造回调请求
     * 
     * @param requestParam 支付宝POST过来的所有表单参数
     */
    @PostMapping("/api/pay-service/callback/alipay")
    public void callbackAlipay(@RequestParam Map<String, Object> requestParam) {
        // ① [Map转Bean] 支付宝POST过来的参数全部是key=value形式，直接映射
        PayCallbackCommand payCallbackCommand = BeanUtil.mapToBean(requestParam, PayCallbackCommand.class, true, CopyOptions.create());
        // ② [固定渠道] 此接口仅服务支付宝，硬编码ALI_PAY
        payCallbackCommand.setChannel(PayChannelEnum.ALI_PAY.getCode());
        // ③ [提取订单号] out_trade_no是在AliPayNativeHandler.pay()中设置的orderSn
        payCallbackCommand.setOrderRequestId(requestParam.get("out_trade_no").toString());
        // ④ [解析付款时间] 支付宝格式"2023-09-18 14:30:25" → DateUtil.parse → java.util.Date
        payCallbackCommand.setGmtPayment(DateUtil.parse(requestParam.get("gmt_payment").toString()));
        // ⑤ [命令转请求] PayCallbackCommand → PayCallbackRequest（接口类型，实际是AliPayCallbackRequest）
        // PayCallbackRequestConvert内部根据channel判断，转成AliPayCallbackRequest并设置orderRequestId
        PayCallbackRequest payCallbackRequest = PayCallbackRequestConvert.command2PayCallbackRequest(payCallbackCommand);
        /**
         * {@link AliPayCallbackHandler}
         */
        // ⑥ [策略分发] buildMark()="ALI_PAY" → AbstractStrategyChoose从Spring容器中找到AliPayCallbackHandler
        abstractStrategyChoose.chooseAndExecute(payCallbackRequest.buildMark(), payCallbackRequest);
    }
}