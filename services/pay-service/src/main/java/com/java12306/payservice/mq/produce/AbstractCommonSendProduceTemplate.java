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

package com.java12306.payservice.mq.produce;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.messaging.Message;

/**
 * RocketMQ抽象公共发送消息组件 - 模板方法模式
 * 
 * 所有消息生产者继承此类，实现：
 * - buildBaseSendExtendParam(): 构建Topic/Tag/Keys等路由参数
 * - buildMessage(): 构建MessageWrapper包装的消息体
 * 
 * sendMessage()统一处理消息发送、日志记录和异常处理
 */
@Slf4j
@RequiredArgsConstructor
public abstract class AbstractCommonSendProduceTemplate<T> {

    private final RocketMQTemplate rocketMQTemplate;

    /**
     * 构建消息发送基础扩展参数
     * 子类实现：返回具体Topic、Tag、Keys、timeout等
     */
    protected abstract BaseSendExtendDTO buildBaseSendExtendParam(T messageSendEvent);

    /**
     * 构建消息体
     * 子类实现：将event对象包装为MessageWrapper → Spring Message
     */
    protected abstract Message<?> buildMessage(T messageSendEvent, BaseSendExtendDTO requestParam);

    /**
     * 消息事件通用发送（模板方法核心）
     * 
     * ---- 执行步骤 ----
     * ① [构建扩展参数] 调用子类实现的buildBaseSendExtendParam()，获取Topic/Tag/Keys等路由信息
     * ② [组装目标] 拼接 destination = "topic:tag"
     *   - 如果tag为空，只发topic（订阅所有tag的消费者都能收到）
     *   - 如果tag不为空，只有订阅了该tag的消费者才能收到
     * ③ [构建消息体] 调用子类实现的buildMessage()，返回MessageWrapper包装的Spring Message
     * ④ [同步发送] rocketMQTemplate.syncSend(destination, message, timeout)
     *   - 同步等待Broker确认，保证消息可靠投递
     *   - timeout来自BaseSendExtendDTO.sentTimeout配置
     * ⑤ [日志记录] 成功：记录SendStatus、MsgId、Keys
     * ⑥ [异常处理] 失败：记录完整消息体日志，重新抛出异常（由上层@Transactional决定回滚）
     * 
     * ---- 为什么要用模板方法 ----
     * 不同消息（支付结果/退款结果）只有Topic/Tag和消息体不同，
     * 发送逻辑完全一致：构建destination → syncSend → 日志。
     * 父类定义骨架，子类只需实现两个抽象方法，避免重复代码。
     * 
     * @param messageSendEvent 消息发送事件（PayResultCallbackOrderEvent 或 RefundResultCallbackOrderEvent）
     * @return RocketMQ SendResult（包含sendStatus、msgId等）
     */
    public SendResult sendMessage(T messageSendEvent) {
        // ① [构建扩展参数] 由子类返回：topic、tag、keys（消息键=orderSn，用于顺序消息）、timeout
        BaseSendExtendDTO baseSendExtendDTO = buildBaseSendExtendParam(messageSendEvent);
        SendResult sendResult;
        try {
            // ② [组装destination] 格式为 "topic:tag"，如 "java12306_pay-service_topic:pay_service_callback_pay_result_tag"
            // 消费者订阅时也是 "topic:tag" 格式，精确匹配
            StringBuilder destinationBuilder = StrUtil.builder().append(baseSendExtendDTO.getTopic());
            if (StrUtil.isNotBlank(baseSendExtendDTO.getTag())) {
                destinationBuilder.append(":").append(baseSendExtendDTO.getTag());
            }
            // ③ [同步发送] 发送并等待Broker确认，保证消息不丢失
            // - destination: rocketMQ topic和tag
            // - buildMessage(): Spring Message对象（含MessageWrapper payload + headers）
            // - sentTimeout: 发送超时时间（毫秒）
            sendResult = rocketMQTemplate.syncSend(
                destinationBuilder.toString(), 
                buildMessage(messageSendEvent, baseSendExtendDTO), 
                baseSendExtendDTO.getSentTimeout()
            );
            // ④ [成功日志] 记录发送状态、消息ID（Broker生成）、消息键（用于追踪）
            log.info("[{}] 消息发送结果：{}，消息ID：{}，消息Keys：{}", 
                baseSendExtendDTO.getEventName(), sendResult.getSendStatus(), sendResult.getMsgId(), baseSendExtendDTO.getKeys());
        } catch (Throwable ex) {
            // ⑤ [失败日志] 记录完整消息体，便于排查问题
            // 重新抛出异常，由上层@Transactional注解触发事务回滚
            log.error("[{}] 消息发送失败，消息体：{}", baseSendExtendDTO.getEventName(), JSON.toJSONString(messageSendEvent), ex);
            throw ex;
        }
        return sendResult;
    }
}