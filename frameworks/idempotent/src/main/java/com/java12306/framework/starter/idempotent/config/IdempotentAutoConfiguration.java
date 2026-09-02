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

package com.java12306.framework.starter.idempotent.config;

import com.java12306.framework.starter.cache.DistributedCache;
import com.java12306.framework.starter.idempotent.core.IdempotentAspect;
import com.java12306.framework.starter.idempotent.core.param.IdempotentParamExecuteHandler;
import com.java12306.framework.starter.idempotent.core.param.IdempotentParamService;
import com.java12306.framework.starter.idempotent.core.spel.IdempotentSpELByMQExecuteHandler;
import com.java12306.framework.starter.idempotent.core.spel.IdempotentSpELByRestAPIExecuteHandler;
import com.java12306.framework.starter.idempotent.core.token.IdempotentTokenExecuteHandler;
import com.java12306.framework.starter.idempotent.core.token.IdempotentTokenService;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * 幂等自动装配
 */
@AutoConfiguration
@EnableConfigurationProperties(IdempotentProperties.class)
public class IdempotentAutoConfiguration {

    /**
     * 幂等注解 AOP 拦截器
     */
    @Bean
    public IdempotentAspect idempotentAspect() {
        return new IdempotentAspect();
    }

    /**
     * 基于 Token 验证请求幂等性，返回接口类型以便工厂通过 IdempotentTokenService.class 获取
     */
    @Bean
    public IdempotentTokenService idempotentTokenService(DistributedCache distributedCache,
                                                          IdempotentProperties idempotentProperties) {
        return new IdempotentTokenExecuteHandler(distributedCache, idempotentProperties);
    }

    /**
     * 基于方法参数验证请求幂等性，返回接口类型以便工厂通过 IdempotentParamService.class 获取
     */
    @Bean
    public IdempotentParamService idempotentParamService(RedissonClient redissonClient) {
        return new IdempotentParamExecuteHandler(redissonClient);
    }

    /**
     * 基于 SpEL 方法验证请求幂等性，适用于 RestAPI 场景
     */
    @Bean
    public IdempotentSpELByRestAPIExecuteHandler idempotentSpELByRestAPIExecuteHandler(RedissonClient redissonClient) {
        return new IdempotentSpELByRestAPIExecuteHandler(redissonClient);
    }

    /**
     * 基于 SpEL 方法验证请求幂等性，适用于 MQ 场景
     */
    @Bean
    public IdempotentSpELByMQExecuteHandler idempotentSpELByMQExecuteHandler(DistributedCache distributedCache) {
        return new IdempotentSpELByMQExecuteHandler(distributedCache);
    }
}