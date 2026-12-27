# java-12306

> 基于 Spring Cloud Alibaba 的 12306 火车票购票系统后端，覆盖用户、车票查询、余票缓存、购票下单、订单、支付、退款与超时关单等核心流程。

![Java](https://img.shields.io/badge/Java-17-007396?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.0.7-6DB33F?logo=springboot&logoColor=white)
![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2022.0.3-6DB33F?logo=spring&logoColor=white)
![Spring Cloud Alibaba](https://img.shields.io/badge/Spring%20Cloud%20Alibaba-2022.0.0.0--RC2-6DB33F)
![MyBatis-Plus](https://img.shields.io/badge/MyBatis--Plus-3.5.3.1-1A73E8)
![ShardingSphere](https://img.shields.io/badge/ShardingSphere-5.3.2-2E7D32)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-6%2B-DC382D?logo=redis&logoColor=white)
![RocketMQ](https://img.shields.io/badge/RocketMQ-4.x%2F5.x-1F2329?logo=apache&logoColor=white)
![Alipay](https://img.shields.io/badge/Alipay-沙箱环境-1677FF)

## 项目简介

**java-12306** 是一个参考 12306 核心业务流程设计的火车票购票系统后端，采用 **Spring Cloud 微服务架构**，重点实践高并发场景下的工程化实现：

- 按业务边界拆分微服务，使用 **Nacos** 做服务注册发现、**Gateway** 做统一网关与 JWT 鉴权、**OpenFeign** 做服务间调用
- 使用 **ShardingSphere-JDBC** 对用户、订单、支付数据进行水平分库分表
- 使用 **Redis** 承载余票缓存、座位 BitMap、令牌桶限流、分布式锁、幂等控制与布隆过滤器
- 使用 **RocketMQ** 完成支付结果、退款结果、延迟关单等异步消息流转
- 接入 **支付宝沙箱**，完成支付、异步回调与退款闭环
- 抽离一套可复用的自研 **Starter 组件库**（缓存、幂等、分布式 ID、日志、异常处理、线程池、责任链/策略模式等）

> 本项目定位为学习与作品集项目，用于实践微服务拆分、分库分表、缓存与消息队列等后端技术；支付接入支付宝沙箱，不涉及真实资金交易。

## 核心功能

### 用户与旅客

- 用户注册、登录、注销、信息查询与更新
- 用户名唯一性校验：布隆过滤器 + 缓存防穿透
- JWT 登录令牌签发，网关按路由启用 `TokenValidate` 校验并向下游透传用户信息
- 乘车人（旅客）增删改查，支持多证件类型
- 身份证、手机号序列化脱敏

### 车票查询与余票

- 地区、车站、列车经停站与区间票价查询
- 车次余票查询（商务座 / 一等座 / 二等座 / 硬座 / 硬卧等）
- 余票缓存与座位 BitMap 状态管理
- 基于 Redis 的令牌桶余票限流，平滑购票高峰流量
- Canal Binlog 监听同步座位变更到 Redis 缓存

### 购票与下单

- 购票参数校验、库存检查、重复购票校验（责任链模式）
- 不同席别选座与购票逻辑（策略 + 模板方法模式）
- 购票成功锁定座位，并通过 Feign 调用订单服务创建订单
- 创建订单后延迟消息提醒 / 超时关单，自动释放座位

### 订单

- 订单创建、详情查询、列表分页、状态筛选、取消与关闭
- 订单号生成：雪花算法 + Redis 分布式 WorkerId
- 按 `user_id` / `order_sn` 分库分表；乘车人关联按证件号分片
- 支付成功、退款成功消息消费，驱动订单状态流转
- 订单状态机：待支付 → 已支付 → 已取消 / 已关闭

### 支付与退款

- 支付宝沙箱支付（电脑网站支付），返回支付表单 HTML
- 支付单幂等创建（`@Idempotent` + Redis）
- 支付宝异步回调处理，支付成功/关闭状态流转
- 车票退票退款，按票生成退款单并调用支付宝退款
- 金额统一以「分」存储，避免浮点精度问题
- 支付单号嵌入订单号后缀，保证支付单与订单路由到同一分片
- 支付 / 退款结果通过 RocketMQ 异步通知订单、车票服务

### 网关与工程化

- Gateway 路由分发 + `TokenValidate` JWT 校验过滤器，支持路径白名单
- 自定义 Starter 组件库（详见下方「组件库」）
- 分库分表自定义分片算法（数据库算法 + 表算法）
- 动态线程池（Hippo4j）、服务监控（Actuator + Prometheus）
- 请求幂等注解 `@Idempotent`（Token / 参数 / SpEL 三种方式）
- 统一异常处理、统一响应体、全局日志打印与耗时统计

## 技术栈

| 类别 | 技术 | 版本 / 说明 |
|---|---|---|
| 语言 | Java | 17 |
| 基础框架 | Spring Boot | 3.0.7 |
| 微服务 | Spring Cloud | 2022.0.3 |
| 微服务 | Spring Cloud Alibaba | 2022.0.0.0-RC2 |
| 网关 | Spring Cloud Gateway | 网关路由 + JWT 校验 |
| 注册/配置 | Nacos | 服务发现与配置管理 |
| RPC | OpenFeign + LoadBalancer | 服务间调用与负载均衡 |
| 持久层 | MyBatis-Plus | 3.5.3.1 |
| 分库分表 | ShardingSphere-JDBC | 5.3.2 |
| 数据库 | MySQL | 8.0 |
| 缓存 | Redis + Redisson | 3.21.3，缓存 / 锁 / Lua / BitMap |
| 消息队列 | RocketMQ | rocketmq-spring-boot-starter 2.3.3 |
| 支付 | Alipay SDK | 支付宝沙箱 |
| 动态线程池 | Hippo4j | 1.5.0 |
| 数据聚合 | Crane4j | 2.7.0 |
| 构建 | Maven 多模块 | `frameworks` + `services` + `tests` |

## 系统架构

```text
                          ┌──────────────────────────────┐
                          │       前端 / 调用方           │
                          └──────────────┬───────────────┘
                                         │ HTTP :80 (Nginx)
                                         ▼
                          ┌──────────────────────────────┐
                          │      gateway-service :9000  │
                          │  路由分发 / JWT 校验 / 透传   │
                          └───┬──────┬──────┬──────┬────┘
                              │      │      │      │
            ┌─────────────────┘      │      │      └──────────────────┐
            ▼                        ▼      ▼                         ▼
 ┌──────────────────┐   ┌──────────────────┐   ┌──────────────────┐   ┌──────────────────┐
 │ user-service     │   │ ticket-service   │   │ order-service    │   │ pay-service      │
 │ :9001            │   │ :9002            │   │ :9004            │   │ :9003            │
 │ 用户/认证/旅客    │   │ 车票查询/购票/   │   │ 订单创建/查询/   │   │ 支付宝支付/回调/ │
 │                  │   │ 座位/余票缓存    │   │ 取消/关单         │   │ 退款             │
 └────────┬─────────┘   └───────▲───┬──────┘   └───────▲───┬──────┘   └───────▲───┬──────┘
          │                     │   │                  │   │                  │   │
          │              Feign │   │ Feign            │   │ Feign            │   │
          └─────────────────────┘   └──────────────────┘   └──────────────────┘   │
                    Nacos 服务注册发现 + OpenFeign 远程调用                        │
                                                                                  │
   ┌──────────────────────────────────────────────────────────────────────────────┘
   │
   ▼
 ┌─────────────┐   ┌─────────────┐   ┌────────────────┐   ┌─────────────┐   ┌──────────────┐
 │ MySQL 8     │   │ Redis 7     │   │ RocketMQ       │   │ Nacos 2.x   │   │ 支付宝沙箱    │
 │ 分库分表    │   │ 缓存/锁/    │   │ 支付/退款回调   │   │ 注册/配置    │   │ 支付/退款    │
 │             │   │ BitMap/限流 │   │ 延迟关单        │   │             │   │              │
 └─────────────┘   └─────────────┘   └────────────────┘   └─────────────┘   └──────────────┘
```

## 微服务一览

| 服务 | 端口 | 数据库 | 核心职责 |
|---|---|:---:|---|
| `gateway-service` | 9000 | — | 统一网关、路由转发、JWT 校验、用户信息透传 |
| `user-service` | 9001 | `12306_user_0/1`（分库分表） | 用户注册登录、信息管理、乘车人管理 |
| `ticket-service` | 9002 | `12306_ticket` | 车站/车次查询、余票与座位管理、购票/退票 |
| `pay-service` | 9003 | `12306_pay_0/1`（分库分表） | 支付宝支付、异步回调、退款、支付状态查询 |
| `order-service` | 9004 | `12306_order_0/1`（分库分表） | 车票订单创建、查询、取消、关闭与状态流转 |
| `aggregation-service` | 9005 | — | 聚合服务（实验性模块，当前仅保留基础骨架） |

> 网关默认启用 `dev` profile，路由到本地各服务端口；可在 `gateway-service/src/main/resources/application-aggregation.yaml` 中切换为聚合服务路由。

## 核心业务流程

### 1. 登录与鉴权

```text
POST /api/user-service/v1/login
  → user-service 校验用户名/密码（责任链）
  → 签发 JWT Token
  → 客户端携带 Token 访问 Gateway
  → TokenValidateGatewayFilterFactory 校验 Token
  → 将 userId / username 写入请求头透传给下游服务
```

### 2. 余票查询与购票

```text
查询余票:
  GET /api/ticket-service/ticket/query
    → Redis 读取余票缓存 / 座位 BitMap
    → 返回车次、席别、余票与票价

购票:
  POST /api/ticket-service/ticket/purchase
    → 责任链校验参数、库存、重复购票
    → 策略 + 模板方法按席别选座
    → Redis 令牌桶限流控制余票并发
    → 锁定座位
    → Feign 调用 order-service 创建订单
    → 发送 RocketMQ 延迟消息（超时未支付自动关单）
```

### 3. 支付与回调

```text
POST /api/pay-service/pay/create
  → @Idempotent 幂等校验
  → 策略模式调用支付宝沙箱 pageExecute()
  → 保存支付单（金额单位：分）
  → 返回支付宝支付页面 HTML

支付宝异步回调:
  POST /api/pay-service/callback/alipay
    → AlipayCallbackHandler 校验并更新支付单状态
    → 支付成功: 发送 RocketMQ 支付结果消息
    → order-service 消费消息，更新订单为已支付
    → ticket-service 消费消息，锁定 / 更新座位状态
```

### 4. 退票与退款

```text
POST /api/ticket-service/ticket/refund
  → 释放座位并更新状态
  → 调用 pay-service 发起退款
  → pay-service 查询支付单、按票创建退款单
  → 调用支付宝退款接口
  → 发送退款结果消息
  → order-service 消费消息关闭订单
```

### 5. 余票缓存同步

```text
MySQL 座位信息变更 → Canal 监听 Binlog → RocketMQ 消息
  → ticket-service 消费 Binlog 事件 → 更新 Redis 余票缓存与座位状态
```

## 项目结构

```text
java-12306
├── dependencies/                # 统一依赖版本管理（Maven BOM）
├── frameworks/                  # 自研公共 Starter 组件库
│   ├── base/                    # 应用上下文、初始化扩展、基础常量
│   ├── bizs/user/               # 用户上下文、JWT 工具、用户信息透传过滤器
│   ├── cache/                   # 分布式缓存抽象、Redis 代理、布隆过滤器
│   ├── common/                  # 枚举、工具类、线程池/Eager 线程池
│   ├── convention/              # 统一错误码、异常、分页、统一响应
│   ├── database/                # MyBatis-Plus 配置、自定义雪花 ID、分页工具
│   ├── designpattern/           # 责任链、策略模式等基础实现
│   ├── distributedid/           # 雪花算法分布式 ID（Redis WorkId 分配）
│   ├── idempotent/              # @Idempotent 幂等注解与处理器
│   ├── log/                     # @ILog 日志切面与耗时统计
│   └── web/                     # 全局异常处理、结果构造、Web 配置
├── services/                    # 业务微服务
│   ├── gateway-service/         # 网关 :9000
│   ├── user-service/            # 用户服务 :9001
│   ├── ticket-service/          # 车票服务 :9002
│   ├── pay-service/             # 支付服务 :9003
│   ├── order-service/           # 订单服务 :9004
│   └── aggregation-service/     # 聚合服务 :9005（实验性）
├── resources/
│   ├── db/                      # 各微服务数据库初始化 SQL
│   └── data/                    # 历史参考 SQL 数据脚本
├── tests/                       # 测试模块（预留）
├── project_progress.txt         # 项目开发进展与模块笔记
├── .env.example                 # 环境变量模板
└── pom.xml                      # Maven 父工程
```

## 组件库亮点

| 组件 | 说明 |
|---|---|
| `convention` | 统一 `Result` 返回格式、`BaseErrorCode`、业务/客户端/远程异常、分页请求响应 |
| `web` | `GlobalExceptionHandler` 全局异常处理、`Results` 统一返回、初始化扩展 |
| `cache` | `DistributedCache` / `MultistageCache` 抽象、`StringRedisTemplateProxy` 支持空值缓存、逻辑过期、布隆过滤器防穿透 |
| `idempotent` | `@Idempotent` 支持 Token、参数（Redisson 锁）、SpEL（REST / MQ）三类幂等场景 |
| `distributedid` | 雪花算法 ID 生成器，支持随机 WorkId 与基于 Redis 的 WorkId 分配 |
| `designpattern` | 责任链上下文、策略选择器，业务模块用于购票校验与支付策略分发 |
| `bizs/user` | JWT 生成/解析、`UserContext`、`UserTransmitFilter` 自动从请求头恢复登录用户 |
| `log` | `@ILog` AOP 注解自动打印入参/出参并统计方法耗时 |
| `database` | MyBatis-Plus 自动配置、`BaseDO` 公共字段、自定义 ID 生成、分页转换 |
| `common` | 通用枚举、断言、线程池构建器、可扩展拒绝策略 |

## 本地启动

### 环境要求

| 组件 | 说明 |
|---|---|
| JDK | 17 |
| Maven | 3.8+（或使用仓库自带 `mvnw`） |
| MySQL | 8.0，端口 3306 |
| Redis | 6.x / 7.x，端口 6379 |
| Nacos | 2.x，端口 8848 / 9848 |
| RocketMQ | NameServer 端口 9876 |
| 可选 | Sentinel 控制台 8686、Hippo4j、Canal、Nginx |

### 1. 初始化数据库

先创建数据库，再按顺序导入 `resources/db/` 下的脚本：

```sql
CREATE DATABASE 12306_user_0  DEFAULT CHARSET utf8mb4;
CREATE DATABASE 12306_user_1  DEFAULT CHARSET utf8mb4;
CREATE DATABASE 12306_ticket  DEFAULT CHARSET utf8mb4;
CREATE DATABASE 12306_order_0 DEFAULT CHARSET utf8mb4;
CREATE DATABASE 12306_order_1 DEFAULT CHARSET utf8mb4;
CREATE DATABASE 12306_pay_0   DEFAULT CHARSET utf8mb4;
CREATE DATABASE 12306_pay_1   DEFAULT CHARSET utf8mb4;
```

```bash
mysql -uroot -p < resources/db/12306-springcloud-user.sql
mysql -uroot -p < resources/db/12306-springcloud-ticket.sql
mysql -uroot -p < resources/db/12306-springcloud-order.sql
mysql -uroot -p < resources/db/12306-springcloud-pay.sql
```

### 2. 配置环境

仓库提供 `.env.example` 环境变量模板（项目未内置 `.env` 自动加载，请在 IDE 启动配置、部署脚本或系统环境变量中注入）：

| 变量 | 说明 |
|---|---|
| `NACOS_ADDR` | Nacos 地址，如 `127.0.0.1:8848` |
| `NACOS_USERNAME` / `NACOS_PASSWORD` | Nacos 认证账号（如开启鉴权） |
| `ROCKETMQ_ADDR` | RocketMQ NameServer 地址，如 `127.0.0.1:9876` |
| `REDIS_PASSWORD` | Redis 密码（服务配置中默认示例为 `1234`，请按实际修改） |
| `JWT_SECRET` | JWT 签名密钥（用于自定义配置时） |
| `DB_PASSWORD` | 数据库密码（请在服务配置中按实际环境修改） |

此外请按本地环境检查各服务 `application.yaml` 中的数据库账号密码、MySQL/Redis 地址，以及 `pay-service` 中的支付宝沙箱配置。

### 3. 构建

```bash
./mvnw clean package -DskipTests
# Windows
mvnw.cmd clean package -DskipTests
```

### 4. 启动服务

建议先启动中间件（MySQL、Redis、Nacos、RocketMQ），再按以下顺序启动微服务（在 IDE 中运行各启动类，或使用 Maven 启动）：

| 顺序 | 服务 | 启动类 | 端口 |
|:---:|---|---|:---:|
| 1 | user-service | `com.java12306.userservice.UserServiceApplication` | 9001 |
| 2 | ticket-service | `com.java12306.ticketservice.TicketServiceApplication` | 9002 |
| 3 | pay-service | `com.java12306.payservice.PayServiceApplication` | 9003 |
| 4 | order-service | `com.java12306.orderservice.OrderServiceApplication` | 9004 |
| 5 | gateway-service | `com.java12306.gatewayservice.GatewayServiceApplication` | 9000 |

启动后通过网关访问：`http://localhost:9000/api/...`

## 接口速览（经网关调用）

| 服务 | 方法 | 路径 | 说明 |
|---|---|---|---|
| 用户 | POST | `/api/user-service/register` | 用户注册 |
| 用户 | POST | `/api/user-service/v1/login` | 用户登录 |
| 用户 | GET | `/api/user-service/check-login` | 校验登录状态 |
| 用户 | GET | `/api/user-service/logout` | 退出登录 |
| 用户 | GET/POST | `/api/user-service/query`、`/update`、`/deletion` | 查询 / 更新 / 注销账号 |
| 旅客 | GET/POST | `/api/user-service/passenger/query`、`/save`、`/update`、`/remove` | 乘车人管理 |
| 车票 | GET | `/api/ticket-service/ticket/query` | 车次余票查询 |
| 车票 | POST | `/api/ticket-service/ticket/purchase` | 购票 |
| 车票 | POST | `/api/ticket-service/ticket/cancel` | 取消车票订单 |
| 车票 | GET | `/api/ticket-service/ticket/pay/query` | 查询待支付车票 |
| 车票 | POST | `/api/ticket-service/ticket/refund` | 退票 |
| 车票 | GET | `/api/ticket-service/region-station/query` | 地区站点查询 |
| 车票 | GET | `/api/ticket-service/train-station/query` | 列车经停站查询 |
| 订单 | POST | `/api/order-service/order/ticket/create` | 创建订单 |
| 订单 | GET | `/api/order-service/order/ticket/query` | 按订单号查询 |
| 订单 | GET | `/api/order-service/order/ticket/page` | 订单分页 |
| 订单 | GET | `/api/order-service/order/ticket/self/page` | 当前用户订单分页 |
| 订单 | POST | `/api/order-service/order/ticket/cancel` | 取消订单 |
| 订单 | POST | `/api/order-service/order/ticket/close` | 关闭订单 |
| 支付 | POST | `/api/pay-service/pay/create` | 创建支付宝支付 |
| 支付 | GET | `/api/pay-service/pay/query/order-sn` | 按订单号查询支付信息 |
| 支付 | GET | `/api/pay-service/pay/query/pay-sn` | 按支付单号查询支付信息 |
| 支付 | POST | `/api/pay-service/callback/alipay` | 支付宝异步回调 |
| 支付 | POST | `/api/pay-service/common/refund` | 退款 |

> 具体请求体字段可查看各服务 `controller` 及其 `dto/req` 目录。

## 分库分表设计

- **user-service**：`12306_user_0` / `12306_user_1`，用户 `t_user` 按用户名分片，乘车人 `t_passenger` 按用户名分片，邮箱/手机号子表按邮箱/手机号分片
- **order-service**：`12306_order_0` / `12306_order_1`，订单与订单明细按 `user_id`、`order_sn` 分库分表；乘车人关联表按 `id_card` 分片
- **pay-service**：`12306_pay_0` / `12306_pay_1`，支付单、退款单按 `order_sn`、`pay_sn` 分库分表
- 使用自定义分片算法类与 `order_sn` / `pay_sn` 后缀嵌入设计，保证同一订单相关的数据落到相同分片，减少跨分片查询

## 开发进展

项目按模块逐步迭代，详细记录见 [project_progress.txt](project_progress.txt)，主要包括：

- [x] 项目骨架与自研 Starter 组件库（base / convention / cache / idempotent / distributedid / database / log / web / designpattern）
- [x] 用户服务：注册、登录、JWT、旅客管理、信息脱敏、布隆过滤器
- [x] 网关服务：路由转发、Token 校验与用户信息透传
- [x] 车票服务：车站查询、余票查询、座位缓存与 BitMap、令牌桶限流、购票/退票
- [x] 订单服务：订单创建、查询、取消、关闭、超时关单、分库分表
- [x] 支付服务：支付宝沙箱支付、异步回调、退款、RocketMQ 消息通知
- [x] 分库分表与服务拆分（用户、订单、支付）
- [ ] 自动化测试与部署脚本完善
- [ ] aggregation-service 聚合服务完善

## 说明

- 本项目为个人学习/作品集项目，非官方 12306 系统，仅用于技术实践与交流。
- 项目中的支付宝配置为沙箱环境演示配置；请勿在公开仓库提交真实的 `.env`、私钥、密钥和生产数据库密码。
- 启动前请确保 Nacos、RocketMQ、MySQL、Redis 等中间件已按实际环境配置并对齐各服务配置；生产部署时请通过环境变量或配置中心覆盖默认配置。

---

如果这个项目对你有帮助，欢迎点个 Star 支持一下。
