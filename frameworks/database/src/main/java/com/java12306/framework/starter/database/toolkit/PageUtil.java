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

package com.java12306.framework.starter.database.toolkit;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.java12306.framework.starter.common.toolkit.BeanUtil;
import com.java12306.framework.starter.convention.page.PageRequest;
import com.java12306.framework.starter.convention.page.PageResponse;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 分页工具类
 *
 * <p> 提供 MyBatis-Plus 分页对象 {@link IPage} 与系统统一分页参数
 * {@link PageRequest}、{@link PageResponse} 之间的转换工具方法。
 * 通过该工具类，可以在业务层屏蔽底层 ORM 框架的分页对象差异，
 * 统一使用系统约定的分页请求/响应模型。
 */
public class PageUtil {

    /**
     * 将 {@link PageRequest} 转换为 MyBatis-Plus 分页对象 {@link Page}
     *
     * @param pageRequest 系统统一分页请求参数，包含当前页码和每页条数
     * @return MyBatis-Plus 分页对象，用于数据库分页查询
     */
    public static Page convert(PageRequest pageRequest) {
        return convert(pageRequest.getCurrent(), pageRequest.getSize());
    }

    /**
     * 根据当前页码和每页条数，构建 MyBatis-Plus 分页对象 {@link Page}
     *
     * @param current 当前页码
     * @param size    每页显示条数
     * @return MyBatis-Plus 分页对象，用于数据库分页查询
     */
    public static Page convert(long current, long size) {
        return new Page(current, size);
    }

    /**
     * 将 MyBatis-Plus 分页结果 {@link IPage} 转换为系统统一分页响应 {@link PageResponse}
     * <p> 适用于不需要转换数据类型的场景，直接透传原始记录列表。
     *
     * @param iPage MyBatis-Plus 分页查询结果
     * @return 系统统一分页响应对象，包含分页信息和原始数据记录
     */
    public static PageResponse convert(IPage iPage) {
        return buildConventionPage(iPage);
    }

    /**
     * 将 MyBatis-Plus 分页结果 {@link IPage} 转换为系统统一分页响应 {@link PageResponse}，
     * 同时将原始数据类型转换为目标类型
     * <p> 通过 BeanUtil 进行属性拷贝，将每条记录从 ORIGINAL 类型转换为 TARGET 类型。
     *
     * @param iPage       MyBatis-Plus 分页查询结果，包含原始类型数据记录
     * @param targetClass 目标类型的 Class 对象，用于 Bean 属性拷贝转换
     * @param <TARGET>    转换后的目标数据类型
     * @param <ORIGINAL>  原始数据类型
     * @return 系统统一分页响应对象，包含转换后的目标类型数据记录
     */
    public static <TARGET, ORIGINAL> PageResponse<TARGET> convert(IPage<ORIGINAL> iPage, Class<TARGET> targetClass) {
        iPage.convert(each -> BeanUtil.convert(each, targetClass));
        return buildConventionPage(iPage);
    }

    /**
     * 将 MyBatis-Plus 分页结果 {@link IPage} 转换为系统统一分页响应 {@link PageResponse}，
     * 通过自定义映射函数将原始数据类型转换为目标类型
     * <p> 适用于需要自定义转换逻辑的场景，例如字段映射、数据计算等。
     *
     * @param iPage  MyBatis-Plus 分页查询结果，包含原始类型数据记录
     * @param mapper 自定义转换函数，将原始类型 ORIGINAL 映射为目标类型 TARGET
     * @param <TARGET>   转换后的目标数据类型
     * @param <ORIGINAL> 原始数据类型
     * @return 系统统一分页响应对象，包含通过自定义映射函数转换后的目标类型数据记录
     */
    public static <TARGET, ORIGINAL> PageResponse<TARGET> convert(IPage<ORIGINAL> iPage, Function<? super ORIGINAL, ? extends TARGET> mapper) {
        List<TARGET> targetDataList = iPage.getRecords().stream()
                .map(mapper)
                .collect(Collectors.toList());
        return PageResponse.<TARGET>builder()
                .current(iPage.getCurrent())
                .size(iPage.getSize())
                .records(targetDataList)
                .total(iPage.getTotal())
                .build();
    }

    /**
     * 将 MyBatis-Plus 分页结果 {@link IPage} 构建为系统统一分页响应 {@link PageResponse}
     * <p> 提取分页对象中的当前页、每页条数、总记录数和数据列表，构建统一的响应对象。
     *
     * @param iPage MyBatis-Plus 分页查询结果
     * @return 系统统一分页响应对象
     */
    private static PageResponse buildConventionPage(IPage iPage) {
        return PageResponse.builder()
                .current(iPage.getCurrent())
                .size(iPage.getSize())
                .records(iPage.getRecords())
                .total(iPage.getTotal())
                .build();
    }
}