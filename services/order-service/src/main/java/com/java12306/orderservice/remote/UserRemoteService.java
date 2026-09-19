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

package com.java12306.orderservice.remote;

import jakarta.validation.constraints.NotEmpty;
import com.java12306.orderservice.remote.dto.UserQueryActualRespDTO;
import com.java12306.framework.starter.convention.result.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 用户远程服务调用 —— 通过 OpenFeign 跨服务调用 user-service
 * <p>
 * @FeignClient 注解的两个关键配置：
 * <pre>
 *   value = "java12306-user${unique-name:}-service"
 *     → 目标服务名，带 ${unique-name:} 占位符实现多环境隔离
 *     → 运行时会被解析为类似 "java12306-user-dev-service" 或 "java12306-user-service"
 *     → Feign 会自动从 Nacos 注册中心发现这个服务的实例地址
 *
 *   url = "${aggregation.remote-url:}"
 *     → 可选的硬编码地址（用于本地调试时直连某个实例）
 *     → 如果配置了 url，Feign 就不会走 Nacos 注册中心发现，而是直接请求这个 url
 * </pre>
 * <p>
 * order-service 在创建订单时需要调用 user-service 来校验用户身份、获取乘车人信息，
 * 这个接口就是跨服务通信的入口。
 */
@FeignClient(value = "java12306-user${unique-name:}-service", url = "${aggregation.remote-url:}")
public interface UserRemoteService {

    /**
     * 根据乘车人 ID 集合查询乘车人列表
     * <p>
     * 注意：所有 Feign 接口返回值都用 Result<T> 包装（框架层 convention 统一返回体）
     * Controller 里返回 Result，Feign 客户端也接收 Result，保证了跨服务的数据格式一致。
     *
     * @param username 用户名
     * @return 乘车人信息（含证件号、手机号等，会被脱敏）
     */
    @GetMapping("/api/user-service/actual/query")
    Result<UserQueryActualRespDTO> queryActualUserByUsername(@RequestParam("username") @NotEmpty String username);
}