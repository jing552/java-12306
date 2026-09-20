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

package com.java12306.payservice;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.retry.annotation.EnableRetry;

/**
 * 支付服务应用启动器
 * 职责：支付服务入口，整合支付宝支付、退款、回调等能力
 * ---- 启动链 ----
 * 配置加载 → application.yaml(端口9003) + shardingsphere-config.yaml(分库分表)
 * 服务注册 → Nacos注册中心
 * 数据访问 → MyBatis-Plus + ShardingSphere(2库32表)
 * 远程调用 → Feign调用order-service查询车票订单
 * 重试机制 → @EnableRetry 支付/退款失败自动重试
 */
@SpringBootApplication
@MapperScan("com.java12306.payservice.dao.mapper")
@EnableFeignClients("com.java12306.payservice.remote")
@EnableRetry
public class PayServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(PayServiceApplication.class, args);
    }
}