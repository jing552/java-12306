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

package com.java12306.userservice.service.Impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.IdcardUtil;
import cn.hutool.core.util.PhoneUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.toolkit.SqlHelper;
import com.java12306.framework.starter.cache.DistributedCache;
import com.java12306.framework.starter.common.toolkit.BeanUtil;
import com.java12306.framework.starter.convention.exception.ClientException;
import com.java12306.framework.starter.convention.exception.ServiceException;
import com.java12306.framework.starter.idempotent.annotation.Idempotent;
import com.java12306.framework.starter.idempotent.enums.IdempotentSceneEnum;
import com.java12306.framework.starter.idempotent.enums.IdempotentTypeEnum;
import com.java12306.framework.starter.user.core.UserContext;
import com.java12306.userservice.common.enums.VerifyStatusEnum;
import com.java12306.userservice.dao.entity.PassengerDO;
import com.java12306.userservice.dao.mapper.PassengerMapper;
import com.java12306.userservice.dto.req.PassengerRemoveReqDTO;
import com.java12306.userservice.dto.req.PassengerReqDTO;
import com.java12306.userservice.dto.resp.PassengerActualRespDTO;
import com.java12306.userservice.dto.resp.PassengerRespDTO;
import com.java12306.userservice.service.PassengerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static com.java12306.userservice.common.constant.RedisKeyConstant.USER_PASSENGER_LIST;

/**
 * 乘车人接口实现层=
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PassengerServiceImpl implements PassengerService {

    private final PassengerMapper passengerMapper;
    private final DistributedCache distributedCache;

    /**
     * 根据用户名查询乘车人列表，优先从缓存获取，缓存未命中则查数据库并回填缓存
     */
    @Override
    public List<PassengerRespDTO> listPassengerQueryByUsername(String username) {
        String actualUserPassengerListStr = getActualUserPassengerListStr(username);
        return Optional.ofNullable(actualUserPassengerListStr)
                .map(each -> JSON.parseArray(each, PassengerDO.class))
                .map(each -> BeanUtil.convert(each, PassengerRespDTO.class))
                .orElse(Collections.emptyList());
    }

    /**
     * 从缓存或数据库获取乘车人列表JSON字符串，使用分布式锁防止缓存穿透
     */
    private String getActualUserPassengerListStr(String username) {
        return distributedCache.safeGet(
                USER_PASSENGER_LIST + username,
                String.class,
                () -> {
                    // 构造查询条件：WHERE username = ?
                    LambdaQueryWrapper<PassengerDO> queryWrapper = Wrappers.lambdaQuery(PassengerDO.class)
                            .eq(PassengerDO::getUsername, username);
                    // 执行数据库查询
                    List<PassengerDO> passengerDOList = passengerMapper.selectList(queryWrapper);
                    // 有数据则序列化为JSON字符串写入缓存，无数据返回null（不缓存空值）
                    return CollUtil.isNotEmpty(passengerDOList) ? JSON.toJSONString(passengerDOList) : null;
                },
                1,
                TimeUnit.DAYS
        );
    }

    /**
     * 根据乘车人ID集合查询乘车人列表，用于内部服务间调用
     */
    @Override
    public List<PassengerActualRespDTO> listPassengerQueryByIds(String username, List<Long> ids) {
        String actualUserPassengerListStr = getActualUserPassengerListStr(username);
        if (StrUtil.isEmpty(actualUserPassengerListStr)) {
            return null;
        }
        return JSON.parseArray(actualUserPassengerListStr, PassengerDO.class)
                .stream().filter(passengerDO -> ids.contains(passengerDO.getId()))
                .map(each -> BeanUtil.convert(each, PassengerActualRespDTO.class))
                .collect(Collectors.toList());
    }

    /**
     * 新增乘车人，校验信息后写入数据库并清除缓存
     */
    @Override
    public void savePassenger(PassengerReqDTO requestParam) {
        verifyPassenger(requestParam);
        String username = UserContext.getUsername();
        try {
            // DTO转DO，补充用户名、创建时间、审核状态
            PassengerDO passengerDO = BeanUtil.convert(requestParam, PassengerDO.class);
            passengerDO.setUsername(username);
            passengerDO.setCreateDate(new Date());
            passengerDO.setVerifyStatus(VerifyStatusEnum.REVIEWED.getCode());
            // 写入数据库
            int inserted = passengerMapper.insert(passengerDO);
            if (!SqlHelper.retBool(inserted)) {
                throw new ServiceException(String.format("[%s] 新增乘车人失败", username));
            }
        } catch (Exception ex) {
            // 区分业务异常和系统异常，分别记录日志
            if (ex instanceof ServiceException) {
                log.error("{}，请求参数：{}", ex.getMessage(), JSON.toJSONString(requestParam));
            } else {
                log.error("[{}] 新增乘车人失败，请求参数：{}", username, JSON.toJSONString(requestParam), ex);
            }
            throw ex;
        }
        // 新增成功后清除缓存，下次查询时重新加载
        delUserPassengerCache(username);
    }

    /**
     * 修改乘车人，校验信息后更新数据库并清除缓存，仅更新传入的非空字段
     */
    @Override
    public void updatePassenger(PassengerReqDTO requestParam) {
        verifyPassenger(requestParam);
        String username = UserContext.getUsername();
        try {
            // DTO转DO，补设用户名
            PassengerDO passengerDO = BeanUtil.convert(requestParam, PassengerDO.class);
            passengerDO.setUsername(username);
            // 构造更新条件：WHERE username = ? AND id = ?
            LambdaUpdateWrapper<PassengerDO> updateWrapper = Wrappers.lambdaUpdate(PassengerDO.class)
                    .eq(PassengerDO::getUsername, username)
                    .eq(PassengerDO::getId, requestParam.getId());
            // 执行更新，仅更新非空字段
            int updated = passengerMapper.update(passengerDO, updateWrapper);
            if (!SqlHelper.retBool(updated)) {
                throw new ServiceException(String.format("[%s] 修改乘车人失败", username));
            }
        } catch (Exception ex) {
            // 区分业务异常和系统异常，分别记录日志
            if (ex instanceof ServiceException) {
                log.error("{}，请求参数：{}", ex.getMessage(), JSON.toJSONString(requestParam));
            } else {
                log.error("[{}] 修改乘车人失败，请求参数：{}", username, JSON.toJSONString(requestParam), ex);
            }
            throw ex;
        }
        // 修改成功后清除缓存，保证下次查询数据一致
        delUserPassengerCache(username);
    }

    /**
     * 移除乘车人（逻辑删除），使用幂等注解防止重复提交
     */
    @Idempotent(
            uniqueKeyPrefix = "index12306-user:lock_passenger-alter:",
            key = "T(com.java12306.framework.starter.user.core.UserContext).getUsername()",
            type = IdempotentTypeEnum.SPEL,
            scene = IdempotentSceneEnum.RESTAPI,
            message = "正在移除乘车人，请稍后再试..."
    )
    @Override
    public void removePassenger(PassengerRemoveReqDTO requestParam) {
        String username = UserContext.getUsername();
        // 先查后删：确认乘车人存在
        PassengerDO passengerDO = selectPassenger(username, requestParam.getId());
        if (Objects.isNull(passengerDO)) {
            throw new ClientException("乘车人数据不存在");
        }
        try {
            // 构造删除条件：WHERE username = ? AND id = ?
            LambdaUpdateWrapper<PassengerDO> deleteWrapper = Wrappers.lambdaUpdate(PassengerDO.class)
                    .eq(PassengerDO::getUsername, username)
                    .eq(PassengerDO::getId, requestParam.getId());
            // 逻辑删除，修改数据库表记录 del_flag
            int deleted = passengerMapper.delete(deleteWrapper);
            if (!SqlHelper.retBool(deleted)) {
                throw new ServiceException(String.format("[%s] 删除乘车人失败", username));
            }
        } catch (Exception ex) {
            // 区分业务异常和系统异常，分别记录日志
            if (ex instanceof ServiceException) {
                log.error("{}，请求参数：{}", ex.getMessage(), JSON.toJSONString(requestParam));
            } else {
                log.error("[{}] 删除乘车人失败，请求参数：{}", username, JSON.toJSONString(requestParam), ex);
            }
            throw ex;
        }
        // 删除成功后清除缓存，保证下次查询数据一致
        delUserPassengerCache(username);
    }

    /**
     * 根据用户名和乘车人ID查询单个乘车人
     */
    private PassengerDO selectPassenger(String username, String passengerId) {
        LambdaQueryWrapper<PassengerDO> queryWrapper = Wrappers.lambdaQuery(PassengerDO.class)
                .eq(PassengerDO::getUsername, username)
                .eq(PassengerDO::getId, passengerId);
        return passengerMapper.selectOne(queryWrapper);
    }

    /**
     * 删除用户乘车人缓存
     */
    private void delUserPassengerCache(String username) {
        distributedCache.delete(USER_PASSENGER_LIST + username);
    }

    /**
     * 校验乘车人信息，仅校验非空字段：姓名2-16位、证件号合法、手机号合法
     */
    private void verifyPassenger(PassengerReqDTO requestParam) {
        if (StrUtil.isNotBlank(requestParam.getRealName())) {
            int length = requestParam.getRealName().length();
            if (!(length >= 2 && length <= 16)) {
                throw new ClientException("乘车人名称请设置2-16位的长度");
            }
        }
        if (StrUtil.isNotBlank(requestParam.getIdCard())) {
            if (!IdcardUtil.isValidCard(requestParam.getIdCard())) {
                throw new ClientException("乘车人证件号错误");
            }
        }
        if (StrUtil.isNotBlank(requestParam.getPhone())) {
            if (!PhoneUtil.isMobile(requestParam.getPhone())) {
                throw new ClientException("乘车人手机号错误");
            }
        }
    }
}