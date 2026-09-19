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

package com.java12306.framework.starter.idempotent.core;

import com.java12306.framework.starter.bases.ApplicationContextHolder;
import com.java12306.framework.starter.idempotent.core.param.IdempotentParamService;
import com.java12306.framework.starter.idempotent.core.spel.IdempotentSpELByMQExecuteHandler;
import com.java12306.framework.starter.idempotent.core.spel.IdempotentSpELByRestAPIExecuteHandler;
import com.java12306.framework.starter.idempotent.core.token.IdempotentTokenService;
import com.java12306.framework.starter.idempotent.enums.IdempotentSceneEnum;
import com.java12306.framework.starter.idempotent.enums.IdempotentTypeEnum;

/**
 * 幂等执行处理器工厂 —— 根据 scene × type 组合路由到具体实现（策略模式）
 * <p>
 * 路由矩阵：
 * <pre>
 *   scene \ type    │ PARAM              │ TOKEN              │ SPEL
 *   ────────────────┼────────────────────┼────────────────────┼──────────────────────────────────
 *   RESTAPI          │ IdempotentParam    │ IdempotentToken    │ IdempotentSpELByRestAPI
 *                    │ Service            │ Service            │ ExecuteHandler
 *   ────────────────┼────────────────────┼────────────────────┼──────────────────────────────────
 *   MQ               │ × (不支持)          │ × (不支持)          │ IdempotentSpELByMQExecuteHandler
 * </pre>
 * <p>
 * 注意：Handler 实例都是从 Spring 容器里拿的 Bean，不是 new 出来的，
 * 这样 Handler 内部能自动注入 DistributedCache（Redis）等依赖。
 */
public final class IdempotentExecuteHandlerFactory {

    /**
     * 获取幂等执行处理器
     *
     * @param scene 指定幂等验证场景类型
     * @param type  指定幂等处理类型
     * @return 幂等执行处理器
     */
    public static IdempotentExecuteHandler getInstance(IdempotentSceneEnum scene, IdempotentTypeEnum type) {
        IdempotentExecuteHandler result = null;
        switch (scene) {
            case RESTAPI -> {
                switch (type) {
                    // RESTAPI 场景下三种实现都可选，按业务需求挑
                    case PARAM -> result = ApplicationContextHolder.getBean(IdempotentParamService.class);
                    case TOKEN -> result = ApplicationContextHolder.getBean(IdempotentTokenService.class);
                    case SPEL -> result = ApplicationContextHolder.getBean(IdempotentSpELByRestAPIExecuteHandler.class);
                    default -> {
                    }
                }
            }
            // MQ 场景下不管 type 传的是什么，一律走 SpEL 方案
            case MQ -> result = ApplicationContextHolder.getBean(IdempotentSpELByMQExecuteHandler.class);
            default -> {
            }
        }
        return result;
    }
}