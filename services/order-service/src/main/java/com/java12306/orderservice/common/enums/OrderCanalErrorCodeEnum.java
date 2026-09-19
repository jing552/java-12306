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

package com.java12306.orderservice.common.enums;

import lombok.AllArgsConstructor;
import com.java12306.framework.starter.convention.errorcode.IErrorCode;

/**
 * 订单取消错误码枚举
 */
@AllArgsConstructor
public enum OrderCanalErrorCodeEnum implements IErrorCode {

    // 取消订单时查不到该订单记录
    ORDER_CANAL_UNKNOWN_ERROR("B006001", "订单不存在，请检查相关订单记录"),

    // 只有"待支付"状态的订单才能被取消/关闭，其他状态（已支付/已退款等）不允许
    ORDER_CANAL_STATUS_ERROR("B006002", "订单状态不正确，请检查相关订单记录"),

    // 执行数据库更新时受影响行数 <= 0，说明取消操作未生效
    ORDER_CANAL_ERROR("B006003", "订单取消失败，请稍后再试"),

    // Redisson 分布式锁获取失败，说明有其他请求正在取消同一订单（并发重复操作）
    ORDER_CANAL_REPETITION_ERROR("B006004", "订单重复取消，请稍后再试"),

    // 支付/退款回调时，主订单状态更新失败
    ORDER_STATUS_REVERSAL_ERROR("B006005", "订单状态反转失败，请稍后再试"),

    ORDER_DELETE_ERROR("B006006", "订单状态反转失败，请稍后再试"),

    // 支付/退款回调时，子订单状态更新失败
    ORDER_ITEM_STATUS_REVERSAL_ERROR("B006007", "子订单状态反转失败，请稍后再试");

    /**
     * 错误码
     */
    private final String code;

    /**
     * 错误提示消息
     */
    private final String message;

    @Override
    public String code() {
        return code;
    }

    @Override
    public String message() {
        return message;
    }
}