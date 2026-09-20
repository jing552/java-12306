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

import com.java12306.payservice.dto.base.PayCallbackRequest;

/**
 * 抽象支付回调组件 - 策略模式基类
 * 所有支付渠道的回调处理器必须继承此类实现callback()方法
 * 支付宝/微信支付完成后通知我方服务器时触发
 */
public abstract class AbstractPayCallbackHandler {

    /**
     * 支付回调抽象接口
     * 处理第三方支付平台异步通知，更新支付状态并触发后续业务（如修改订单状态）
     *
     * @param payCallbackRequest 支付回调请求参数（包含交易号、支付金额、支付时间等）
     */
    public abstract void callback(PayCallbackRequest payCallbackRequest);
}