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

package com.java12306.framework.starter.cache;

import com.alibaba.fastjson2.JSON;
import com.google.common.collect.Lists;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import com.java12306.framework.starter.bases.Singleton;
import com.java12306.framework.starter.cache.config.RedisDistributedProperties;
import com.java12306.framework.starter.cache.core.CacheGetFilter;
import com.java12306.framework.starter.cache.core.CacheGetIfAbsent;
import com.java12306.framework.starter.cache.core.CacheLoader;
import com.java12306.framework.starter.cache.toolkit.CacheUtil;
import com.java12306.framework.starter.cache.toolkit.FastJson2Util;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;

import java.util.Collection;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * 分布式缓存之操作 Redis 模版代理
 * 底层通过 {@link RedissonClient}、{@link StringRedisTemplate} 完成外观接口行为
 */
@RequiredArgsConstructor
public class StringRedisTemplateProxy implements DistributedCache {

    private final StringRedisTemplate stringRedisTemplate;
    private final RedisDistributedProperties redisProperties;
    private final RedissonClient redissonClient;

    private static final String LUA_PUT_IF_ALL_ABSENT_SCRIPT_PATH = "lua/putIfAllAbsent.lua";
    private static final String SAFE_GET_DISTRIBUTED_LOCK_KEY_PREFIX = "safe_get_distributed_lock_get:";

    /**
     * 从缓存中获取指定 key 的值，并反序列化为目标类型
     *
     * @param key   缓存键
     * @param clazz 目标类型
     * @param <T>   泛型
     * @return 缓存值，不存在返回 null
     */
    @Override
    public <T> T get(String key, Class<T> clazz) {
        String value = stringRedisTemplate.opsForValue().get(key);
        // 如果目标类型是 String 或其子类，直接返回原始值，无需反序列化
        if (String.class.isAssignableFrom(clazz)) {
            return (T) value;
        }
        // 否则将 JSON 字符串反序列化为目标类型
        return JSON.parseObject(value, FastJson2Util.buildType(clazz));
    }

    /**
     * 使用默认超时时间将值存入缓存
     *
     * @param key   缓存键
     * @param value 缓存值
     */
    @Override
    public void put(String key, Object value) {
        put(key, value, redisProperties.getValueTimeout());
    }

    /**
     * 通过 Lua 脚本原子性地检查所有 key 是否都不存在，若都不存在则返回 true
     * 适用于批量预占缓存 key 的场景
     *
     * @param keys 待检查的缓存键集合
     * @return 所有 key 都不存在时返回 true
     */
    @Override
    public Boolean putIfAllAbsent(@NotNull Collection<String> keys) {
        DefaultRedisScript<Boolean> actual = Singleton.get(LUA_PUT_IF_ALL_ABSENT_SCRIPT_PATH, () -> {
            DefaultRedisScript redisScript = new DefaultRedisScript();
            redisScript.setScriptSource(new ResourceScriptSource(new ClassPathResource(LUA_PUT_IF_ALL_ABSENT_SCRIPT_PATH)));
            redisScript.setResultType(Boolean.class);
            return redisScript;
        });
        Boolean result = stringRedisTemplate.execute(actual, Lists.newArrayList(keys), redisProperties.getValueTimeout().toString());
        return result != null && result;
    }

    /**
     * 删除单个缓存 key
     *
     * @param key 缓存键
     * @return 删除成功返回 true
     */
    @Override
    public Boolean delete(String key) {
        return stringRedisTemplate.delete(key);
    }

    /**
     * 批量删除缓存 key
     *
     * @param keys 缓存键集合
     * @return 成功删除的 key 数量
     */
    @Override
    public Long delete(Collection<String> keys) {
        return stringRedisTemplate.delete(keys);
    }

    /**
     * 获取缓存值，缓存未命中时通过 CacheLoader 加载并回设缓存（使用默认时间单位）
     *
     * @param key         缓存键
     * @param clazz       目标类型
     * @param cacheLoader 缓存加载器，缓存未命中时从数据库等数据源加载
     * @param timeout     超时时间
     * @param <T>         泛型
     * @return 缓存值或加载后的新值
     */
    @Override
    public <T> T get(@NotBlank String key, Class<T> clazz, CacheLoader<T> cacheLoader, long timeout) {
        return get(key, clazz, cacheLoader, timeout, redisProperties.getValueTimeUnit());
    }

    /**
     * 获取缓存值，缓存未命中时通过 CacheLoader 加载并回设缓存
     *
     * @param key         缓存键
     * @param clazz       目标类型
     * @param cacheLoader 缓存加载器
     * @param timeout     超时时间
     * @param timeUnit    时间单位
     * @param <T>         泛型
     * @return 缓存值或加载后的新值
     */
    @Override
    public <T> T get(@NotBlank String key, Class<T> clazz, CacheLoader<T> cacheLoader, long timeout, TimeUnit timeUnit) {
        T result = get(key, clazz);
        if (!CacheUtil.isNullOrBlank(result)) {
            return result;
        }
        return loadAndSet(key, cacheLoader, timeout, timeUnit, false, null);
    }

    /**
     * 安全获取缓存值（使用默认时间单位），缓存未命中时借助分布式锁 + 布隆过滤器防止缓存穿透
     *
     * @param key         缓存键
     * @param clazz       目标类型
     * @param cacheLoader 缓存加载器
     * @param timeout     超时时间
     * @param <T>         泛型
     * @return 缓存值或加载后的新值
     */
    @Override
    public <T> T safeGet(@NotBlank String key, Class<T> clazz, CacheLoader<T> cacheLoader, long timeout) {
        return safeGet(key, clazz, cacheLoader, timeout, redisProperties.getValueTimeUnit());
    }

    /**
     * 安全获取缓存值，缓存未命中时借助分布式锁防止缓存穿透
     *
     * @param key         缓存键
     * @param clazz       目标类型
     * @param cacheLoader 缓存加载器
     * @param timeout     超时时间
     * @param timeUnit    时间单位
     * @param <T>         泛型
     * @return 缓存值或加载后的新值
     */
    @Override
    public <T> T safeGet(@NotBlank String key, Class<T> clazz, CacheLoader<T> cacheLoader, long timeout, TimeUnit timeUnit) {
        return safeGet(key, clazz, cacheLoader, timeout, timeUnit, null);
    }

    /**
     * 安全获取缓存值，结合布隆过滤器判断 key 是否存在，防止缓存穿透
     *
     * @param key         缓存键
     * @param clazz       目标类型
     * @param cacheLoader 缓存加载器
     * @param timeout     超时时间
     * @param bloomFilter 布隆过滤器，用于快速判断 key 是否可能存在
     * @param <T>         泛型
     * @return 缓存值或加载后的新值
     */
    @Override
    public <T> T safeGet(@NotBlank String key, Class<T> clazz, CacheLoader<T> cacheLoader, long timeout, RBloomFilter<String> bloomFilter) {
        return safeGet(key, clazz, cacheLoader, timeout, bloomFilter, null, null);
    }

    /**
     * 安全获取缓存值，结合布隆过滤器和自定义时间单位
     *
     * @param key         缓存键
     * @param clazz       目标类型
     * @param cacheLoader 缓存加载器
     * @param timeout     超时时间
     * @param timeUnit    时间单位
     * @param bloomFilter 布隆过滤器
     * @param <T>         泛型
     * @return 缓存值或加载后的新值
     */
    @Override
    public <T> T safeGet(@NotBlank String key, Class<T> clazz, CacheLoader<T> cacheLoader, long timeout, TimeUnit timeUnit, RBloomFilter<String> bloomFilter) {
        return safeGet(key, clazz, cacheLoader, timeout, timeUnit, bloomFilter, null, null);
    }

    /**
     * 安全获取缓存值，增加自定义缓存过滤逻辑
     *
     * @param key             缓存键
     * @param clazz           目标类型
     * @param cacheLoader     缓存加载器
     * @param timeout         超时时间
     * @param bloomFilter     布隆过滤器
     * @param cacheCheckFilter 自定义缓存检查过滤器，用于判断缓存值是否应返回空
     * @param <T>             泛型
     * @return 缓存值或加载后的新值
     */
    @Override
    public <T> T safeGet(String key, Class<T> clazz, CacheLoader<T> cacheLoader, long timeout, RBloomFilter<String> bloomFilter, CacheGetFilter<String> cacheCheckFilter) {
        return safeGet(key, clazz, cacheLoader, timeout, redisProperties.getValueTimeUnit(), bloomFilter, cacheCheckFilter, null);
    }

    /**
     * 安全获取缓存值，增加自定义缓存过滤逻辑和自定义时间单位
     *
     * @param key             缓存键
     * @param clazz           目标类型
     * @param cacheLoader     缓存加载器
     * @param timeout         超时时间
     * @param timeUnit        时间单位
     * @param bloomFilter     布隆过滤器
     * @param cacheCheckFilter 自定义缓存检查过滤器
     * @param <T>             泛型
     * @return 缓存值或加载后的新值
     */
    @Override
    public <T> T safeGet(String key, Class<T> clazz, CacheLoader<T> cacheLoader, long timeout, TimeUnit timeUnit, RBloomFilter<String> bloomFilter, CacheGetFilter<String> cacheCheckFilter) {
        return safeGet(key, clazz, cacheLoader, timeout, timeUnit, bloomFilter, cacheCheckFilter, null);
    }

    /**
     * 安全获取缓存值，增加缓存未命中时的后置处理
     *
     * @param key              缓存键
     * @param clazz            目标类型
     * @param cacheLoader      缓存加载器
     * @param timeout          超时时间
     * @param bloomFilter      布隆过滤器
     * @param cacheGetFilter   缓存检查过滤器
     * @param cacheGetIfAbsent 缓存未命中时的后置处理回调
     * @param <T>              泛型
     * @return 缓存值或加载后的新值
     */
    @Override
    public <T> T safeGet(String key, Class<T> clazz, CacheLoader<T> cacheLoader, long timeout,
                         RBloomFilter<String> bloomFilter, CacheGetFilter<String> cacheGetFilter, CacheGetIfAbsent<String> cacheGetIfAbsent) {
        return safeGet(key, clazz, cacheLoader, timeout, redisProperties.getValueTimeUnit(), bloomFilter, cacheGetFilter, cacheGetIfAbsent);
    }

    /**
     * 安全获取缓存值（核心方法），完整实现防缓存穿透策略：
     * 1. 先查缓存，命中则直接返回
     * 2. 通过 cacheGetFilter 判断是否应返回空
     * 3. 通过布隆过滤器判断 key 是否可能存在，不存在则直接返回空
     * 4. 加分布式锁，双重判定后通过 CacheLoader 加载数据写入缓存
     * 5. 若加载结果为空，执行 cacheGetIfAbsent 后置回调
     *
     * @param key              缓存键
     * @param clazz            目标类型
     * @param cacheLoader      缓存加载器
     * @param timeout          超时时间
     * @param timeUnit         时间单位
     * @param bloomFilter      布隆过滤器
     * @param cacheGetFilter   缓存检查过滤器
     * @param cacheGetIfAbsent 缓存未命中时后置回调
     * @param <T>              泛型
     * @return 缓存值或加载后的新值
     */
    @Override
    public <T> T safeGet(String key, Class<T> clazz, CacheLoader<T> cacheLoader, long timeout, TimeUnit timeUnit,
                         RBloomFilter<String> bloomFilter, CacheGetFilter<String> cacheGetFilter, CacheGetIfAbsent<String> cacheGetIfAbsent) {
        T result = get(key, clazz);
        // 缓存结果不等于空或空字符串直接返回；通过函数判断是否返回空，为了适配布隆过滤器无法删除的场景；两者都不成立，判断布隆过滤器是否存在，不存在返回空
        // 条件①：缓存命中，直接返回
        if (!CacheUtil.isNullOrBlank(result)
                // 条件②：自定义过滤器判定该key应返回空（适配布隆过滤器无法删除的场景）
                || Optional.ofNullable(cacheGetFilter).map(each -> each.filter(key)).orElse(false)
                // 条件③：布隆过滤器判定key不存在，直接返回空，防止缓存穿透
                || Optional.ofNullable(bloomFilter).map(each -> !each.contains(key)).orElse(false)) {
            return result;
        }
        RLock lock = redissonClient.getLock(SAFE_GET_DISTRIBUTED_LOCK_KEY_PREFIX + key);
        lock.lock();
        try {
            // 双重判定锁，减轻获得分布式锁后线程访问数据库压力
            if (CacheUtil.isNullOrBlank(result = get(key, clazz))) {
                // 如果访问 cacheLoader 加载数据为空，执行后置函数操作
                if (CacheUtil.isNullOrBlank(result = loadAndSet(key, cacheLoader, timeout, timeUnit, true, bloomFilter))) {
                    Optional.ofNullable(cacheGetIfAbsent).ifPresent(each -> each.execute(key));
                }
            }
        } finally {
            lock.unlock();
        }
        return result;
    }

    /**
     * 使用指定超时时间存入缓存（使用默认时间单位）
     *
     * @param key     缓存键
     * @param value   缓存值
     * @param timeout 超时时间
     */
    @Override
    public void put(String key, Object value, long timeout) {
        put(key, value, timeout, redisProperties.getValueTimeUnit());
    }

    /**
     * 使用指定超时时间和时间单位存入缓存
     * 若 value 为 String 类型则直接存储，否则序列化为 JSON 字符串
     *
     * @param key      缓存键
     * @param value    缓存值
     * @param timeout  超时时间
     * @param timeUnit 时间单位
     */
    @Override
    public void put(String key, Object value, long timeout, TimeUnit timeUnit) {
        String actual = value instanceof String ? (String) value : JSON.toJSONString(value);
        stringRedisTemplate.opsForValue().set(key, actual, timeout, timeUnit);
    }

    /**
     * 安全存入缓存，同时将 key 加入布隆过滤器（使用默认时间单位）
     *
     * @param key         缓存键
     * @param value       缓存值
     * @param timeout     超时时间
     * @param bloomFilter 布隆过滤器
     */
    @Override
    public void safePut(String key, Object value, long timeout, RBloomFilter<String> bloomFilter) {
        safePut(key, value, timeout, redisProperties.getValueTimeUnit(), bloomFilter);
    }

    /**
     * 安全存入缓存，同时将 key 加入布隆过滤器
     * 写入缓存后同步更新布隆过滤器，确保后续 safeGet 能正确判断 key 是否存在
     *
     * @param key         缓存键
     * @param value       缓存值
     * @param timeout     超时时间
     * @param timeUnit    时间单位
     * @param bloomFilter 布隆过滤器
     */
    @Override
    public void safePut(String key, Object value, long timeout, TimeUnit timeUnit, RBloomFilter<String> bloomFilter) {
        put(key, value, timeout, timeUnit);
        if (bloomFilter != null) {
            bloomFilter.add(key);
        }
    }

    /**
     * 判断缓存中是否存在指定 key
     *
     * @param key 缓存键
     * @return 存在返回 true
     */
    @Override
    public Boolean hasKey(String key) {
        return stringRedisTemplate.hasKey(key);
    }

    /**
     * 获取底层 Redis 操作实例
     *
     * @return StringRedisTemplate 实例
     */
    @Override
    public Object getInstance() {
        return stringRedisTemplate;
    }

    /**
     * 统计指定 key 中存在多少个
     *
     * @param keys 待检查的缓存键
     * @return 存在的 key 数量
     */
    @Override
    public Long countExistingKeys(String... keys) {
        return stringRedisTemplate.countExistingKeys(Lists.newArrayList(keys));
    }

    /**
     * 通过 CacheLoader 加载数据并回设缓存
     *
     * @param key         缓存键
     * @param cacheLoader 缓存加载器
     * @param timeout     超时时间
     * @param timeUnit    时间单位
     * @param safeFlag    是否使用安全模式（同步更新布隆过滤器）
     * @param bloomFilter 布隆过滤器
     * @param <T>         泛型
     * @return 加载后的数据
     */
    private <T> T loadAndSet(String key, CacheLoader<T> cacheLoader, long timeout, TimeUnit timeUnit, boolean safeFlag, RBloomFilter<String> bloomFilter) {
        T result = cacheLoader.load();
        // 回调返回空，不缓存，直接返回（避免缓存空值导致穿透）
        if (CacheUtil.isNullOrBlank(result)) {
            return result;
        }
        // 回调返回非空，写入缓存
        if (safeFlag) {
            // 安全模式：写入Redis的同时同步更新布隆过滤器
            safePut(key, result, timeout, timeUnit, bloomFilter);
        } else {
            // 普通模式：仅写入Redis
            put(key, result, timeout, timeUnit);
        }
        return result;
    }
}