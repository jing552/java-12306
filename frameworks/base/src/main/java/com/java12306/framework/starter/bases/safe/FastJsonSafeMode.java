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

package com.java12306.framework.starter.bases.safe;

import org.springframework.beans.factory.InitializingBean;

public class FastJsonSafeMode implements InitializingBean {
    /**
     * spring程序的执行顺序  调用构造方法new对象 --> 依赖注入,给属性赋值 --> @PostConstruct --> afterPropertiesSet()即现在所实现的InitializingBean
     *                    --> @Bean(initMethod = "xxx") 指定的自定初始化方法
     * 实现FastJson的初始化配置
     * @throws Exception
     */
    @Override
    public void afterPropertiesSet() throws Exception {
        System.setProperty("fastjson2.parser.safeMode", "true");
    }
}
