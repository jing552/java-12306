package index12306.framework.stater.bases.init;

import org.springframework.context.ApplicationEvent;

/**
 * 应用初始化事件
 * 通过此事件可以查看业务系统的所有初始化行为
 */
public class ApplicationInitializingEvent extends ApplicationEvent {

    /**
     * 创建一个应用初始化事件
     * @param source
     */
    public ApplicationInitializingEvent(Object source) {
        super(source);
    }
}
