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
import com.alipay.api.domain.AlipayTradePagePayModel;
import com.alipay.api.request.AlipayTradePagePayRequest;
import com.alipay.api.response.AlipayTradePagePayResponse;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import com.java12306.payservice.common.enums.PayChannelEnum;
import com.java12306.payservice.common.enums.PayTradeTypeEnum;
import com.java12306.payservice.config.AliPayProperties;
import com.java12306.payservice.dto.base.AliPayRequest;
import com.java12306.payservice.dto.base.PayRequest;
import com.java12306.payservice.dto.base.PayResponse;
import com.java12306.payservice.handler.base.AbstractPayHandler;
import com.java12306.framework.starter.common.toolkit.BeanUtil;
import com.java12306.framework.starter.convention.exception.ServiceException;
import com.java12306.framework.starter.designpattern.strategy.AbstractExecuteStrategy;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;

/**
 * 阿里支付组件 - 支付宝电脑网站支付
 * 
 * ---- 业务流程 ----
 * 1. 构造支付宝SDK配置（应用ID、私钥、网关地址等）
 * 2. 组装支付请求参数（订单号、金额、商品标题）
 * 3. 调用支付宝 pageExecute() 获取支付页面HTML表单
 * 4. 返回HTML给前端，前端自动提交跳转支付宝收银台
 * 
 * ---- 策略标识 ----
 * mark() = "ALI_PAY_NATIVE" → 通过策略模式在运行时动态匹配
 * 重试机制：@Retryable 失败最多重试3次，间隔1s、1.5s、2.25s
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AliPayNativeHandler extends AbstractPayHandler implements AbstractExecuteStrategy<PayRequest, PayResponse> {

    private final AliPayProperties aliPayProperties;

    /**
     * 执行支付宝电脑网站支付
     * 
     * ---- 参数说明 ----
     * @param payRequest 包含AliPayRequest子对象，其中有：
     *   - orderSn:      订单号（用作支付宝out_trade_no）
     *   - totalAmount:  支付金额(元)，如 "298.50"
     *   - subject:      商品标题，如 "12306车票-杭州东→北京南"
     * 
     * ---- 执行步骤 ----
     * ① [构造SDK配置] 从AliPayProperties读取appId/私钥/网关等 → 构建AlipayConfig
     * ② [创建客户端] new DefaultAlipayClient(配置) → 阿里提供的HTTP客户端
     * ③ [组装业务参数] AlipayTradePagePayModel：
     *   - outTradeNo = orderSn（商户唯一订单号）
     *   - totalAmount = 金额(元字符串)
     *   - subject = 商品标题
     *   - productCode = "FAST_INSTANT_TRADE_PAY"（电脑网站支付固定值）
     * ④ [设置回调地址] notifyUrl = natapp隧道地址（支付宝支付完成后POST通知此地址）
     * ⑤ [发起支付] alipayClient.pageExecute() → 返回包含自动提交表单的HTML
     * ⑥ [校验响应] response.isSuccess()=true才算成功
     * ⑦ [清洗HTML] 双引号→单引号，去除换行符（便于前端嵌入JSON返回）
     * 
     * ---- 重试策略 ----
     * @Retryable: 抛出ServiceException时重试，最多3次，间隔1s、1.5s、2.25s（倍增系数1.5）
     * 
     * @return PayResponse 其中body为支付宝支付页面HTML（前端document.write渲染后自动提交）
     * @throws ServiceException 支付宝API调用失败或响应异常时抛出
     */
    @SneakyThrows(value = AlipayApiException.class)
    @Override
    @Retryable(value = ServiceException.class, maxAttempts = 3, backoff = @Backoff(delay = 1000, multiplier = 1.5))
    public PayResponse pay(PayRequest payRequest) {
        // ① [提取支付宝子请求] 从PayRequest接口中获取阿里专属参数
        AliPayRequest aliPayRequest = payRequest.getAliPayRequest();
        // ② [构造支付宝配置] 将application.yaml中的配置转为SDK需要的AlipayConfig对象
        // protocol=https, gatewayHost=openapi-sandbox.dl.alipaydev.com, signType=RSA2
        AlipayConfig alipayConfig = BeanUtil.convert(aliPayProperties, AlipayConfig.class);
        // ③ [创建API客户端] DefaultAlipayClient封装了HTTP连接、签名、序列化等底层逻辑
        AlipayClient alipayClient = new DefaultAlipayClient(alipayConfig);
        // ④ [组装业务模型] 设置支付宝支付页面所需的参数
        AlipayTradePagePayModel model = new AlipayTradePagePayModel();
        model.setOutTradeNo(aliPayRequest.getOrderSn());                          // 商户订单号
        model.setTotalAmount(aliPayRequest.getTotalAmount().toString());          // 金额(元)
        model.setSubject(aliPayRequest.getSubject());                             // 商品标题
        model.setProductCode("FAST_INSTANT_TRADE_PAY");                           // 电脑网站支付固定值
        // ⑤ [创建请求对象并设置回调] notifyUrl是支付完成后支付宝POST通知我方服务器的地址
        AlipayTradePagePayRequest request = new AlipayTradePagePayRequest();
        request.setNotifyUrl(aliPayProperties.getNotifyUrl());
        request.setBizModel(model);
        try {
            // ⑥ [发起支付调用] pageExecute生成支付页面HTML（同步调用支付宝服务器）
            // 返回的HTML中包含一个自动提交的FORM表单，前端直接write后自动跳转到支付宝收银台
            AlipayTradePagePayResponse response = alipayClient.pageExecute(request);
            log.info("发起支付宝支付，订单号：{}，子订单号：{}，订单请求号：{}，订单金额：{} \n调用支付返回：\n\n{}\n",
                    aliPayRequest.getOrderSn(),
                    aliPayRequest.getOutOrderSn(),
                    aliPayRequest.getOrderRequestId(),
                    aliPayRequest.getTotalAmount(),
                    JSONObject.toJSONString(response));
            // ⑦ [校验响应] 检查支付宝返回是否成功（不等于HTTP 200，是业务层面的成功标识）
            if (!response.isSuccess()) {
                throw new ServiceException("调用支付宝发起支付异常");
            }
            // ⑧ [清洗HTML] 双引号→单引号（避免JSON序列化时转义），去除换行（HTTP传输时不换行）
            // response.getBody() 示例: <form name="punchout_form" action="https://openapi-sandbox.dl.alipaydev.com/gateway.do">...</form>
            return new PayResponse(StrUtil.replace(StrUtil.replace(response.getBody(), "\"", "'"), "\n", ""));
        } catch (AlipayApiException ex) {
            throw new ServiceException("调用支付宝支付异常");
        }
    }

    /**
     * 策略标识：返回 "ALI_PAY_NATIVE"
     * 用于AbstractStrategyChoose在运行时根据PayRequest.buildMark()的值，
     * 从Spring容器中匹配对应的策略实现类
     */
    @Override
    public String mark() {
        return StrBuilder.create()
                .append(PayChannelEnum.ALI_PAY.name())
                .append("_")
                .append(PayTradeTypeEnum.NATIVE.name())
                .toString();
    }

    /**
     * 策略执行入口（模板方法调用）
     * AbstractStrategyChoose.chooseAndExecuteResp() 内部调用此方法
     */
    @Override
    public PayResponse executeResp(PayRequest requestParam) {
        return pay(requestParam);
    }
}