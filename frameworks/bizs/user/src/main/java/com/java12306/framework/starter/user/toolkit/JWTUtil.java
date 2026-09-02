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

package com.java12306.framework.starter.user.toolkit;

import com.alibaba.fastjson2.JSON;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import lombok.extern.slf4j.Slf4j;
import com.java12306.framework.starter.user.core.UserInfoDTO;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static com.java12306.framework.starter.bases.constant.UserConstant.*;

@Slf4j
public final class JWTUtil {

    /**
     * 过期时间，单位秒
     */
    private static final long EXPIRATION = 86400L;
    /**
     * token前缀
     */
    public static final String TOKEN_PREFIX = "Bearer ";
    /**
     * 签发人
     */
    public static final String ISS = "java12306";
    /**
     * 秘钥 作用:相当于盖章，用于签名和验证签名,防止token被伪造
     */
    public static final String SECRET = System.getenv().getOrDefault("JWT_SECRET", "java12306-dev-secret-change-in-production");

    /**
     * 生成用户访问 Token, 包含用户信息和过期时间
     *
     * @param userInfo 用户信息
     * @return 用户访问 Token
     */
    public static String generateAccessToken(UserInfoDTO userInfo) {
        // 将用户信息放入payload，用于生成token
        Map<String, Object> customerUserMap = new HashMap<>();
        customerUserMap.put(USER_ID_KEY, userInfo.getUserId());
        customerUserMap.put(USER_NAME_KEY, userInfo.getUsername());
        customerUserMap.put(REAL_NAME_KEY, userInfo.getRealName());
        // 设置token的header，用于指定token的签名算法
        String jwtToken = Jwts.builder()
                .signWith(SignatureAlgorithm.HS512, SECRET)  // 设置token的签名算法
                .setIssuedAt(new Date())  // 设置token的签发时间
                .setIssuer(ISS)  // 设置token的签发人
                .setSubject(JSON.toJSONString(customerUserMap))  // 设置token的payload，包含用户信息(map集合转为json字符串)
                .setExpiration(new Date(System.currentTimeMillis() + EXPIRATION * 1000))  // 设置token的过期时间
                .compact();
        return TOKEN_PREFIX + jwtToken;
    }

    /**
     * 解析用户 Token, 获取用户信息
     *
     * @param jwtToken 用户访问 Token
     * @return 用户信息
     */
    public static UserInfoDTO parseJwtToken(String jwtToken) {
        // 从token中提取payload，包含用户信息
        if (StringUtils.hasText(jwtToken)) {
            String actualJwtToken = jwtToken.replace(TOKEN_PREFIX, "");  // 移除token前缀
            try {
                // 解析token，获取payload,并转为为claims对象
                Claims claims = Jwts.parser().setSigningKey(SECRET).parseClaimsJws(actualJwtToken).getBody();
                Date expiration = claims.getExpiration();  // 获取token的过期时间
                if (expiration.after(new Date())) {
                    String subject = claims.getSubject();
                    // 未过期，返回用户信息
                    return JSON.parseObject(subject, UserInfoDTO.class);  // 将json字符串转为用户信息对象
                }
            } catch (ExpiredJwtException ignored) {
            } catch (Exception ex) {
                log.error("JWT Token解析失败，请检查", ex);
            }
        }
        return null;
    }


}