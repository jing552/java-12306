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

package com.java12306.framework.starter.bases;

import lombok.NoArgsConstructor;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

@NoArgsConstructor
public class Singleton {

    /**
     * 单例对象缓存，使用ConcurrentHashMap保证线程安全
     */
    private static final ConcurrentHashMap<String, Object> conCurrent = new ConcurrentHashMap<>();

    /**
     * 根据key获取单例对象
     */
    public static <T> T get(String key) {
        return (T) conCurrent.get(key);
    }

    /**
     * 根据key获取单例对象，如果不存在则使用supplier创建
     */
    public static <T> T get(String key, Supplier<T> supplier){
        if (key == null || supplier == null) {
            return null;
        }
        return (T) conCurrent.computeIfAbsent(key, k -> supplier.get());
    }
    /**
     * put：以类全限定名为key存入对象，如果对象为空则不存入
     */
    public static void put(Object value) {
        if (value == null) {
            return;
        }
        put(value.getClass().getName(), value);
    }

    /**
     * put：自定义key存入对象，如果对象为空则不存入
     */
    public static void put(String key, Object value) {
        if (key == null || value == null) {
            return;
        }
        conCurrent.put(key, value);
    }


}
