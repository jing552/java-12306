============================================================================
                    12306-Java 项目组件库笔记
============================================================================

【8.20】项目初始结构


【8.21】
  ● base 组件
    - FastJSON 安全模式的配置
    - 数据初始化
    - 用户与过滤器顺序的常量

  ● convention 组件
    - 错误码
    - 异常类型
    - 分页请求与响应格式
    - 结果集的封装


【8.22】
  ● bizs(user) 组件
    - JWT 认证工具类
    - 用户信息传递过滤器
    - 用户信息上下文类
    - 用户信息传递过滤器自动配置类

  ● designpattern 组件
    - 策略模式的实现类
    - 责任链模式的实现类
    - 对应的自动配置类


【8.23】
  ● common 组件
    - 枚举类
    - 工具类
    - 急速消费线程池
    - 自动代理实现拒绝策略扩展


【8.24】
  ● database 组件
    - MybatisPlus 自动配置（分页插件、元数据填充处理器、自定义雪花ID生成器）
    - BaseDO 数据持久层基础属性（createTime / updateTime / delFlag）
    - PageUtil 分页工具类（PageRequest 与 MybatisPlus Page 互转）


【8.29】
  ● distributedid 组件
    - 雪花算法 ID 生成器（支持随机 WorkId 和基于 Redis 的本地 WorkId 分配）
    - SnowflakeIdUtil 雪花 ID 工具类
    - IdGeneratorManager ID 生成器管理器
    - ServiceIdGenerator 业务 ID 生成接口
    - SnowflakeIdInfo 雪花 ID 解析工具

  ● cache 组件
    - 分布式缓存接口（DistributedCache / Cache / MultistageCache 三级缓存抽象）
    - StringRedisTemplateProxy 缓存代理实现（支持缓存穿透保护、缓存空值、布隆过滤器）
    - CacheGetIfAbsent / CacheGetFilter / CacheLoader 缓存加载策略
    - RedisKeySerializer 缓存 Key 序列化
    - CacheUtil / FastJson2Util 缓存工具类
    - Redis 分布式配置和布隆过滤器配置属性


【8.30】
  ● log 组件
    - @ILog 注解（支持标记在类或方法上，控制入参/出参打印）
    - ILogPrintAOP 切面类（基于 AOP 拦截实现日志自动打印，支持方法执行耗时统计）
    - LogAutoConfiguration 自动配置类

  ● web 组件
    - GlobalExceptionHandler 全局异常处理器（拦截参数校验异常、自定义业务异常等）
    - Results 全局返回对象构造器（构建统一成功/失败响应）
    - InitializeDispatcherServletController 初始化 DispatcherServlet 控制器
    - RestTemplate 配置
    - WebAutoConfiguration 自动配置类

  ● idempotent 组件
    - @Idempotent 幂等注解（支持 Token / 参数 / SpEL 三种幂等验证方式）
    - IdempotentAspect 幂等 AOP 切面拦截器
    - 基于 Token 验证请求幂等性的处理器（IdempotentTokenExecuteHandler + IdempotentTokenController）
    - 基于方法参数验证请求幂等性的处理器（IdempotentParamExecuteHandler，使用 Redisson 分布式锁）
    - 基于 SpEL 表达式验证幂等性的处理器
      · IdempotentSpELByRestAPIExecuteHandler（适用于 RestAPI 场景）
      · IdempotentSpELByMQExecuteHandler（适用于 MQ 场景，使用 Lua 脚本）
    - IdempotentExecuteHandlerFactory 幂等处理器工厂（根据场景+类型获取对应处理器）
    - RepeatConsumptionException 重复消费异常
    - SpELUtil / LogUtil 工具类
    - IdempotentAutoConfiguration 自动配置类