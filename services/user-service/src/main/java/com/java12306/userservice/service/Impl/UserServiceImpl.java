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

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import com.java12306.userservice.dao.entity.UserDO;
import com.java12306.userservice.dao.entity.UserDeletionDO;
import com.java12306.userservice.dao.entity.UserMailDO;
import com.java12306.userservice.dao.mapper.UserDeletionMapper;
import com.java12306.userservice.dao.mapper.UserMailMapper;
import com.java12306.userservice.dao.mapper.UserMapper;
import com.java12306.userservice.dto.req.UserUpdateReqDTO;
import com.java12306.userservice.dto.resp.UserQueryActualRespDTO;
import com.java12306.userservice.dto.resp.UserQueryRespDTO;
import com.java12306.userservice.service.UserService;
import com.java12306.framework.starter.cache.DistributedCache;
import com.java12306.framework.starter.common.toolkit.BeanUtil;
import com.java12306.framework.starter.convention.exception.ClientException;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static com.java12306.userservice.common.constant.RedisKeyConstant.USER_DELETION_COUNT;

/**
 * 用户信息接口实现层
 */
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;
    private final UserDeletionMapper userDeletionMapper;
    private final UserMailMapper userMailMapper;
    private final DistributedCache distributedCache;

    /**
     * 根据用户ID查询用户信息
     */
    @Override
    public UserQueryRespDTO queryUserByUserId(String userId) {
        LambdaQueryWrapper<UserDO> queryWrapper = Wrappers.lambdaQuery(UserDO.class)
                .eq(UserDO::getId, userId);
        UserDO userDO = userMapper.selectOne(queryWrapper);
        if (userDO == null) {
            throw new ClientException("用户不存在，请检查用户ID是否正确");
        }
        return BeanUtil.convert(userDO, UserQueryRespDTO.class);
    }

    /**
     * 根据用户名查询用户信息
     */
    @Override
    public UserQueryRespDTO queryUserByUsername(String username) {
        LambdaQueryWrapper<UserDO> queryWrapper = Wrappers.lambdaQuery(UserDO.class)
                .eq(UserDO::getUsername, username);
        UserDO userDO = userMapper.selectOne(queryWrapper);
        if (userDO == null) {
            throw new ClientException("用户不存在，请检查用户名是否正确");
        }
        return BeanUtil.convert(userDO, UserQueryRespDTO.class);
    }

    /**
     * 根据用户名查询用户完整信息（含证件号等敏感字段）
     */
    @Override
    public UserQueryActualRespDTO queryActualUserByUsername(String username) {
        return BeanUtil.convert(queryUserByUsername(username), UserQueryActualRespDTO.class);
    }

    /**
     * 根据证件类型和证件号查询用户注销次数，优先从缓存获取
     */
    @Override
    public Integer queryUserDeletionNum(Integer idType, String idCard) {
        String cacheKey = USER_DELETION_COUNT + idType + ":" + idCard;
        return distributedCache.get(cacheKey, Integer.class, () -> {
            LambdaQueryWrapper<UserDeletionDO> queryWrapper = Wrappers.lambdaQuery(UserDeletionDO.class)
                    .eq(UserDeletionDO::getIdType, idType)
                    .eq(UserDeletionDO::getIdCard, idCard);
            Long deletionCount = userDeletionMapper.selectCount(queryWrapper);
            return Optional.ofNullable(deletionCount).map(Long::intValue).orElse(0);
        }, 30, TimeUnit.MINUTES);
    }

    /**
     * 更新用户信息，若邮箱变更则同步更新用户邮箱关联表
     */
    @Override
    public void update(UserUpdateReqDTO requestParam) {
        // 1. 查询当前用户的原有信息（用于后续邮箱变更对比）
        UserQueryRespDTO userQueryRespDTO = queryUserByUsername(requestParam.getUsername());
        // 2. 将请求参数转换为数据库实体
        UserDO userDO = BeanUtil.convert(requestParam, UserDO.class);
        // 3. 按用户名作为条件执行更新
        LambdaUpdateWrapper<UserDO> userUpdateWrapper = Wrappers.lambdaUpdate(UserDO.class)
                .eq(UserDO::getUsername, requestParam.getUsername());
        userMapper.update(userDO, userUpdateWrapper);
        // 4. 如果邮箱有变更，则同步更新用户邮箱关联表：先删除旧邮箱记录，再插入新邮箱记录
        if (StrUtil.isNotBlank(requestParam.getMail()) && !Objects.equals(requestParam.getMail(), userQueryRespDTO.getMail())) {
            LambdaUpdateWrapper<UserMailDO> updateWrapper = Wrappers.lambdaUpdate(UserMailDO.class)
                    .eq(UserMailDO::getMail, userQueryRespDTO.getMail());
            userMailMapper.delete(updateWrapper);
            UserMailDO userMailDO = UserMailDO.builder()
                    .mail(requestParam.getMail())
                    .username(requestParam.getUsername())
                    .build();
            userMailMapper.insert(userMailDO);
        }
    }
}