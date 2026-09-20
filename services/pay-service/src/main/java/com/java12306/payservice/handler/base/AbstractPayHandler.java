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

package com.java12306.payservice.handler.base;

import com.java12306.payservice.dto.base.PayRequest;
import com.java12306.payservice.dto.base.PayResponse;

/**
 * 抽象支付组件 - 策略模式基类
 * 所有支付渠道（支付宝、微信等）必须继承此类实现pay()方法
 * 配合AbstractStrategyChoose实现运行时动态选择支付渠道
 */
public abstract class AbstractPayHandler {

    /**
     * 支付抽象接口
     * 发起第三方支付请求，返回支付页面HTML/跳转URL
     *
     * @param payRequest 支付请求参数（包含订单号、金额、渠道等）
     * @return 支付响应参数（包含支付跳转页面或二维码链接）
     */
    public abstract PayResponse pay(PayRequest payRequest);
}