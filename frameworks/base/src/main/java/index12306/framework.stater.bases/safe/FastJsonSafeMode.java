package index12306.framework.stater.bases.safe;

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
