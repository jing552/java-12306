package com.java12306.framework.starter.designpattern.chain;

import org.springframework.core.Ordered;

/**
 * 抽象业务责任链组件
 */
public interface AbstractChainHandler<T> extends Ordered {

    /**
     * 执行责任链逻辑
     * @param requestParam 责任链执行入参
     */
    void handler(T requestParam);

    /**
     * @return 责任链组件标识
     * 作用：用于在责任链中唯一标识一个组件，方便在需要责任链组件时，根据标识获取到对应的组件。
        */
    String mark();
}
