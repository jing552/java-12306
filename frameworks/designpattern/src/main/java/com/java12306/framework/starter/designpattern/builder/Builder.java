package com.java12306.framework.starter.designpattern.builder;

import java.io.Serializable;

/**
 * Builder 模式抽象接口  约束作用
 * 作用: 如果不抽接口：每个建造者自己手写 build ()，没有编译器约束，有的叫 build ()，有的叫 create ()，命名乱七八糟。
 */
public interface Builder<T> extends Serializable {

    /**
     * 构建方法
     * @return 构建后的对象
     */
    T build();
}
