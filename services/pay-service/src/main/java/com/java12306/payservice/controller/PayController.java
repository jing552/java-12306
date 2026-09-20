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

import lombok.RequiredArgsConstructor;
import com.java12306.payservice.convert.PayRequestConvert;
import com.java12306.payservice.dto.*;
import com.java12306.payservice.dto.base.PayRequest;
import com.java12306.payservice.service.PayService;
import com.java12306.framework.starter.convention.result.Result;
import com.java12306.framework.starter.web.Results;
import org.springframework.web.bind.annotation.*;

/**
 * 支付控制层 - 支付和退款API入口
 * 
 * ---- 核心接口 ----
 * POST /api/pay-service/pay/create        → 创建支付（跳转支付宝收银台）
 * GET  /api/pay-service/pay/query/order-sn → 按订单号查询支付状态（前端轮询）
 * GET  /api/pay-service/pay/query/pay-sn   → 按支付流水号查询支付状态
 * POST /api/pay-service/refund             → 退款（已标记@Deprecated，迁移至RefundController）
 */
@RestController
@RequiredArgsConstructor
public class PayController {

    private final PayService payService;

    /**
     * 创建支付（公共支付接口）
     * 
     * ---- 前端调用流程 ----
     * 用户选座下单 → order-service返回orderSn → 前端携带orderSn调用此接口
     * → 后端调支付宝生成支付页面HTML → 前端拿到HTML后document.write渲染 → 自动跳转支付宝收银台
     * 
     * ---- 参数说明 ----
     * @param requestParam PayCommand包含：
     *   - channel:     支付渠道（目前仅支持0=ALI_PAY）
     *   - tradeType:   支付环境（NATIVE/JSAPI/MWEB/APP）
     *   - orderSn:     订单号（由order-service生成）← 注意是orderSn不是outOrderSn
     *   - outOrderSn:  子订单号（用于幂等防重的Key）
     *   - totalAmount: 支付金额(元)
     *   - subject:     订单标题（如"12306车票-杭州东→北京南"）
     * 
     * ---- 处理步骤 ----
     * ① PayCommand → PayRequest（Convert层根据channel转为具体渠道实现类）
     * ② PayService.commonPay() → 幂等检查 → 策略分发 → 调支付宝 → 存库 → 缓存
     * ③ 返回PayRespDTO（其中body为支付宝支付页面HTML）
     * 
     * @return Result<PayRespDTO> body字段包含支付宝支付页面HTML
     */
    @PostMapping("/api/pay-service/pay/create")
    public Result<PayRespDTO> pay(@RequestBody PayCommand requestParam) {
        // ① [命令转请求] PayCommand(前端DTO) → PayRequest(内部接口)
        // PayRequestConvert根据channel值判断具体类型，目前只有ALI_PAY
        PayRequest payRequest = PayRequestConvert.command2PayRequest(requestParam);
        // ② [委托Service] 执行完整的支付创建流程
        PayRespDTO result = payService.commonPay(payRequest);
        return Results.success(result);
    }

    /**
     * 按订单号查询支付状态（前端轮询）
     * 
     * 用户跳转支付宝后，前端每隔1秒调用此接口检查是否支付完成
     * 当status从WAIT_BUYER_PAY(0)变为TRADE_SUCCESS(20)时，前端关闭支付页面跳转到成功页
     * 
     * @param orderSn 订单号
     * @return 支付单信息，不存在返回null
     */
    @GetMapping("/api/pay-service/pay/query/order-sn")
    public Result<PayInfoRespDTO> getPayInfoByOrderSn(@RequestParam(value = "orderSn") String orderSn) {
        return Results.success(payService.getPayInfoByOrderSn(orderSn));
    }

    /**
     * 跟据支付流水号查询支付单详情
     */
    @GetMapping("/api/pay-service/pay/query/pay-sn")
    public Result<PayInfoRespDTO> getPayInfoByPaySn(@RequestParam(value = "paySn") String paySn) {
        return Results.success(payService.getPayInfoByPaySn(paySn));
    }

    /**
     * 公共退款接口
     * 后续为了方便开发系列退款相关接口，已迁移 {@link RefundController#commonRefund(RefundReqDTO)}
     */
    @Deprecated
    @PostMapping("/api/pay-service/refund")
    public Result<RefundRespDTO> refund(@RequestBody RefundReqDTO requestParam) {
        return Results.success(payService.commonRefund(requestParam));
    }
}