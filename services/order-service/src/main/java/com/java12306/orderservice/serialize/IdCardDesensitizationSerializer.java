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

package com.java12306.orderservice.serialize;

import cn.hutool.core.util.DesensitizedUtil;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;

import java.io.IOException;

/**
 * 身份证号脱敏序列化器 —— Jackson 自定义 JsonSerializer
 * <p>
 * 工作位置：在 Controller 返回响应时生效。
 *         当 Response DTO 中某个字段标注了 @JsonSerialize(using = IdCardDesensitizationSerializer.class)，
 *         Jackson 序列化这个字段时就会调用本类，把真实身份证号转成脱敏格式再返回给前端。
 * <p>
 * 脱敏规则：保留前 4 位 + 后 4 位，中间用 * 号填充（Hutool DesensitizedUtil.idCardNum(idCard, 4, 4)）
 * <p>
 * 示例：110101199001011234 → 1101**********1234
 * <p>
 * 为什么要做脱敏？
 *   t_order_item 表里身份证是 AES 加密存储的（见 shardingsphere-config.yaml 的 ENCRYPT 规则），
 *   但查询返回时 ShardingSphere 会自动解密成明文。如果直接把明文身份证返回给前端，
 *   存在数据泄露风险，所以在序列化输出时做一层脱敏。
 */
public class IdCardDesensitizationSerializer extends JsonSerializer<String> {

    @Override
    public void serialize(String idCard, JsonGenerator jsonGenerator, SerializerProvider serializerProvider) throws IOException {
        // DesensitizedUtil.idCardNum(idCard, 4, 4) —— 前4位、后4位、中间全打 *
        String phoneDesensitization = DesensitizedUtil.idCardNum(idCard, 4, 4);
        jsonGenerator.writeString(phoneDesensitization);
    }
}