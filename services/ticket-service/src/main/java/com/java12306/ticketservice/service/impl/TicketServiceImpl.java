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

package com.java12306.ticketservice.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.map.MapUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.common.collect.Lists;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.java12306.ticketservice.common.enums.RefundTypeEnum;
import com.java12306.ticketservice.common.enums.SourceEnum;
import com.java12306.ticketservice.common.enums.TicketChainMarkEnum;
import com.java12306.ticketservice.common.enums.TicketStatusEnum;
import com.java12306.ticketservice.common.enums.VehicleTypeEnum;
import com.java12306.ticketservice.dao.entity.StationDO;
import com.java12306.ticketservice.dao.entity.TicketDO;
import com.java12306.ticketservice.dao.entity.TrainDO;
import com.java12306.ticketservice.dao.entity.TrainStationPriceDO;
import com.java12306.ticketservice.dao.entity.TrainStationRelationDO;
import com.java12306.ticketservice.dao.mapper.StationMapper;
import com.java12306.ticketservice.dao.mapper.TicketMapper;
import com.java12306.ticketservice.dao.mapper.TrainMapper;
import com.java12306.ticketservice.dao.mapper.TrainStationPriceMapper;
import com.java12306.ticketservice.dao.mapper.TrainStationRelationMapper;
import com.java12306.ticketservice.dto.domain.PurchaseTicketPassengerDetailDTO;
import com.java12306.ticketservice.dto.domain.RouteDTO;
import com.java12306.ticketservice.dto.domain.SeatClassDTO;
import com.java12306.ticketservice.dto.domain.SeatTypeCountDTO;
import com.java12306.ticketservice.dto.domain.TicketListDTO;
import com.java12306.ticketservice.dto.req.CancelTicketOrderReqDTO;
import com.java12306.ticketservice.dto.req.PurchaseTicketReqDTO;
import com.java12306.ticketservice.dto.req.RefundTicketReqDTO;
import com.java12306.ticketservice.dto.req.TicketOrderItemQueryReqDTO;
import com.java12306.ticketservice.dto.req.TicketPageQueryReqDTO;
import com.java12306.ticketservice.dto.resp.RefundTicketRespDTO;
import com.java12306.ticketservice.dto.resp.TicketOrderDetailRespDTO;
import com.java12306.ticketservice.dto.resp.TicketPageQueryRespDTO;
import com.java12306.ticketservice.dto.resp.TicketPurchaseRespDTO;
import com.java12306.ticketservice.remote.PayRemoteService;
import com.java12306.ticketservice.remote.TicketOrderRemoteService;
import com.java12306.ticketservice.remote.dto.PayInfoRespDTO;
import com.java12306.ticketservice.remote.dto.RefundReqDTO;
import com.java12306.ticketservice.remote.dto.RefundRespDTO;
import com.java12306.ticketservice.remote.dto.TicketOrderCreateRemoteReqDTO;
import com.java12306.ticketservice.remote.dto.TicketOrderItemCreateRemoteReqDTO;
import com.java12306.ticketservice.remote.dto.TicketOrderPassengerDetailRespDTO;
import com.java12306.ticketservice.service.SeatService;
import com.java12306.ticketservice.service.TicketService;
import com.java12306.ticketservice.service.TrainStationService;
import com.java12306.ticketservice.service.cache.SeatMarginCacheLoader;
import com.java12306.ticketservice.service.handler.ticket.dto.TokenResultDTO;
import com.java12306.ticketservice.service.handler.ticket.dto.TrainPurchaseTicketRespDTO;
import com.java12306.ticketservice.service.handler.ticket.select.TrainSeatTypeSelector;
import com.java12306.ticketservice.service.handler.ticket.tokenbucket.TicketAvailabilityTokenBucket;
import com.java12306.ticketservice.toolkit.DateUtil;
import com.java12306.ticketservice.toolkit.TimeStringComparator;
import com.java12306.framework.starter.bases.ApplicationContextHolder;
import com.java12306.framework.starter.cache.DistributedCache;
import com.java12306.framework.starter.cache.toolkit.CacheUtil;
import com.java12306.framework.starter.common.toolkit.BeanUtil;
import com.java12306.framework.starter.convention.exception.ServiceException;
import com.java12306.framework.starter.convention.result.Result;
import com.java12306.framework.starter.designpattern.chain.AbstractChainContext;
import com.java12306.framework.starter.idempotent.annotation.Idempotent;
import com.java12306.framework.starter.idempotent.enums.IdempotentSceneEnum;
import com.java12306.framework.starter.idempotent.enums.IdempotentTypeEnum;
import com.java12306.framework.starter.log.annotation.ILog;
import com.java12306.framework.starter.user.core.UserContext;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import static com.java12306.ticketservice.common.constant.Java12306Constant.ADVANCE_TICKET_DAY;
import static com.java12306.ticketservice.common.constant.RedisKeyConstant.LOCK_PURCHASE_TICKETS;
import static com.java12306.ticketservice.common.constant.RedisKeyConstant.LOCK_PURCHASE_TICKETS_V2;
import static com.java12306.ticketservice.common.constant.RedisKeyConstant.LOCK_REGION_TRAIN_STATION;
import static com.java12306.ticketservice.common.constant.RedisKeyConstant.LOCK_REGION_TRAIN_STATION_MAPPING;
import static com.java12306.ticketservice.common.constant.RedisKeyConstant.LOCK_TOKEN_BUCKET_ISNULL;
import static com.java12306.ticketservice.common.constant.RedisKeyConstant.REGION_TRAIN_STATION;
import static com.java12306.ticketservice.common.constant.RedisKeyConstant.REGION_TRAIN_STATION_MAPPING;
import static com.java12306.ticketservice.common.constant.RedisKeyConstant.TRAIN_INFO;
import static com.java12306.ticketservice.common.constant.RedisKeyConstant.TRAIN_STATION_PRICE;
import static com.java12306.ticketservice.common.constant.RedisKeyConstant.TRAIN_STATION_REMAINING_TICKET;
import static com.java12306.ticketservice.toolkit.DateUtil.convertDateToLocalTime;

/**
 * 车票接口实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TicketServiceImpl extends ServiceImpl<TicketMapper, TicketDO> implements TicketService, CommandLineRunner {

    private final TrainMapper trainMapper;
    private final TrainStationRelationMapper trainStationRelationMapper;
    private final TrainStationPriceMapper trainStationPriceMapper;
    private final DistributedCache distributedCache;
    private final TicketOrderRemoteService ticketOrderRemoteService;
    private final PayRemoteService payRemoteService;
    private final StationMapper stationMapper;
    private final SeatService seatService;
    private final TrainStationService trainStationService;
    private final TrainSeatTypeSelector trainSeatTypeSelector;
    private final SeatMarginCacheLoader seatMarginCacheLoader;
    private final AbstractChainContext<TicketPageQueryReqDTO> ticketPageQueryAbstractChainContext;
    private final AbstractChainContext<PurchaseTicketReqDTO> purchaseTicketAbstractChainContext;
    private final AbstractChainContext<RefundTicketReqDTO> refundReqDTOAbstractChainContext;
    private final RedissonClient redissonClient;
    private final ConfigurableEnvironment environment;
    private final TicketAvailabilityTokenBucket ticketAvailabilityTokenBucket;
    private TicketService ticketService;

    // 余票缓存更新方式，如 binlog（监听数据库变更）或 cron（定时任务），不配置默认空字符串
    @Value("${ticket.availability.cache-update.type:}")
    private String ticketAvailabilityCacheUpdateType;
    // Redis 缓存 Key 的统一前缀，如 "java12306:"，便于区分不同项目的缓存
    @Value("${framework.cache.redis.prefix:}")
    private String cacheRedisPrefix;

    // V1版本车票分页查询，通过Hash逐条存储和读取列车信息，性能较差
    @Override
    public TicketPageQueryRespDTO pageListTicketQueryV1(TicketPageQueryReqDTO requestParam) {
        // 责任链模式 验证城市名称是否存在、不存在加载缓存以及出发日期不能小于当前日期等等
        ticketPageQueryAbstractChainContext.handler(TicketChainMarkEnum.TRAIN_QUERY_FILTER.name(), requestParam);
        // 获取 Redis 模板实例，用于后续所有缓存读写操作
        StringRedisTemplate stringRedisTemplate = (StringRedisTemplate) distributedCache.getInstance();
        // v1 版本存在严重的性能深渊问题，v2 版本完美的解决了该问题。通过 Jmeter 压测聚合报告得知，性能提升在 300% - 500%+
        List<Object> stationDetails = stringRedisTemplate.opsForHash()
                // 批量获取出发站和到达站的区域信息
                .multiGet(REGION_TRAIN_STATION_MAPPING, Lists.newArrayList(requestParam.getFromStation(), requestParam.getToStation()));
        // 如果出发站或到达站的区域信息为空，则需要获取并缓存
        long count = stationDetails.stream().filter(Objects::isNull).count();
        if (count > 0) {
            RLock lock = redissonClient.getLock(LOCK_REGION_TRAIN_STATION_MAPPING);
            lock.lock();
            try {
                stationDetails = stringRedisTemplate.opsForHash()
                        .multiGet(REGION_TRAIN_STATION_MAPPING, Lists.newArrayList(requestParam.getFromStation(), requestParam.getToStation()));
                count = stationDetails.stream().filter(Objects::isNull).count();
                if (count > 0) {
                    // 获取所有车站信息并缓存
                    List<StationDO> stationDOList = stationMapper.selectList(Wrappers.emptyWrapper());
                    Map<String, String> regionTrainStationMap = new HashMap<>();
                    stationDOList.forEach(each -> regionTrainStationMap.put(each.getCode(), each.getRegionName()));
                    stringRedisTemplate.opsForHash().putAll(REGION_TRAIN_STATION_MAPPING, regionTrainStationMap);
                    stationDetails = new ArrayList<>();
                    stationDetails.add(regionTrainStationMap.get(requestParam.getFromStation()));
                    stationDetails.add(regionTrainStationMap.get(requestParam.getToStation()));
                }
            } finally {
                lock.unlock();
            }
        }
        List<TicketListDTO> seatResults = new ArrayList<>();
        // 构建缓存                                          模板字符串 两个%s由后面的起点站和终点站补齐
        String buildRegionTrainStationHashKey = String.format(REGION_TRAIN_STATION, stationDetails.get(0), stationDetails.get(1));
        Map<Object, Object> regionTrainStationAllMap = stringRedisTemplate.opsForHash().entries(buildRegionTrainStationHashKey);
        if (MapUtil.isEmpty(regionTrainStationAllMap)) {
            RLock lock = redissonClient.getLock(LOCK_REGION_TRAIN_STATION);
            lock.lock();
            try {
                regionTrainStationAllMap = stringRedisTemplate.opsForHash().entries(buildRegionTrainStationHashKey);
                if (MapUtil.isEmpty(regionTrainStationAllMap)) {
                    LambdaQueryWrapper<TrainStationRelationDO> queryWrapper = Wrappers.lambdaQuery(TrainStationRelationDO.class)
                            .eq(TrainStationRelationDO::getStartRegion, stationDetails.get(0))
                            .eq(TrainStationRelationDO::getEndRegion, stationDetails.get(1));
                    List<TrainStationRelationDO> trainStationRelationList = trainStationRelationMapper.selectList(queryWrapper);
                    for (TrainStationRelationDO each : trainStationRelationList) {
                        TrainDO trainDO = distributedCache.safeGet(
                                TRAIN_INFO + each.getTrainId(),
                                TrainDO.class,
                                () -> trainMapper.selectById(each.getTrainId()),
                                ADVANCE_TICKET_DAY,
                                TimeUnit.DAYS);
                        // 构建结果对象
                        TicketListDTO result = new TicketListDTO();
                        // 设置列车ID
                        result.setTrainId(String.valueOf(trainDO.getId()));
                        // 设置列车编号
                        result.setTrainNumber(trainDO.getTrainNumber());
                        // 设置出发时间
                        result.setDepartureTime(convertDateToLocalTime(each.getDepartureTime(), "HH:mm"));
                        // 设置到达时间
                        result.setArrivalTime(convertDateToLocalTime(each.getArrivalTime(), "HH:mm"));
                        // 设置历时
                        result.setDuration(DateUtil.calculateHourDifference(each.getDepartureTime(), each.getArrivalTime()));
                        // 设置出发站
                        result.setDeparture(each.getDeparture());
                        // 设置到达站
                        result.setArrival(each.getArrival());
                        // 设置出发站标识
                        result.setDepartureFlag(each.getDepartureFlag());
                        // 设置终点站标识
                        result.setArrivalFlag(each.getArrivalFlag());
                        // 设置列车类型
                        result.setTrainType(trainDO.getTrainType());
                        // 设置列车品牌类型
                        result.setTrainBrand(trainDO.getTrainBrand());
                        // 一个车次可能有多个标签,在数据库中用逗号分隔,这里拆成列表存储
                        if (StrUtil.isNotBlank(trainDO.getTrainTag())) {
                            result.setTrainTags(StrUtil.split(trainDO.getTrainTag(), ","));
                        }
                        // 计算出发站和到达站之间的天数, 最后一个参数表示是否只计算日期不计算具体时分秒
                        long betweenDay = cn.hutool.core.date.DateUtil.betweenDay(each.getDepartureTime(), each.getArrivalTime(), false);
                        result.setDaysArrived((int) betweenDay);
                        result.setSaleStatus(new Date().after(trainDO.getSaleTime()) ? 0 : 1);
                        result.setSaleTime(convertDateToLocalTime(trainDO.getSaleTime(), "MM-dd HH:mm"));
                        seatResults.add(result);
                        regionTrainStationAllMap.put(CacheUtil.buildKey(String.valueOf(each.getTrainId()), each.getDeparture(), each.getArrival()), JSON.toJSONString(result));
                    }
                    stringRedisTemplate.opsForHash().putAll(buildRegionTrainStationHashKey, regionTrainStationAllMap);
                }
            } finally {
                lock.unlock();
            }
        }
        // 如果 for 循环未执行（即走了缓存），则从缓存的 Hash 中反序列化所有列车结果
        seatResults = CollUtil.isEmpty(seatResults)
                ? regionTrainStationAllMap.values().stream().map(each -> JSON.parseObject(each.toString(), TicketListDTO.class)).toList()
                : seatResults;
        // 按出发时间升序排列所有列车
        seatResults = seatResults.stream().sorted(new TimeStringComparator()).toList();
        // 遍历每个列车，查询其在该区间的座位类型、价格以及余票数量
        for (TicketListDTO each : seatResults) {
            // safeGet 优先从缓存获取列车站点价格，缓存未命中则查询数据库并回写缓存
            String trainStationPriceStr = distributedCache.safeGet(
                    String.format(TRAIN_STATION_PRICE, each.getTrainId(), each.getDeparture(), each.getArrival()),
                    String.class,
                    () -> {
                        LambdaQueryWrapper<TrainStationPriceDO> trainStationPriceQueryWrapper = Wrappers.lambdaQuery(TrainStationPriceDO.class)
                                .eq(TrainStationPriceDO::getDeparture, each.getDeparture())
                                .eq(TrainStationPriceDO::getArrival, each.getArrival())
                                .eq(TrainStationPriceDO::getTrainId, each.getTrainId());
                        return JSON.toJSONString(trainStationPriceMapper.selectList(trainStationPriceQueryWrapper));
                    },
                    ADVANCE_TICKET_DAY,
                    TimeUnit.DAYS
            );
            List<TrainStationPriceDO> trainStationPriceDOList = JSON.parseArray(trainStationPriceStr, TrainStationPriceDO.class);
            List<SeatClassDTO> seatClassList = new ArrayList<>();
            trainStationPriceDOList.forEach(item -> {
                String seatType = String.valueOf(item.getSeatType());
                // 构建 Redis Hash 的 key 后缀，用于唯一标识该列车在该区间的余票数量缓存
                String keySuffix = StrUtil.join("_", each.getTrainId(), item.getDeparture(), item.getArrival());
                // 从 Redis Hash 中获取该座位类型的余票数量，缓存未命中则通过 seatMarginCacheLoader 加载
                Object quantityObj = stringRedisTemplate.opsForHash().get(TRAIN_STATION_REMAINING_TICKET + keySuffix, seatType);
                int quantity = Optional.ofNullable(quantityObj)
                        .map(Object::toString)
                        .map(Integer::parseInt)
                        .orElseGet(() -> {
                            Map<String, String> seatMarginMap = seatMarginCacheLoader.load(String.valueOf(each.getTrainId()), seatType, item.getDeparture(), item.getArrival());
                            return Optional.ofNullable(seatMarginMap.get(String.valueOf(item.getSeatType()))).map(Integer::parseInt).orElse(0);
                        });
                // 价格以"分"为单位存储在数据库中，除以100转换为"元"，保留1位小数
                seatClassList.add(new SeatClassDTO(item.getSeatType(), quantity, new BigDecimal(item.getPrice()).divide(new BigDecimal("100"), 1, RoundingMode.HALF_UP), false));
            });
            each.setSeatClassList(seatClassList);
        }
        // 构建最终返回结果，除列车列表外，还包含用于前端筛选面板的出发站、到达站、列车品牌、座位类型等聚合数据
        return TicketPageQueryRespDTO.builder()
                .trainList(seatResults)
                .departureStationList(buildDepartureStationList(seatResults))
                .arrivalStationList(buildArrivalStationList(seatResults))
                .trainBrandList(buildTrainBrandList(seatResults))
                .seatClassTypeList(buildSeatClassList(seatResults))
                .build();
    }

    // V2版本车票分页查询，使用Pipeline批量获取价格和余票数据，性能较V1提升300%+
    @Override
    public TicketPageQueryRespDTO pageListTicketQueryV2(TicketPageQueryReqDTO requestParam) {
        // 责任链模式 验证城市名称是否存在、不存在加载缓存以及出发日期不能小于当前日期等等
        ticketPageQueryAbstractChainContext.handler(TicketChainMarkEnum.TRAIN_QUERY_FILTER.name(), requestParam);
        StringRedisTemplate stringRedisTemplate = (StringRedisTemplate) distributedCache.getInstance();
        // v2 版本更符合企业级高并发真实场景解决方案，完美解决了 v1 版本性能深渊问题。通过 Jmeter 压测聚合报告得知，性能提升在 300% - 500%+
        // 获取出发站和到达站的区域名称
        List<Object> stationDetails = stringRedisTemplate.opsForHash()
                .multiGet(REGION_TRAIN_STATION_MAPPING, Lists.newArrayList(requestParam.getFromStation(), requestParam.getToStation()));
        // 构建区域间列车关系的缓存 key，如 "北京_上海"
        String buildRegionTrainStationHashKey = String.format(REGION_TRAIN_STATION, stationDetails.get(0), stationDetails.get(1));
        Map<Object, Object> regionTrainStationAllMap = stringRedisTemplate.opsForHash().entries(buildRegionTrainStationHashKey);
        // 从缓存中反序列化所有列车结果，并按出发时间排序
        List<TicketListDTO> seatResults = regionTrainStationAllMap.values().stream()
                .map(each -> JSON.parseObject(each.toString(), TicketListDTO.class))
                .sorted(new TimeStringComparator())
                .toList();
        // 构建所有列车价格缓存的 key 列表，为 Pipeline 批量查询做准备
        List<String> trainStationPriceKeys = seatResults.stream()
                .map(each -> String.format(cacheRedisPrefix + TRAIN_STATION_PRICE, each.getTrainId(), each.getDeparture(), each.getArrival()))
                .toList();
        // V2核心优化：使用 Redis Pipeline 批量查询所有列车的价格数据，一次网络往返完成所有 GET 操作
        List<Object> trainStationPriceObjs = stringRedisTemplate.executePipelined((RedisCallback<String>) connection -> {
            trainStationPriceKeys.forEach(each -> connection.stringCommands().get(each.getBytes()));
            return null;
        });
        // 存放所有列车×所有座位类型的价格记录
        List<TrainStationPriceDO> trainStationPriceDOList = new ArrayList<>();
        // 存放所有列车×所有座位类型对应的余票缓存 key
        List<String> trainStationRemainingKeyList = new ArrayList<>();
        for (Object each : trainStationPriceObjs) {
            List<TrainStationPriceDO> trainStationPriceList = JSON.parseArray(each.toString(), TrainStationPriceDO.class);
            trainStationPriceDOList.addAll(trainStationPriceList);
            for (TrainStationPriceDO item : trainStationPriceList) {
                // 为每条价格记录构建对应的余票缓存 key，格式如 "trainId_departure_arrival"
                String trainStationRemainingKey = cacheRedisPrefix + TRAIN_STATION_REMAINING_TICKET + StrUtil.join("_", item.getTrainId(), item.getDeparture(), item.getArrival());
                trainStationRemainingKeyList.add(trainStationRemainingKey);
            }
        }
        // V2核心优化：使用 Redis Pipeline 批量查询余票数量，通过 hGet 从 Hash 中获取各座位类型余票
        List<Object> trainStationRemainingObjs = stringRedisTemplate.executePipelined((RedisCallback<String>) connection -> {
            for (int i = 0; i < trainStationRemainingKeyList.size(); i++) {
                connection.hashCommands().hGet(trainStationRemainingKeyList.get(i).getBytes(), trainStationPriceDOList.get(i).getSeatType().toString().getBytes());
            }
            return null;
        });
        // 将 Pipeline 批量查询的结果按列车逐一消费，每个列车截取对应数量的座位类型数据
        for (TicketListDTO each : seatResults) {
            // 根据列车类型（如高铁、动车）获取该列车支持的座位类型列表
            List<Integer> seatTypesByCode = VehicleTypeEnum.findSeatTypesByCode(each.getTrainType());
            // 从批量结果中截取当前列车对应的余票数据和价格数据
            List<Object> remainingTicket = new ArrayList<>(trainStationRemainingObjs.subList(0, seatTypesByCode.size()));
            List<TrainStationPriceDO> trainStationPriceDOSub = new ArrayList<>(trainStationPriceDOList.subList(0, seatTypesByCode.size()));
            // 消费完后从全局列表中移除，下一个列车继续从头截取
            trainStationRemainingObjs.subList(0, seatTypesByCode.size()).clear();
            trainStationPriceDOList.subList(0, seatTypesByCode.size()).clear();
            List<SeatClassDTO> seatClassList = new ArrayList<>();
            for (int i = 0; i < trainStationPriceDOSub.size(); i++) {
                TrainStationPriceDO trainStationPriceDO = trainStationPriceDOSub.get(i);
                SeatClassDTO seatClassDTO = SeatClassDTO.builder()
                        .type(trainStationPriceDO.getSeatType())
                        .quantity(Integer.parseInt(remainingTicket.get(i).toString()))
                        .price(new BigDecimal(trainStationPriceDO.getPrice()).divide(new BigDecimal("100"), 1, RoundingMode.HALF_UP))
                        .candidate(false)
                        .build();
                seatClassList.add(seatClassDTO);
            }
            each.setSeatClassList(seatClassList);
        }
        // 构建最终返回结果，包含列车列表及前端筛选面板所需的聚合数据
        return TicketPageQueryRespDTO.builder()
                .trainList(seatResults)
                .departureStationList(buildDepartureStationList(seatResults))
                .arrivalStationList(buildArrivalStationList(seatResults))
                .trainBrandList(buildTrainBrandList(seatResults))
                .seatClassTypeList(buildSeatClassList(seatResults))
                .build();
    }

    // V1版本购票，使用全局分布式锁保证并发安全，存在锁粒度过大问题
    @ILog
    @Idempotent(
            uniqueKeyPrefix = "java12306-ticket:lock_purchase-tickets:",
            key = "T(com.java12306.framework.starter.bases.ApplicationContextHolder).getBean('environment').getProperty('unique-name', '')"
                    + "+'_'+"
                    + "T(com.java12306.framework.starter.user.core.UserContext).getUsername()",
            message = "正在执行下单流程，请稍后...",
            scene = IdempotentSceneEnum.RESTAPI,
            type = IdempotentTypeEnum.SPEL
    )
    @Override
    public TicketPurchaseRespDTO purchaseTicketsV1(PurchaseTicketReqDTO requestParam) {
        // 责任链模式，验证 1：参数必填 2：参数正确性 3：乘客是否已买当前车次等...
        purchaseTicketAbstractChainContext.handler(TicketChainMarkEnum.TRAIN_PURCHASE_TICKET_FILTER.name(), requestParam);
        // v1 版本购票存在 4 个较为严重的问题，v2 版本相比较 v1 版本更具有业务特点以及性能，整体提升较大
        String lockKey = environment.resolvePlaceholders(String.format(LOCK_PURCHASE_TICKETS, requestParam.getTrainId()));
        RLock lock = redissonClient.getLock(lockKey);
        lock.lock();
        try {
            return ticketService.executePurchaseTickets(requestParam);
        } finally {
            lock.unlock();
        }
    }
    // 本地锁缓存，避免锁粒度过大 先在本地缓存中获取锁，如果不存在再进行全局锁获取 本地锁微秒级,分布式锁毫秒级
    private final Cache<String, ReentrantLock> localLockMap = Caffeine.newBuilder()
            .expireAfterWrite(1, TimeUnit.DAYS)
            .build();
    //令牌空时只触发一次刷新，避免请求风暴导致数据库压力过大
    private final Cache<String, Object> tokenTicketsRefreshMap = Caffeine.newBuilder()
            .expireAfterWrite(10, TimeUnit.MINUTES)
            .build();

    /**
     * V2 版本购票主流程
     * <p>
     * 相比V1版本的核心优化：
     * <ol>
     *   <li>令牌桶预检：快速挡掉无票请求，避免无效的锁竞争</li>
     *   <li>本地锁 + 分布式锁 双层：JVM内先排队，减少Redis网络开销</li>
     *   <li>按座位类型锁：商务座和一等座互不阻塞，提升并行度</li>
     * </ol>
     * <p>
     * 完整流程：幂等校验 → 参数验证 → 令牌桶预检 → 获取锁 → 执行购票
     */
    // V2版本购票，令牌桶预检+本地锁+按座位类型分布式锁组合方案，性能更优
    @ILog
    @Idempotent(
            uniqueKeyPrefix = "java12306-ticket:lock_purchase-tickets:",
            key = "T(com.java12306.framework.starter.bases.ApplicationContextHolder).getBean('environment').getProperty('unique-name', '')"
                    + "+'_'+"
                    + "T(com.java12306.framework.starter.user.core.UserContext).getUsername()",
            message = "正在执行下单流程，请稍后...",
            scene = IdempotentSceneEnum.RESTAPI,
            type = IdempotentTypeEnum.SPEL
    )
    @Override
    public TicketPurchaseRespDTO purchaseTicketsV2(PurchaseTicketReqDTO requestParam) {
        // 第1步：责任链参数校验（参数非空→参数正确性→重复购票→库存校验）
        purchaseTicketAbstractChainContext.handler(TicketChainMarkEnum.TRAIN_PURCHASE_TICKET_FILTER.name(), requestParam);
        // 第2步：令牌桶预检（Redis Lua原子操作，多区间检查+扣减）
        TokenResultDTO tokenResult = ticketAvailabilityTokenBucket.takeTokenFromBucket(requestParam);
        if (tokenResult.getTokenIsNull()) {
            // 令牌不足：双重检查防重，只允许第一个请求触发令牌刷新
            Object ifPresentObj = tokenTicketsRefreshMap.getIfPresent(requestParam.getTrainId());
            if (ifPresentObj == null) {
                synchronized (TicketService.class) {
                    if (tokenTicketsRefreshMap.getIfPresent(requestParam.getTrainId()) == null) {
                        ifPresentObj = new Object();
                        tokenTicketsRefreshMap.put(requestParam.getTrainId(), ifPresentObj);
                        // 触发令牌桶重新从DB加载（可能是缓存与DB不一致）
                        tokenIsNullRefreshToken(requestParam, tokenResult);
                    }
                }
            }
            throw new ServiceException("列车站点已无余票");
        }
        // 第3步：构建两级锁集合（按座位类型分组，不同类型互不阻塞）
        // 例如：buyType=0(商务座)+1(一等座) → 两组独立的锁
        List<ReentrantLock> localLockList = new ArrayList<>();
        List<RLock> distributedLockList = new ArrayList<>();
        Map<Integer, List<PurchaseTicketPassengerDetailDTO>> seatTypeMap = requestParam.getPassengers().stream()
                .collect(Collectors.groupingBy(PurchaseTicketPassengerDetailDTO::getSeatType));
        seatTypeMap.forEach((searType, count) -> {
            // 锁key格式: java12306-ticket-service:lock_purchase-tickets:v2:{trainId}_{seatType}
            String lockKey = environment.resolvePlaceholders(String.format(LOCK_PURCHASE_TICKETS_V2, requestParam.getTrainId(), searType));
            // 本地锁：Caffeine缓存，JVM内串行化同列车同座位类型的请求
            ReentrantLock localLock = localLockMap.getIfPresent(lockKey);
            if (localLock == null) {
                // 双重检查：避免并发创建多个锁对象
                synchronized (TicketService.class) {
                    if ((localLock = localLockMap.getIfPresent(lockKey)) == null) {
                        localLock = new ReentrantLock(true);  // 公平锁，FIFO排队
                        localLockMap.put(lockKey, localLock);
                    }
                }
            }
            localLockList.add(localLock);
            // 分布式锁：跨JVM串行化，最终并发保证
            RLock distributedLock = redissonClient.getFairLock(lockKey);
            distributedLockList.add(distributedLock);
        });
        // 第4步：先加所有本地锁，再加所有分布式锁（避免死锁，顺序一致）
        try {
            localLockList.forEach(ReentrantLock::lock);
            distributedLockList.forEach(RLock::lock);
            // 第5步：持锁执行购票核心逻辑（选座→创建记录→远程调用订单服务）
            return ticketService.executePurchaseTickets(requestParam);
        } finally {
            // 释放锁（顺序相反，但ReentrantLock/Redisson内部保证正确性）
            localLockList.forEach(localLock -> {
                try {
                    localLock.unlock();
                } catch (Throwable ignored) {
                }
            });
            distributedLockList.forEach(distributedLock -> {
                try {
                    distributedLock.unlock();
                } catch (Throwable ignored) {
                }
            });
        }
    }

    /**
     * 执行购票核心逻辑（V1 和 V2 公用，调用方已持有所需的锁）
     *
     * <p>完整流程：
     * <ol>
     *   <li>获取列车基础信息（含缓存）</li>
     *   <li>策略模式选座（根据列车类型路由到对应的 Handler）</li>
     *   <li>本地写 t_ticket 表（座位锁定标记）</li>
     *   <li>构建订单请求 → Feign 远程调用订单服务创建订单</li>
     * </ol>
     *
     * <p>事务回滚说明：远程调用失败抛出异常 → saveBatch 回滚 → 令牌桶由 purchaseTicketsV2 外层回滚
     */
    // 执行购票核心逻辑：选座、创建车票记录、远程调用订单服务创建订单
    @Override
    @Transactional(rollbackFor = Throwable.class)
    public TicketPurchaseRespDTO executePurchaseTickets(PurchaseTicketReqDTO requestParam) {
        List<TicketOrderDetailRespDTO> ticketOrderDetailResults = new ArrayList<>();
        String trainId = requestParam.getTrainId();
        // 1. 获取列车基础信息（缓存优先，未命中则查DB并写入缓存）
        TrainDO trainDO = distributedCache.safeGet(
                TRAIN_INFO + trainId,
                TrainDO.class,
                () -> trainMapper.selectById(trainId),
                ADVANCE_TICKET_DAY,
                TimeUnit.DAYS);
        // 2. 策略模式选座：根据列车类型（高铁/动车/普速）路由到对应的 Handler 执行选座算法
        List<TrainPurchaseTicketRespDTO> trainPurchaseTicketResults = trainSeatTypeSelector.select(trainDO.getTrainType(), requestParam);
        // 3. 本地持久化：向 t_ticket 表批量写入车票记录，座位状态标记为 UNPAID（锁定座位）
        List<TicketDO> ticketDOList = trainPurchaseTicketResults.stream()
                .map(each -> TicketDO.builder()
                        .username(UserContext.getUsername())
                        .trainId(Long.parseLong(requestParam.getTrainId()))
                        .carriageNumber(each.getCarriageNumber())
                        .seatNumber(each.getSeatNumber())
                        .passengerId(each.getPassengerId())
                        .ticketStatus(TicketStatusEnum.UNPAID.getCode())
                        .build())
                .toList();
        saveBatch(ticketDOList);
        Result<String> ticketOrderResult;
        try {
            // 4. 构建订单创建请求：遍历选座结果，拆分为订单项（RPC DTO）和响应项（返回 DTO）
            List<TicketOrderItemCreateRemoteReqDTO> orderItemCreateRemoteReqDTOList = new ArrayList<>();
            trainPurchaseTicketResults.forEach(each -> {
                // Feign 调用用的 DTO（发给订单服务）
                TicketOrderItemCreateRemoteReqDTO orderItemCreateRemoteReqDTO = TicketOrderItemCreateRemoteReqDTO.builder()
                        .amount(each.getAmount())
                        .carriageNumber(each.getCarriageNumber())
                        .seatNumber(each.getSeatNumber())
                        .idCard(each.getIdCard())
                        .idType(each.getIdType())
                        .phone(each.getPhone())
                        .seatType(each.getSeatType())
                        .ticketType(each.getUserType())
                        .realName(each.getRealName())
                        .build();
                // 本服务返回给前端的 DTO
                TicketOrderDetailRespDTO ticketOrderDetailRespDTO = TicketOrderDetailRespDTO.builder()
                        .amount(each.getAmount())
                        .carriageNumber(each.getCarriageNumber())
                        .seatNumber(each.getSeatNumber())
                        .idCard(each.getIdCard())
                        .idType(each.getIdType())
                        .seatType(each.getSeatType())
                        .ticketType(each.getUserType())
                        .realName(each.getRealName())
                        .build();
                orderItemCreateRemoteReqDTOList.add(orderItemCreateRemoteReqDTO);
                ticketOrderDetailResults.add(ticketOrderDetailRespDTO);
            });
            // 查询车站关系表，获取发车时间和到达时间
            LambdaQueryWrapper<TrainStationRelationDO> queryWrapper = Wrappers.lambdaQuery(TrainStationRelationDO.class)
                    .eq(TrainStationRelationDO::getTrainId, trainId)
                    .eq(TrainStationRelationDO::getDeparture, requestParam.getDeparture())
                    .eq(TrainStationRelationDO::getArrival, requestParam.getArrival());
            TrainStationRelationDO trainStationRelationDO = trainStationRelationMapper.selectOne(queryWrapper);
            // 组装完整的订单创建请求（订单头信息 + 订单项列表）
            TicketOrderCreateRemoteReqDTO orderCreateRemoteReqDTO = TicketOrderCreateRemoteReqDTO.builder()
                    .departure(requestParam.getDeparture())
                    .arrival(requestParam.getArrival())
                    .orderTime(new Date())
                    .source(SourceEnum.INTERNET.getCode())
                    .trainNumber(trainDO.getTrainNumber())
                    .departureTime(trainStationRelationDO.getDepartureTime())
                    .arrivalTime(trainStationRelationDO.getArrivalTime())
                    .ridingDate(trainStationRelationDO.getDepartureTime())
                    .userId(UserContext.getUserId())
                    .username(UserContext.getUsername())
                    .trainId(Long.parseLong(requestParam.getTrainId()))
                    .ticketOrderItems(orderItemCreateRemoteReqDTOList)
                    .build();
            // 5. Feign 远程调用：创建订单（订单服务负责生成订单号、计算金额等）
            ticketOrderResult = ticketOrderRemoteService.createTicketOrder(orderCreateRemoteReqDTO);
            if (!ticketOrderResult.isSuccess() || StrUtil.isBlank(ticketOrderResult.getData())) {
                log.error("订单服务调用失败，返回结果：{}", ticketOrderResult.getMessage());
                throw new ServiceException("订单服务调用失败");
            }
        } catch (Throwable ex) {
            log.error("远程调用订单服务创建错误，请求参数：{}", JSON.toJSONString(requestParam), ex);
            throw ex;
        }
        return new TicketPurchaseRespDTO(ticketOrderResult.getData(), ticketOrderDetailResults);
    }

    // 根据订单号查询支付信息
    @Override
    public PayInfoRespDTO getPayInfo(String orderSn) {
        return payRemoteService.getPayInfo(orderSn).getData();
    }

    /**
     * 取消订单，回滚三层状态
     *
     * <p>与购票流程完全对称，分三步回滚：
     * <ol>
     *   <li>DB 层面：座位状态从 LOCKED → AVAILABLE</li>
     *   <li>令牌桶：Lua 脚本原子加回令牌（区间级）</li>
     *   <li>Redis 缓存：HINCRBY 加回余票缓存（区间×座位类型）</li>
     * </ol>
     *
     * <p>binlog 模式下跳过第3步，由 Canal 自动同步；第1、2步始终执行
     */
    // 取消订单，回滚座位状态和Redis余票缓存，并归还令牌桶额度
    @ILog
    @Override
    public void cancelTicketOrder(CancelTicketOrderReqDTO requestParam) {
        // 1. 远程调用订单服务：取消订单（订单状态 → 已取消）
        Result<Void> cancelOrderResult = ticketOrderRemoteService.cancelTicketOrder(requestParam);
        // 2. 订单取消成功 + 非binlog模式：执行本地回滚（binlog模式下由Canal自动同步缓存）
        if (cancelOrderResult.isSuccess() && !StrUtil.equals(ticketAvailabilityCacheUpdateType, "binlog")) {
            Result<com.java12306.ticketservice.remote.dto.TicketOrderDetailRespDTO> ticketOrderDetailResult = ticketOrderRemoteService.queryTicketOrderByOrderSn(requestParam.getOrderSn());
            com.java12306.ticketservice.remote.dto.TicketOrderDetailRespDTO ticketOrderDetail = ticketOrderDetailResult.getData();
            String trainId = String.valueOf(ticketOrderDetail.getTrainId());
            String departure = ticketOrderDetail.getDeparture();
            String arrival = ticketOrderDetail.getArrival();
            List<TicketOrderPassengerDetailRespDTO> trainPurchaseTicketResults = ticketOrderDetail.getPassengerDetails();
            // 2a. 回滚 DB 座位状态：t_seat.status LOCKED → AVAILABLE
            try {
                seatService.unlock(trainId, departure, arrival, BeanUtil.convert(trainPurchaseTicketResults, TrainPurchaseTicketRespDTO.class));
            } catch (Throwable ex) {
                log.error("[取消订单] 订单号：{} 回滚列车DB座位状态失败", requestParam.getOrderSn(), ex);
                throw ex;
            }
            // 2b. 回滚令牌桶：Lua 脚本原子加回所有重叠区间的令牌
            ticketAvailabilityTokenBucket.rollbackInBucket(ticketOrderDetail);
            // 2c. 回滚 Redis 余票缓存：HINCRBY 加回所有重叠区间的各类型座位数
            try {
                StringRedisTemplate stringRedisTemplate = (StringRedisTemplate) distributedCache.getInstance();
                Map<Integer, List<TicketOrderPassengerDetailRespDTO>> seatTypeMap = trainPurchaseTicketResults.stream()
                        .collect(Collectors.groupingBy(TicketOrderPassengerDetailRespDTO::getSeatType));
                List<RouteDTO> routeDTOList = trainStationService.listTakeoutTrainStationRoute(trainId, departure, arrival);
                routeDTOList.forEach(each -> {
                    String keySuffix = StrUtil.join("_", trainId, each.getStartStation(), each.getEndStation());
                    seatTypeMap.forEach((seatType, ticketOrderPassengerDetailRespDTOList) -> {
                        // 按座位类型加回对应数量
                        stringRedisTemplate.opsForHash()
                                .increment(TRAIN_STATION_REMAINING_TICKET + keySuffix, String.valueOf(seatType), ticketOrderPassengerDetailRespDTOList.size());
                    });
                });
            } catch (Throwable ex) {
                log.error("[取消关闭订单] 订单号：{} 回滚列车Cache余票失败", requestParam.getOrderSn(), ex);
                throw ex;
            }
        }
    }

    /**
     * 车票退票
     *
     * <p>支持两种退票模式：
     * <ul>
     *   <li>全额退票：订单中所有乘客全部退票</li>
     *   <li>部分退票：订单中指定乘客退票（如4人订单退2人）</li>
     * </ul>
     *
     * <p>流程：责任链校验 → 查订单详情 → 组装退款请求 → 远程调用支付服务
     *
     * <p>注意：当前仅执行退款操作，座位状态回滚由支付回调或定时任务处理
     */
    // 车票退票，支持部分退票和全额退票，远程调用支付服务执行退款
    @Override
    public RefundTicketRespDTO commonTicketRefund(RefundTicketReqDTO requestParam) {
        // 1. 责任链参数校验（参数非空等基础校验）
        refundReqDTOAbstractChainContext.handler(TicketChainMarkEnum.TRAIN_REFUND_TICKET_FILTER.name(), requestParam);
        // 2. 查询订单详情，校验订单是否存在
        Result<com.java12306.ticketservice.remote.dto.TicketOrderDetailRespDTO> orderDetailRespDTOResult = ticketOrderRemoteService.queryTicketOrderByOrderSn(requestParam.getOrderSn());
        if (!orderDetailRespDTOResult.isSuccess() && Objects.isNull(orderDetailRespDTOResult.getData())) {
            throw new ServiceException("车票订单不存在");
        }
        com.java12306.ticketservice.remote.dto.TicketOrderDetailRespDTO ticketOrderDetailRespDTO = orderDetailRespDTOResult.getData();
        List<TicketOrderPassengerDetailRespDTO> passengerDetails = ticketOrderDetailRespDTO.getPassengerDetails();
        if (CollectionUtil.isEmpty(passengerDetails)) {
            throw new ServiceException("车票子订单不存在");
        }
        // 3. 根据退票类型组装退款请求
        RefundReqDTO refundReqDTO = new RefundReqDTO();
        if (RefundTypeEnum.PARTIAL_REFUND.getType().equals(requestParam.getType())) {
            // 部分退票：从订单中筛选出需要退票的乘客（按前端传入的 orderItemRecordIds 匹配）
            TicketOrderItemQueryReqDTO ticketOrderItemQueryReqDTO = new TicketOrderItemQueryReqDTO();
            ticketOrderItemQueryReqDTO.setOrderSn(requestParam.getOrderSn());
            ticketOrderItemQueryReqDTO.setOrderItemRecordIds(requestParam.getSubOrderRecordIdReqList());
            Result<List<TicketOrderPassengerDetailRespDTO>> queryTicketItemOrderById = ticketOrderRemoteService.queryTicketItemOrderById(ticketOrderItemQueryReqDTO);
            // 取交集：订单乘客 ∩ 退票乘客 = 实际退款对象
            List<TicketOrderPassengerDetailRespDTO> partialRefundPassengerDetails = passengerDetails.stream()
                    .filter(item -> queryTicketItemOrderById.getData().contains(item))
                    .collect(Collectors.toList());
            refundReqDTO.setRefundTypeEnum(RefundTypeEnum.PARTIAL_REFUND);
            refundReqDTO.setRefundDetailReqDTOList(partialRefundPassengerDetails);
        } else if (RefundTypeEnum.FULL_REFUND.getType().equals(requestParam.getType())) {
            // 全额退票：所有乘客全部退款
            refundReqDTO.setRefundTypeEnum(RefundTypeEnum.FULL_REFUND);
            refundReqDTO.setRefundDetailReqDTOList(passengerDetails);
        }
        // 4. 计算退款总金额（所有退票乘客的票面金额之和）
        if (CollectionUtil.isNotEmpty(passengerDetails)) {
            Integer partialRefundAmount = passengerDetails.stream()
                    .mapToInt(TicketOrderPassengerDetailRespDTO::getAmount)
                    .sum();
            refundReqDTO.setRefundAmount(partialRefundAmount);
        }
        refundReqDTO.setOrderSn(requestParam.getOrderSn());
        // 5. 远程调用支付服务执行退款（支付服务负责对接支付宝/微信等渠道）
        Result<RefundRespDTO> refundRespDTOResult = payRemoteService.commonRefund(refundReqDTO);
        if (!refundRespDTOResult.isSuccess() && Objects.isNull(refundRespDTOResult.getData())) {
            throw new ServiceException("车票订单退款失败");
        }
        return null; // 暂时返回空实体，后续需完善返回值
    }

    // 构建出发站筛选列表
    private List<String> buildDepartureStationList(List<TicketListDTO> seatResults) {
        return seatResults.stream().map(TicketListDTO::getDeparture).distinct().collect(Collectors.toList());
    }

    // 构建到达站筛选列表
    private List<String> buildArrivalStationList(List<TicketListDTO> seatResults) {
        return seatResults.stream().map(TicketListDTO::getArrival).distinct().collect(Collectors.toList());
    }

    // 构建座位类型筛选列表
    private List<Integer> buildSeatClassList(List<TicketListDTO> seatResults) {
        Set<Integer> resultSeatClassList = new HashSet<>();
        for (TicketListDTO each : seatResults) {
            for (SeatClassDTO item : each.getSeatClassList()) {
                resultSeatClassList.add(item.getType());
            }
        }
        return resultSeatClassList.stream().toList();
    }

    // 构建列车品牌筛选列表
    private List<Integer> buildTrainBrandList(List<TicketListDTO> seatResults) {
        Set<Integer> trainBrandSet = new HashSet<>();
        for (TicketListDTO each : seatResults) {
            if (StrUtil.isNotBlank(each.getTrainBrand())) {
                trainBrandSet.addAll(StrUtil.split(each.getTrainBrand(), ",").stream().map(Integer::parseInt).toList());
            }
        }
        return trainBrandSet.stream().toList();
    }

    private final ScheduledExecutorService tokenIsNullRefreshExecutor = Executors.newScheduledThreadPool(1);

    // 令牌桶为空时异步刷新令牌，检查数据库实际余票后决定是否删除令牌桶
    private void tokenIsNullRefreshToken(PurchaseTicketReqDTO requestParam, TokenResultDTO tokenResult) {
        RLock lock = redissonClient.getLock(String.format(LOCK_TOKEN_BUCKET_ISNULL, requestParam.getTrainId()));
        if (!lock.tryLock()) {
            return;
        }
        tokenIsNullRefreshExecutor.schedule(() -> {
            try {
                List<Integer> seatTypes = new ArrayList<>();
                Map<Integer, Integer> tokenCountMap = new HashMap<>();
                tokenResult.getTokenIsNullSeatTypeCounts().stream()
                        .map(each -> each.split("_"))
                        .forEach(split -> {
                            int seatType = Integer.parseInt(split[0]);
                            seatTypes.add(seatType);
                            tokenCountMap.put(seatType, Integer.parseInt(split[1]));
                        });
                List<SeatTypeCountDTO> seatTypeCountDTOList = seatService.listSeatTypeCount(Long.parseLong(requestParam.getTrainId()), requestParam.getDeparture(), requestParam.getArrival(), seatTypes);
                for (SeatTypeCountDTO each : seatTypeCountDTOList) {
                    Integer tokenCount = tokenCountMap.get(each.getSeatType());
                    if (tokenCount <= each.getSeatCount()) {
                        ticketAvailabilityTokenBucket.delTokenInBucket(requestParam);
                        break;
                    }
                }
            } finally {
                lock.unlock();
            }
        }, 10, TimeUnit.SECONDS);
    }

    // 项目启动后初始化ticketService代理对象，解决自调用无法触发AOP的问题
    @Override
    public void run(String... args) throws Exception {
        ticketService = ApplicationContextHolder.getBean(TicketService.class);
    }
}