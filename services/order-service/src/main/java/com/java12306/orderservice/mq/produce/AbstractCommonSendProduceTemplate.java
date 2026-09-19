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

package com.java12306.orderservice.mq.produce;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.messaging.Message;

import java.util.Optional;

/**
 * RocketMQ 抽象公共发送消息组件
 * <p>
 * 使用【模板方法模式】封装消息发送的通用流程，子类只需实现两个抽象方法即可发送各种不同的消息。
 * <p>
 * 发送流程（模板骨架）：
 * <pre>
 *   sendMessage(T event)
 *     ├── 1. 调用抽象方法 buildBaseSendExtendParam()    → 子类构建 Topic/Tag/延时级别/超时等参数
 *     ├── 2. 调用抽象方法 buildMessage()                → 子类构建具体消息体（含 Keys、Headers）
 *     ├── 3. 拼装 destination（Topic:Tag）
 *     ├── 4. 调用 rocketMQTemplate.syncSend() 同步发送
 *     └── 5. 打印日志 / 异常处理
 * </pre>
 * <p>
 * 这样做的好处：所有 Producer 的发送逻辑完全复用，子类只关心"发什么"和"发到哪里"。
 */
@Slf4j
@RequiredArgsConstructor
public abstract class AbstractCommonSendProduceTemplate<T> {

    /** RocketMQ 发送模板，由子类构造注入 */
    private final RocketMQTemplate rocketMQTemplate;

    /**
     * 构建消息发送事件基础扩充属性实体
     * <p>
     * 子类必须实现：指定 Topic、Tag、Keys、延时级别、超时时间等
     *
     * @param messageSendEvent 消息发送事件（业务自定义的事件 POJO）
     * @return 扩充属性实体
     */
    protected abstract BaseSendExtendDTO buildBaseSendExtendParam(T messageSendEvent);

    /**
     * 构建消息基本参数，请求头、Keys...
     * <p>
     * 子类必须实现：把业务事件包装成 Spring Message 格式（含 Header 元数据）
     *
     * @param messageSendEvent 消息发送事件
     * @param requestParam     扩充属性实体（包含 Topic/Tag 等）
     * @return 消息基本参数
     */
    protected abstract Message<?> buildMessage(T messageSendEvent, BaseSendExtendDTO requestParam);

    /**
     * 消息事件通用发送
     * <p>
     * 对外暴露的统一发送入口，内部走模板方法流程
     *
     * @param messageSendEvent 消息发送事件
     * @return 消息发送返回结果
     */
    public SendResult sendMessage(T messageSendEvent) {
        // ===== 步骤1：子类构建发送参数 =====
        BaseSendExtendDTO baseSendExtendDTO = buildBaseSendExtendParam(messageSendEvent);
        SendResult sendResult;
        try {
            // ===== 步骤2：拼装 Destination，格式为 "Topic:Tag"（Tag 可选）=====
            StringBuilder destinationBuilder = StrUtil.builder().append(baseSendExtendDTO.getTopic());
            if (StrUtil.isNotBlank(baseSendExtendDTO.getTag())) {
                destinationBuilder.append(":").append(baseSendExtendDTO.getTag());
            }

            // ===== 步骤3：调用 RocketMQTemplate 同步发送 =====
            // syncSend 的第 4 个参数是延时级别，0 表示不延时；其他值对应 RocketMQ 延时等级
            sendResult = rocketMQTemplate.syncSend(
                    destinationBuilder.toString(),
                    buildMessage(messageSendEvent, baseSendExtendDTO),
                    baseSendExtendDTO.getSentTimeout(),
                    Optional.ofNullable(baseSendExtendDTO.getDelayLevel()).orElse(0)
            );
            log.info("[{}] 消息发送结果：{}，消息ID：{}，消息Keys：{}", baseSendExtendDTO.getEventName(), sendResult.getSendStatus(), sendResult.getMsgId(), baseSendExtendDTO.getKeys());
        } catch (Throwable ex) {
            log.error("[{}] 消息发送失败，消息体：{}", baseSendExtendDTO.getEventName(), JSON.toJSONString(messageSendEvent), ex);
            throw ex;
        }
        return sendResult;
    }
}