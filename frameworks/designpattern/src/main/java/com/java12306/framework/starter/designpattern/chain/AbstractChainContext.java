package com.java12306.framework.starter.designpattern.chain;

import com.java12306.framework.starter.bases.ApplicationContextHolder;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.Ordered;
import org.springframework.util.CollectionUtils;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 抽象责任链上下文
 */
public final class AbstractChainContext<T> implements CommandLineRunner {

    private final Map<String, List<AbstractChainHandler>> abstractChainHandlerContainer = new HashMap<>();

    /**
     * 责任链组件执行
     * 作用：根据责任链组件标识，执行责任链组件的逻辑。
     * @param mark         责任链组件标识
     * @param requestParam 请求参数
     */
    public void handler(String mark, T requestParam) {
        // 根据责任链组件标识，获取责任链组件列表
        List<AbstractChainHandler> abstractChainHandlers = abstractChainHandlerContainer.get(mark);
        // 如果责任链组件列表为空，则抛出异常
        if (CollectionUtils.isEmpty(abstractChainHandlers)) {
            throw new RuntimeException(String.format("[%s] Chain of Responsibility ID is undefined.", mark));
        }
        // 遍历责任链组件列表，执行责任链组件的逻辑
        abstractChainHandlers.forEach(each -> each.handler(requestParam));
    }

    /**
     * 责任链组件初始化
     * 作用：根据责任链组件标识，初始化责任链组件列表。
     */
    @Override
    public void run(String... args) throws Exception {
        // 从spring上下文获取所有责任链组件
        Map<String, AbstractChainHandler> chainFilterMap = ApplicationContextHolder
                .getBeansOfType(AbstractChainHandler.class);
        // 遍历责任链组件列表，根据责任链组件标识，初始化责任链组件列表
        chainFilterMap.forEach((beanName, bean) -> {
            List<AbstractChainHandler> abstractChainHandlers = abstractChainHandlerContainer.get(bean.mark());
            // 如果责任链组件列表为空，则创建一个新的责任链组件列表
            if (CollectionUtils.isEmpty(abstractChainHandlers)) {
                abstractChainHandlers = new ArrayList();
            }
            // 将责任链组件添加到责任链组件列表中
            abstractChainHandlers.add(bean);
            // 根据责任链组件的order属性对责任链组件列表进行排序
            List<AbstractChainHandler> actualAbstractChainHandlers = abstractChainHandlers.stream()
                    .sorted(Comparator.comparing(Ordered::getOrder))
                    .collect(Collectors.toList());
            // 将排序后的责任链组件列表添加到责任链组件容器中
            abstractChainHandlerContainer.put(bean.mark(), actualAbstractChainHandlers);
        });
    }
}
