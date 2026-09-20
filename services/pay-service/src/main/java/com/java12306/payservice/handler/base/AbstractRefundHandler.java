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

import com.java12306.payservice.dto.base.RefundRequest;
import com.java12306.payservice.dto.base.RefundResponse;

/**
 * 抽象退款组件 - 策略模式基类
 * 所有退款渠道必须继承此类实现refund()方法
 * 处理用户退票/取消订单后的金额退回
 */
public abstract class AbstractRefundHandler {

    /**
     * 支付退款接口
     * 调用第三方支付平台退款API，将金额退回用户账户
     *
     * @param payRequest 退款请求参数（包含原交易号、退款金额、退款原因等）
     * @return 退款响应参数（包含退款流水号、退款状态等）
     */
    public abstract RefundResponse refund(RefundRequest payRequest);
}