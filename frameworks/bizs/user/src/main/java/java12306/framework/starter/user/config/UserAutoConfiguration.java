package java12306.framework.starter.user.config;

import java12306.framework.starter.user.core.UserTransmitFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;

import static java12306.framework.starter.bases.constant.FilterOrderConstant.USER_TRANSMIT_FILTER_ORDER;

/**
 * 用户配置自动装配
 */
@ConditionalOnWebApplication
public class UserAutoConfiguration {

    /**
     * 用户信息传递过滤器
     */
    @Bean
    public FilterRegistrationBean<UserTransmitFilter> globalUserTransmitFilter() {
        // 创建过滤器注册Bean
        FilterRegistrationBean<UserTransmitFilter> registration = new FilterRegistrationBean<>();
        // 设置过滤器
        registration.setFilter(new UserTransmitFilter());
        // 设置过滤器作用的URL模式,/*表示所有URL
        registration.addUrlPatterns("/*");
        // 设置过滤器的顺序，数字越小，优先级越高
        registration.setOrder(USER_TRANSMIT_FILTER_ORDER);
        return registration;
    }
}
